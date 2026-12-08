package com.example.gateway.server

import com.example.gateway.data.local.AloGatewayDatabase
import com.example.gateway.data.local.AuditLogEntity
import com.example.gateway.data.local.AuditSeverity
import com.example.gateway.data.local.SmsJobEntity
import com.example.gateway.data.local.SmsJobStatus
import com.example.gateway.otp.ZeroCostOtpRouter
import com.example.gateway.security.E2eeCipher
import com.example.gateway.security.GatewayPreferencesStore
import com.example.gateway.sms.SmsDispatcher
import com.example.gateway.sms.SmsSegmentCalculator
import com.example.gateway.telemetry.DeviceTelemetryCollector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

/**
 * Zero-cost, self-hosted HTTP/1.1 REST API server running directly on the Android device.
 * Exposes httpSMS-compatible endpoints (/v1/messages/send, /v1/otp/send, /v1/otp/verify, /v1/numbers)
 * authenticated strictly via private `x-api-key` or `Authorization: Bearer <key>`.
 */
class LocalHttpGatewayServer(
    private val database: AloGatewayDatabase,
    private val prefsStore: GatewayPreferencesStore,
    private val crypto: com.example.gateway.security.KeystoreCryptoManager,
    private val telemetryCollector: DeviceTelemetryCollector,
    private val smsDispatcher: SmsDispatcher,
    private val zeroCostOtpRouter: ZeroCostOtpRouter,
    private val controlCenterHandler: ControlCenterHttpHandler
) {
    private data class AuthPrincipal(
        val isMasterKey: Boolean,
        val project: com.example.gateway.calling.data.BoundProjectEntity? = null
    )
    companion object {
        private const val MAX_BODY_BYTES = 65_536
        private const val MAX_BULK_ITEMS = 50

        fun discoverLocalIpv4Addresses(): List<String> {
            return runCatching {
                val results = mutableListOf<String>()
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
                while (interfaces.hasMoreElements()) {
                    val iface = interfaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            addr.hostAddress?.let { results.add(it) }
                        }
                    }
                }
                results
            }.getOrDefault(emptyList())
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    @Volatile
    var runningPort: Int? = null
        private set

    fun start(port: Int) {
        if (acceptJob?.isActive == true && runningPort == port) return
        stop()
        acceptJob = scope.launch {
            runCatching {
                val socket = ServerSocket(port)
                serverSocket = socket
                runningPort = port
                database.auditLogDao().insert(
                    AuditLogEntity(
                        category = "LOCAL_API",
                        severity = AuditSeverity.INFO.name,
                        title = "Private HTTP gateway listening",
                        detail = "Bound on port $port (private ALO project keys enforced, zero public signup)."
                    )
                )
                while (isActive && !socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    launch { handleClient(client) }
                }
            }.onFailure { ex ->
                runningPort = null
                database.auditLogDao().insert(
                    AuditLogEntity(
                        category = "LOCAL_API",
                        severity = AuditSeverity.ERROR.name,
                        title = "Local HTTP server error",
                        detail = ex.message ?: "Failed to bind port $port"
                    )
                )
            }
        }
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
        runningPort = null
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 10_000
            val input = BufferedInputStream(sock.getInputStream())
            val output = sock.getOutputStream()

            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) {
                writeJson(output, 400, errorJson("Malformed HTTP request line"))
                return
            }
            val method = parts[0].uppercase()
            val fullTarget = parts[1]
            val rawPath = fullTarget.substringBefore("?")
            val queryParams = parseQueryParams(fullTarget.substringAfter("?", ""))

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) {
                    headers[line.substring(0, idx).trim().lowercase()] =
                        line.substring(idx + 1).trim()
                }
            }

            // Serve embedded Control Center Web UI shell (zero secrets in HTML; user enters x-api-key in browser)
            if (method == "GET" && (rawPath == "/" || rawPath == "/control-center")) {
                writeHtml(output, 200, ControlCenterWebHtml.buildPage())
                return
            }

            // Authenticate via private master x-api-key or active project-scoped x-api-key
            val expectedKey = prefsStore.getDecryptedLocalServerApiKey()
            val suppliedKey = headers["x-api-key"]
                ?: headers["authorization"]?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
                    ?.substring(7)?.trim()
                ?: ""

            val principal: AuthPrincipal? = authenticatePrincipal(expectedKey, suppliedKey)
            if (principal == null) {
                writeJson(output, 401, errorJson("Unauthorized: private ALO project or gateway x-api-key required"))
                return
            }
            principal.project?.let { prj ->
                database.boundProjectDao().markUsed(prj.id, System.currentTimeMillis())
            }

            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            if (contentLength > MAX_BODY_BYTES) {
                writeJson(output, 413, errorJson("Payload too large (max $MAX_BODY_BYTES bytes)"))
                return
            }
            val bodyString = if (contentLength > 0) {
                val buf = ByteArray(contentLength)
                var readTotal = 0
                while (readTotal < contentLength) {
                    val count = input.read(buf, readTotal, contentLength - readTotal)
                    if (count == -1) break
                    readTotal += count
                }
                String(buf, 0, readTotal, StandardCharsets.UTF_8)
            } else {
                ""
            }

            routeRequest(method, rawPath, queryParams["companyCode"], bodyString, principal, output)
        }
    }

    private suspend fun authenticatePrincipal(expectedMaster: String, supplied: String): AuthPrincipal? {
        if (supplied.isBlank()) return null
        if (expectedMaster.isNotBlank() && constantTimeEquals(expectedMaster, supplied)) {
            return AuthPrincipal(isMasterKey = true, project = null)
        }
        val activeProjects = database.boundProjectDao().getActiveProjects()
        for (prj in activeProjects) {
            if (!prj.isPrivateLocked) continue
            val decrypted = crypto.decrypt(prj.encryptedApiKey)
            if (decrypted.isNotBlank() && constantTimeEquals(decrypted, supplied)) {
                return AuthPrincipal(isMasterKey = false, project = prj)
            }
        }
        return null
    }

    private suspend fun routeRequest(
        method: String,
        path: String,
        queryCompanyCode: String?,
        body: String,
        principal: AuthPrincipal,
        output: OutputStream
    ) {
        val controlCenterResult = controlCenterHandler.tryHandle(
            method = method,
            path = path,
            queryCompanyCode = queryCompanyCode,
            body = body,
            project = principal.project
        )
        if (controlCenterResult != null) {
            writeJson(output, controlCenterResult.first, controlCenterResult.second)
            return
        }

        when {
            method == "GET" && (path == "/v1/health" || path == "/health") -> {
                val telemetry = telemetryCollector.captureAndSyncSimConfigs()
                val queueDepth = database.smsJobDao().observeQueueDepth().first()
                val config = prefsStore.configFlow.first()
                val json = JSONObject().apply {
                    put("ok", true)
                    put("status", "online")
                    put("privateInternalOnly", true)
                    put("publicSignupAllowed", false)
                    put("deviceId", config.deviceId)
                    put("projectId", principal.project?.id ?: "MASTER_ADMIN")
                    put("batteryPercent", telemetry.batteryPercent)
                    put("isCharging", telemetry.isCharging)
                    put("networkType", telemetry.networkType)
                    put("activeSims", telemetry.sims.size)
                    put("queueDepth", queueDepth)
                    put("e2eeEnabled", config.e2eeEnabled)
                }
                writeJson(output, 200, json)
            }

            method == "GET" && path == "/v1/projects/verify" -> {
                val prj = principal.project
                val json = JSONObject().apply {
                    put("ok", true)
                    put("privateInternalOnly", true)
                    put("scope", if (prj == null) "MASTER_GATEWAY" else "BOUND_PROJECT")
                    put("projectId", prj?.id ?: JSONObject.NULL)
                    put("projectName", prj?.name ?: "Master ALO Gateway")
                    put("productCode", prj?.productCode ?: "ALL")
                    put("branchScope", prj?.branchScope ?: "ALL")
                    put("senderPhoneLabel", prj?.senderPhoneLabel ?: JSONObject.NULL)
                    put("senderEmailAddress", prj?.senderEmailAddress ?: JSONObject.NULL)
                    put("smtpHostLabel", prj?.smtpHostLabel ?: JSONObject.NULL)
                    put("allowedChannels", prj?.allowedChannelsCsv ?: "ALL")
                }
                writeJson(output, 200, json)
            }

            method == "GET" && path == "/v1/sims" -> {
                val sims = database.simConfigDao().getAllSync()
                val arr = JSONArray()
                sims.forEach { sim ->
                    arr.put(JSONObject().apply {
                        put("subscriptionId", sim.subscriptionId)
                        put("slotIndex", sim.slotIndex)
                        put("carrierName", sim.carrierName)
                        put("countryIso", sim.countryIso)
                        put("enabled", sim.isEnabled)
                        put("perMinuteLimit", sim.perMinuteLimit)
                        put("sentToday", sim.sentToday)
                    })
                }
                writeJson(output, 200, JSONObject().put("ok", true).put("sims", arr))
            }

            method == "GET" && path == "/v1/numbers" -> {
                val prj = principal.project
                val channels = database.senderChannelDao().getActiveOrdered()
                    .filter { ch ->
                        prj == null || ch.companyCode.equals("ALL", ignoreCase = true) ||
                            ch.companyCode.equals(prj.productCode, ignoreCase = true)
                    }
                val arr = JSONArray()
                channels.forEach { ch ->
                    arr.put(JSONObject().apply {
                        put("id", ch.id)
                        put("companyCode", ch.companyCode)
                        put("label", ch.label)
                        put("channelType", ch.channelType)
                        put("addressOrPhone", ch.addressOrPhone)
                        put("priorityOrder", ch.priorityOrder)
                        put("costPerMessage", 0)
                    })
                }
                writeJson(output, 200, JSONObject().put("ok", true).put("privateInternalOnly", true).put("channels", arr))
            }

            method == "POST" && path == "/v1/otp/send" -> {
                val json = runCatching { JSONObject(body) }.getOrNull()
                if (json == null) {
                    writeJson(output, 400, errorJson("Invalid JSON payload"))
                    return
                }
                val prj = principal.project
                val companyCode = json.optString("companyCode", prj?.productCode ?: "ALO_EDUCATION")
                val phone = json.optString("phone", json.optString("to", ""))
                val email = json.optString("email", "")
                val preferWhatsApp = json.optBoolean("preferWhatsApp", true)
                val otpRes = zeroCostOtpRouter.dispatchFreeOtp(
                    companyCode = companyCode,
                    recipientPhone = phone,
                    recipientEmail = email,
                    preferWhatsApp = preferWhatsApp,
                    customBrandName = prj?.name.orEmpty()
                )
                if (otpRes.isSuccess) {
                    val out = otpRes.getOrThrow()
                    writeJson(output, 202, JSONObject().apply {
                        put("ok", true)
                        put("privateInternalOnly", true)
                        put("cost", 0)
                        put("challengeId", out.challengeId)
                        put("companyCode", out.companyCode)
                        put("channelUsed", out.channelUsed)
                        put("senderAddress", out.senderAddress)
                        put("deliveryNote", out.deliveryNote)
                        put("expiresAt", out.expiresAt)
                    })
                } else {
                    writeJson(output, 422, errorJson(otpRes.exceptionOrNull()?.message ?: "OTP waterfall failed"))
                }
            }

            method == "POST" && path == "/v1/otp/verify" -> {
                val json = runCatching { JSONObject(body) }.getOrNull()
                if (json == null) {
                    writeJson(output, 400, errorJson("Invalid JSON payload"))
                    return
                }
                val recipient = json.optString("recipient", json.optString("phone", json.optString("email", "")))
                val code = json.optString("code", "")
                val verify = zeroCostOtpRouter.verifyOtp(recipient, code)
                writeJson(output, if (verify.verified) 200 else 400, JSONObject().apply {
                    put("ok", verify.verified)
                    put("verified", verify.verified)
                    put("challengeId", verify.challengeId ?: JSONObject.NULL)
                    put("companyCode", verify.companyCode ?: JSONObject.NULL)
                    put("message", verify.message)
                })
            }

            method == "POST" && path == "/v1/messages/send" -> {
                val prj = principal.project
                if (prj != null && !prj.allowedChannelsCsv.contains("SMS", ignoreCase = true)) {
                    writeJson(output, 403, errorJson("Project '${prj.name}' is not permitted on SMS channel"))
                    return
                }
                val json = runCatching { JSONObject(body) }.getOrNull()
                if (json == null) {
                    writeJson(output, 400, errorJson("Invalid JSON payload"))
                    return
                }
                val result = enqueueAndDispatchFromJson(json, prj)
                writeJson(output, result.first, result.second)
            }

            method == "POST" && path == "/v1/messages/bulk" -> {
                val prj = principal.project
                if (prj != null && !prj.allowedChannelsCsv.contains("SMS", ignoreCase = true)) {
                    writeJson(output, 403, errorJson("Project '${prj.name}' is not permitted on SMS channel"))
                    return
                }
                val json = runCatching { JSONObject(body) }.getOrNull()
                val items = json?.optJSONArray("messages")
                if (items == null || items.length() == 0) {
                    writeJson(output, 400, errorJson("Provide non-empty 'messages' array"))
                    return
                }
                if (items.length() > MAX_BULK_ITEMS) {
                    writeJson(output, 400, errorJson("Max $MAX_BULK_ITEMS messages per bulk request"))
                    return
                }
                val results = JSONArray()
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    val (_, resJson) = enqueueAndDispatchFromJson(item, prj)
                    results.put(resJson)
                }
                writeJson(output, 202, JSONObject().put("ok", true).put("results", results))
            }

            method == "GET" && path == "/v1/messages" -> {
                val jobs = database.smsJobDao().observeRecentJobs().first().take(50)
                val inbound = database.inboundSmsDao().observeRecentInbound().first().take(50)
                val outboundArr = JSONArray().apply { jobs.forEach { put(jobToJson(it)) } }
                val inboundArr = JSONArray().apply {
                    inbound.forEach { sms ->
                        put(JSONObject().apply {
                            put("id", sms.id)
                            put("from", sms.sender)
                            put("content", sms.body)
                            put("simSubscriptionId", sms.simSubscriptionId ?: JSONObject.NULL)
                            put("receivedAt", sms.receivedAt)
                        })
                    }
                }
                writeJson(
                    output,
                    200,
                    JSONObject().put("ok", true).put("outbound", outboundArr).put("inbound", inboundArr)
                )
            }

            method == "GET" && path.startsWith("/v1/messages/") -> {
                val id = path.removePrefix("/v1/messages/").trim()
                val job = database.smsJobDao().getById(id)
                if (job == null) {
                    writeJson(output, 404, errorJson("Message not found"))
                } else {
                    writeJson(output, 200, JSONObject().put("ok", true).put("data", jobToJson(job)))
                }
            }

            else -> writeJson(output, 404, errorJson("Route not found: $method $path"))
        }
    }

    private suspend fun enqueueAndDispatchFromJson(
        json: JSONObject,
        project: com.example.gateway.calling.data.BoundProjectEntity? = null
    ): Pair<Int, JSONObject> {
        val to = json.optString("to", "").trim()
        val rawContent = json.optString("content", json.optString("message", ""))
        val encryptedFlag = json.optBoolean("encrypted", false)
        val simSubId = if (json.has("simSubscriptionId") && !json.isNull("simSubscriptionId")) {
            json.optInt("simSubscriptionId")
        } else {
            project?.assignedSimSubscriptionId
        }
        val idempotency = json.optString("requestId", json.optString("idempotencyKey", ""))
            .ifBlank { "http-${UUID.randomUUID()}" }

        if (!SmsSegmentCalculator.isValidPhoneNumber(to)) {
            return 400 to errorJson("Invalid recipient phone number (expected E.164)")
        }
        if (rawContent.isBlank()) {
            return 400 to errorJson("Field 'content' (or 'message') is required")
        }

        val resolvedContent = if (encryptedFlag || E2eeCipher.isEncryptedPayload(rawContent)) {
            val passphrase = prefsStore.getDecryptedE2eePassphrase()
            val decrypted = E2eeCipher.decrypt(rawContent, passphrase)
            if (decrypted.isFailure) {
                return 400 to errorJson("E2EE decryption failed: ${decrypted.exceptionOrNull()?.message}")
            }
            decrypted.getOrThrow()
        } else {
            rawContent
        }

        // Idempotency check
        val existing = database.smsJobDao().getByIdempotencyKey(idempotency)
        if (existing != null) {
            return 200 to JSONObject().apply {
                put("ok", true)
                put("deduplicated", true)
                put("data", jobToJson(existing))
            }
        }

        val segInfo = SmsSegmentCalculator.analyze(resolvedContent)
        val jobId = "gw-${UUID.randomUUID().toString().take(12)}"
        val job = SmsJobEntity(
            id = jobId,
            remoteJobId = null,
            idempotencyKey = idempotency,
            recipient = SmsSegmentCalculator.normalizePhoneNumber(to),
            body = resolvedContent,
            simSubscriptionId = simSubId,
            simSlotIndex = null,
            segmentCount = segInfo.segmentCount.coerceAtLeast(1),
            isUnicode = segInfo.isUnicode,
            priority = 2,
            status = SmsJobStatus.ACCEPTED.name,
            direction = project?.let { "PRJ:${it.id}" } ?: "LOCAL_API",
            campaignId = project?.productCode
        )
        database.smsJobDao().upsert(job)
        smsDispatcher.dispatchJob(job)
        val updated = database.smsJobDao().getById(jobId) ?: job
        return 202 to JSONObject().apply {
            put("ok", true)
            put("data", jobToJson(updated))
        }
    }

    private fun jobToJson(job: SmsJobEntity): JSONObject = JSONObject().apply {
        put("id", job.id)
        put("to", job.recipient)
        put("status", SmsJobStatus.fromString(job.status).apiValue)
        put("segmentCount", job.segmentCount)
        put("direction", job.direction)
        put("acceptedAt", job.acceptedAt)
        put("submittedAt", job.submittedAt ?: JSONObject.NULL)
        put("sentAt", job.sentAt ?: JSONObject.NULL)
        put("deliveredAt", job.deliveredAt ?: JSONObject.NULL)
        put("errorCode", job.errorCode ?: JSONObject.NULL)
        put("errorMessage", job.errorMessage ?: JSONObject.NULL)
    }

    private fun errorJson(message: String): JSONObject = JSONObject().apply {
        put("ok", false)
        put("error", message)
    }

    private fun writeJson(output: OutputStream, statusCode: Int, body: JSONObject) {
        val statusText = when (statusCode) {
            200 -> "OK"
            202 -> "Accepted"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            413 -> "Payload Too Large"
            422 -> "Unprocessable Entity"
            502 -> "Bad Gateway"
            else -> "Error"
        }
        val payloadBytes = body.toString().toByteArray(StandardCharsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 $statusCode $statusText\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${payloadBytes.size}\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)
        output.write(header)
        output.write(payloadBytes)
        output.flush()
    }

    private fun writeHtml(output: OutputStream, statusCode: Int, html: String) {
        val payloadBytes = html.toByteArray(StandardCharsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 $statusCode OK\r\n")
            append("Content-Type: text/html; charset=utf-8\r\n")
            append("Content-Length: ${payloadBytes.size}\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)
        output.write(header)
        output.write(payloadBytes)
        output.flush()
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        return rawQuery.split("&")
            .mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null
                else {
                    val key = java.net.URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                    val value = java.net.URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                    key to value
                }
            }
            .toMap()
    }

    private fun readLine(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream()
        var foundAny = false
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (foundAny) baos.toString(StandardCharsets.US_ASCII.name()) else null
            }
            foundAny = true
            if (b == '\n'.code) break
            if (b != '\r'.code) baos.write(b)
            if (baos.size() > 8192) break
        }
        return baos.toString(StandardCharsets.US_ASCII.name())
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        return MessageDigest.isEqual(
            a.toByteArray(StandardCharsets.UTF_8),
            b.toByteArray(StandardCharsets.UTF_8)
        )
    }
}
