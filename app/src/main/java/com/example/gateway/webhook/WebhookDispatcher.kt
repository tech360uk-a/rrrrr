package com.example.gateway.webhook

import com.example.gateway.data.local.WebhookDao
import com.example.gateway.data.local.WebhookDeliveryEntity
import com.example.gateway.data.local.WebhookEndpointEntity
import com.example.gateway.security.KeystoreCryptoManager
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit

object WebhookEventTypes {
    const val MESSAGE_RECEIVED = "message.phone.received"
    const val MESSAGE_SENT = "message.phone.sent"
    const val MESSAGE_DELIVERED = "message.phone.delivered"
    const val MESSAGE_FAILED = "message.send.failed"
    const val HEARTBEAT_ONLINE = "phone.heartbeat.online"
    const val SIM_TELEMETRY = "phone.sim.telemetry"
    const val WATCHDOG_HEARTBEAT = "phone.watchdog.heartbeat"

    val ALL = listOf(
        SIM_TELEMETRY,
        MESSAGE_SENT,
        MESSAGE_DELIVERED,
        MESSAGE_FAILED,
        MESSAGE_RECEIVED,
        HEARTBEAT_ONLINE,
        WATCHDOG_HEARTBEAT
    )
}

/**
 * Dispatches httpSMS-compatible CloudEvents v1.0 webhooks directly from the Android
 * device to user-configured HTTPS endpoints with HMAC-SHA256 signatures.
 */
class WebhookDispatcher(
    private val webhookDao: WebhookDao,
    private val crypto: KeystoreCryptoManager,
    connectTimeoutSeconds: Long = 10,
    readTimeoutSeconds: Long = 15,
    writeTimeoutSeconds: Long = 15,
    private val maxAttempts: Int = 3,
    private val retryBaseDelayMs: Long = 1_000L,
    httpClient: OkHttpClient? = null
) {
    // Production builds the client from the timeouts above; tests may inject a
    // client trusting a MockWebServer certificate (production code never does).
    private val client: OkHttpClient = httpClient ?: OkHttpClient.Builder()
        .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
        .writeTimeout(writeTimeoutSeconds, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun dispatchEvent(
        eventType: String,
        deviceId: String,
        data: Map<String, Any?>
    ): Int {
        val endpoints = webhookDao.getEnabledEndpoints()
            .filter { ep ->
                val subscribed = ep.eventsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                subscribed.isEmpty() || eventType in subscribed || "*" in subscribed
            }
        if (endpoints.isEmpty()) return 0

        val payload = buildCloudEventJson(eventType, deviceId, data)
        var deliveredCount = 0
        for (endpoint in endpoints) {
            if (deliverToEndpoint(endpoint, eventType, payload).isSuccess) {
                deliveredCount++
            }
        }
        return deliveredCount
    }

    suspend fun recordExternalDelivery(
        sourceId: String,
        eventType: String,
        targetUri: String,
        success: Boolean,
        note: String
    ) {
        webhookDao.insertDelivery(
            WebhookDeliveryEntity(
                webhookId = sourceId,
                eventType = eventType,
                targetUrl = targetUri,
                httpStatus = if (success) 200 else null,
                success = success,
                responseNote = note,
                attemptedAt = System.currentTimeMillis()
            )
        )
        webhookDao.trimOldDeliveries()
    }

    suspend fun sendTestPing(endpoint: WebhookEndpointEntity, deviceId: String): Result<Int> {
        val payload = buildCloudEventJson(
            eventType = WebhookEventTypes.HEARTBEAT_ONLINE,
            deviceId = deviceId,
            data = mapOf(
                "device_id" to deviceId,
                "test" to true,
                "status" to "online",
                "timestamp" to System.currentTimeMillis()
            )
        )
        return deliverToEndpoint(endpoint, WebhookEventTypes.HEARTBEAT_ONLINE, payload)
    }

    /**
     * Delivers [payload] to one endpoint with bounded retries.
     *
     * Recording invariant (regression fix): **one attempt = exactly one delivery
     * record**, written once after the HTTP exchange completes. HTTP failures keep
     * their real status code; transport failures (timeout/connect/DNS) record a
     * null code with a "Transport failure:" note. Retries happen only for transport
     * failures and 5xx responses (4xx would fail identically), with exponential
     * backoff; every attempt — including each retry — gets its own record, and the
     * CloudEvent payload (and its id) is identical across attempts so receivers can
     * dedupe. The secret is decrypted once; each attempt re-signs with its own
     * timestamp.
     */
    private suspend fun deliverToEndpoint(
        endpoint: WebhookEndpointEntity,
        eventType: String,
        payload: String
    ): Result<Int> {
        if (!endpoint.url.startsWith("https://")) {
            val msg = "Blocked non-HTTPS webhook URL"
            val now = System.currentTimeMillis()
            webhookDao.updateDeliveryOutcome(endpoint.id, null, msg, now)
            webhookDao.insertDelivery(
                WebhookDeliveryEntity(
                    webhookId = endpoint.id,
                    eventType = eventType,
                    targetUrl = endpoint.url,
                    httpStatus = null,
                    success = false,
                    responseNote = msg,
                    attemptedAt = now
                )
            )
            webhookDao.trimOldDeliveries()
            return Result.failure(IllegalArgumentException(msg))
        }

        val secret = crypto.decrypt(endpoint.encryptedSigningSecret)
        val safeMaxAttempts = maxAttempts.coerceIn(1, 5)
        var lastFailure: Throwable = IllegalStateException("Webhook delivery failed")

        for (attempt in 1..safeMaxAttempts) {
            val now = System.currentTimeMillis()
            val signature = if (secret.isNotBlank()) {
                crypto.computeHmacSha256(secret, "$now.$payload")
            } else {
                ""
            }
            val requestBuilder = Request.Builder()
                .url(endpoint.url)
                .post(payload.toRequestBody(jsonMediaType))
                .header("Content-Type", "application/cloudevents+json; charset=utf-8")
                .header("X-ALO-Event", eventType)
                .header("X-ALO-Timestamp", now.toString())
            if (signature.isNotBlank()) {
                requestBuilder.header("X-ALO-Signature", "sha256=$signature")
                requestBuilder.header("X-Webhook-Signature", signature)
            }

            var httpCode: Int? = null
            var responseMessage = ""
            var transportError: String? = null
            try {
                client.newCall(requestBuilder.build()).execute().use { response ->
                    httpCode = response.code
                    responseMessage = response.message
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                transportError = ex.message ?: ex.javaClass.simpleName
            }

            val ok = httpCode != null && httpCode in 200..299
            val note = when {
                transportError != null -> "Transport failure: $transportError"
                ok -> "Delivered (HTTP $httpCode)"
                else -> "HTTP $httpCode $responseMessage"
            }
            // Single authoritative record for this attempt.
            webhookDao.updateDeliveryOutcome(endpoint.id, httpCode, if (ok) null else note, now)
            webhookDao.insertDelivery(
                WebhookDeliveryEntity(
                    webhookId = endpoint.id,
                    eventType = eventType,
                    targetUrl = endpoint.url,
                    httpStatus = httpCode,
                    success = ok,
                    responseNote = note,
                    attemptedAt = now
                )
            )
            webhookDao.trimOldDeliveries()

            if (ok) return Result.success(httpCode!!)
            lastFailure = IllegalStateException(note)
            val retryable = transportError != null || (httpCode ?: 0) >= 500
            if (!retryable || attempt == safeMaxAttempts) {
                return Result.failure(lastFailure)
            }
            delay(retryBaseDelayMs * (1L shl (attempt - 1)))
        }
        return Result.failure(lastFailure)
    }

    fun buildCloudEventJson(
        eventType: String,
        deviceId: String,
        data: Map<String, Any?>
    ): String {
        val isoFormatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val dataJson = JSONObject()
        for ((k, v) in data) {
            dataJson.put(k, v ?: JSONObject.NULL)
        }
        return JSONObject().apply {
            put("specversion", "1.0")
            put("id", UUID.randomUUID().toString())
            put("source", "/alo-gateway/${deviceId.ifBlank { "local" }}")
            put("type", eventType)
            put("datacontenttype", "application/json")
            put("time", isoFormatter.format(Date()))
            put("data", dataJson)
        }.toString()
    }
}
