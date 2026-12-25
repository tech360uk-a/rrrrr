package com.example.gateway.webhook

import com.example.gateway.data.local.WebhookDao
import com.example.gateway.data.local.WebhookDeliveryEntity
import com.example.gateway.data.local.WebhookEndpointEntity
import com.example.gateway.security.KeystoreCryptoManager
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
    private val crypto: KeystoreCryptoManager
) {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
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

    private suspend fun deliverToEndpoint(
        endpoint: WebhookEndpointEntity,
        eventType: String,
        payload: String
    ): Result<Int> {
        val now = System.currentTimeMillis()
        if (!endpoint.url.startsWith("https://")) {
            val msg = "Blocked non-HTTPS webhook URL"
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
            return Result.failure(IllegalArgumentException(msg))
        }

        val secret = crypto.decrypt(endpoint.encryptedSigningSecret)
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

        return runCatching {
            client.newCall(requestBuilder.build()).execute().use { response ->
                val code = response.code
                val ok = response.isSuccessful
                val note = if (ok) "Delivered (HTTP $code)" else "HTTP $code ${response.message}"
                webhookDao.updateDeliveryOutcome(endpoint.id, code, if (ok) null else note, now)
                webhookDao.insertDelivery(
                    WebhookDeliveryEntity(
                        webhookId = endpoint.id,
                        eventType = eventType,
                        targetUrl = endpoint.url,
                        httpStatus = code,
                        success = ok,
                        responseNote = note,
                        attemptedAt = now
                    )
                )
                webhookDao.trimOldDeliveries()
                if (ok) code else throw IllegalStateException(note)
            }
        }.onFailure { ex ->
            val err = ex.message ?: "Connection failed"
            webhookDao.updateDeliveryOutcome(endpoint.id, null, err, now)
            webhookDao.insertDelivery(
                WebhookDeliveryEntity(
                    webhookId = endpoint.id,
                    eventType = eventType,
                    targetUrl = endpoint.url,
                    httpStatus = null,
                    success = false,
                    responseNote = err,
                    attemptedAt = now
                )
            )
            webhookDao.trimOldDeliveries()
        }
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
