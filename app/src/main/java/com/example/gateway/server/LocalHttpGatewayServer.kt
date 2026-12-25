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
import kotlinx.coroutines.sync.Semaphore
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.InetAddress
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
        val organizationId: String,
        val companyCode: String,
        val project: com.example.gateway.calling.data.BoundProjectEntity?,
        val credentialId: String,
        val permissions: Set<String>,
        val deviceId: String
    ) {
        val isMasterKey get() = project == null
        fun permits(permission: String) = isMasterKey || permission in permissions
        val idempotencyScope get() = "$organizationId:${project?.id ?: "MASTER"}"
    }
    companion object {
        private const val MAX_BODY_BYTES = 65_536
        private const val MAX_BULK_ITEMS = 50
        private const val MAX_HEADERS = 48
        private const val MAX_HEADER_BYTES = 16_384
        // Authentication throttling: 10 failed keys per 10 min per supplied-key
        // hash engages a 15 min lockout; successful auth resets the counter.
        private const val MAX_AUTH_FAILURES = 10
        private const val AUTH_WINDOW_MS = 10 * 60_000L
        private const val AUTH_LOCKOUT_MS = 15 * 60_000L
        // Per-credential request ceiling (device SMS limits apply on top).
        private const val MAX_REQUESTS_PER_MINUTE = 900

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

    private val authLimiter = com.example.gateway.security.SlidingWindowRateLimiter()
    private val requestLimiter = com.example.gateway.security.SlidingWindowRateLimiter()
    private val connections = Semaphore(12)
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
                // Plain HTTP is never exposed to the LAN; remote access requires a local secure tunnel.
                val socket = ServerSocket(port, 32, InetAddress.getByName("127.0.0.1"))
                serverSocket = socket
                runningPort = port
                database.auditLogDao().insert(
                    AuditLogEntity(
                        category = "LOCAL_API",
                        severity = AuditSeverity.INFO.name,
                        title = "Private HTTP gateway listening",
                        detail = "Loopback-only port $port; remote access requires a secure tunnel."
                    )
                )
                while (isActive && !socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    if (!connections.tryAcquire()) {
                        client.close()
                    } else {
                        launch {
                            try { handleClient(client) } catch (_: Exception) { client.close() }
                            finally { connections.release() }
                        }
                    }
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
            sock.soTimeout = 2_000
            val deadline = System.currentTimeMillis() + 10_000L
            val input = BufferedInputStream(sock.getInputStream())
            val output = sock.getOutputStream()

            val requestLine = try { readLine(input, deadline) } catch (_: IllegalArgumentException) {
                writeJson(output, 431, errorJson("Request line too large or too slow"))
                return
            } ?: return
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
            var headerBytes = 0
            while (true) {
                val line = try { readLine(input, deadline) } catch (_: IllegalArgumentException) {
                    writeJson(output, 431, errorJson("Request headers too large or too slow"))
                    return
                } ?: return
                if (line.isEmpty()) break
                headerBytes += line.length + 2
                if (headers.size >= MAX_HEADERS || headerBytes > MAX_HEADER_BYTES) {
                    writeJson(output, 431, errorJson("Request headers too large"))
                    return
                }
                val idx = line.indexOf(':')
                if (idx <= 0) {
                    writeJson(output, 400, errorJson("Malformed header"))
                    return
                }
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

            // Throttle authentication attempts before any credential decryption work:
            // the limiter key is a SHA-256 prefix of the supplied key, never the key.
            val authKey = com.example.gateway.security.rateLimitKeyFor(suppliedKey)
            if (authLimiter.isBlocked(authKey, MAX_AUTH_FAILURES, AUTH_WINDOW_MS)) {
                val retryMs = authLimiter.retryAfterMs(authKey, MAX_AUTH_FAILURES, AUTH_WINDOW_MS)
                writeJson(output, 429, errorJson("Too many authentication failures; retry after ${retryMs}ms"))
                return
            }

            val principal: AuthPrincipal? = authenticatePrincipal(expectedKey, suppliedKey)
            if (principal == null) {
                val wasBlocked = authLimiter.isBlocked(authKey, MAX_AUTH_FAILURES, AUTH_WINDOW_MS)
                authLimiter.prune(AUTH_WINDOW_MS)
                authLimiter.tryAcquire(authKey, MAX_AUTH_FAILURES, AUTH_WINDOW_MS, AUTH_LOCKOUT_MS)
                if (!wasBlocked && authLimiter.isBlocked(authKey, MAX_AUTH_FAILURES, AUTH_WINDOW_MS)) {
                    database.auditLogDao().insert(
                        AuditLogEntity(
                            category = "LOCAL_API",
                            severity = AuditSeverity.WARN.name,
                            title = "Local API authentication lockout engaged",
                            detail = "Credential-hash prefix ${authKey.take(8)} locked after repeated failures."
                        )
                    )
                }
                writeJson(output, 401, errorJson("Unauthorized: private ALO project or gateway x-api-key required"))
                return
            }
            authLimiter.reset(authKey)
            if (!requestLimiter.tryAcquire(
                    "cred:${principal.credentialId}",
                    MAX_REQUESTS_PER_MINUTE,
                    60_000L
                )
            ) {
                writeJson(output, 429, errorJson("Per-credential request limit exceeded"))
                return
            }
            principal.project?.let { prj ->
                database.boundProjectDao().markUsed(prj.id, System.currentTimeMillis())
            }

            if (headers.containsKey("transfer-encoding")) {
                writeJson(output, 400, errorJson("Transfer-Encoding is unsupported"))
                return
            }
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            if (contentLength < 0 || (headers.containsKey("content-length") && headers["content-length"]?.toIntOrNull() == null)) {
                writeJson(output, 400, errorJson("Invalid Content-Length"))
                return
            }
            if (contentLength > MAX_BODY_BYTES) {
                writeJson(output, 413, errorJson("Payload too large (max $MAX_BODY_BYTES bytes)"))
                return
            }
            val bodyString = if (contentLength > 0) {
                val buf = ByteArray(contentLength)
                var readTotal = 0
                while (readTotal < contentLength) {
                    if (System.currentTimeMillis() > deadline) {
                        writeJson(output, 400, errorJson("Request timed out"))
                        return
                    }
                    val count = input.read(buf, readTotal, contentLength - readTotal)
                    if (count == -1) break
                    readTotal += count
                }
                if (readTotal != contentLength) {
                    writeJson(output, 400, errorJson("Incomplete request body"))
                    return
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
            val config = prefsStore.configFlow.first()
            return AuthPrincipal(config.organizationId, "ALL", null, "MASTER",
                setOf("ALL"), config.deviceId)
        }
        val activeProjects = database.boundProjectDao().getActiveProjects()
        for (prj in activeProjects) {
            if (!prj.isPrivateLocked) continue
            val decrypted = crypto.decrypt(prj.encryptedApiKey)
            if (decrypted.isNotBlank() && constantTimeEquals(decrypted, supplied)) {
                val config = prefsStore.configFlow.first()
                return AuthPrincipal(config.organizationId, prj.productCode.uppercase(), prj,
                    prj.id, prj.allowedChannelsCsv.split(',').map { it.trim().uppercase() }.toSet(),
                    config.deviceId)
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
        if (principal.project != null && (path.startsWith("/v1/control-center/") ||
                    path.startsWith("/v1/ai/") || path.startsWith("/v1/alore/") ||
                    path == "/v1/sims")) {
            writeJson(output, 403, errorJson("Master credential required"))
            return
        }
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
                if (principal.project != null) {
                    writeJson(output, 200, JSONObject().put("ok", true).put("status", "online")
                        .put("projectId", principal.project.id))
                    return
                }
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
                if (!principal.permits("SMS") && !principal.permits("OTP")) {
                    writeJson(output, 403, errorJson("Sender channel permission required"))
                    return
                }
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
                if (!principal.permits("OTP")) {
                    writeJson(output, 403, errorJson("OTP permission required"))
                    return
                }
                val companyCode = json.optString("companyCode", prj?.productCode ?: "ALO_EDUCATION").trim().uppercase()
                if (prj != null && companyCode != principal.companyCode) {
                    writeJson(output, 403, errorJson("Company scope mismatch"))
                    return
                }
                val phone = json.optString("phone", json.optString("to", ""))
                val email = json.optString("email", "")
                val preferWhatsApp = json.optBoolean("preferWhatsApp", true)
                val otpRes = zeroCostOtpRouter.dispatchFreeOtp(
                    companyCode = companyCode,
                    recipientPhone = phone,
                    recipientEmail = email,
                    preferWhatsApp = preferWhatsApp,
                    customBrandName = prj?.name.orEmpty(),
                    projectId = prj?.id.orEmpty(),
                    organizationId = if (prj == null) "" else principal.organizationId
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
                if (!principal.permits("OTP")) {
                    writeJson(output, 403, errorJson("OTP permission required"))
                    return
                }
                val company = json.optString("companyCode", principal.project?.productCode ?: "ALO_EDUCATION").trim().uppercase()
                if (principal.project != null && company != principal.companyCode) {
                    writeJson(output, 403, errorJson("Company scope mismatch"))
                    return
                }
                val recipient = json.optString("recipient", json.optString("phone", json.optString("email", "")))
                val code = json.optString("code", "")
                val verify = zeroCostOtpRouter.verifyOtp(recipient, code, company,
                    principal.project?.id.orEmpty(), if (principal.isMasterKey) "" else principal.organizationId)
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
                if (!principal.permits("SMS")) {
                    writeJson(output, 403, errorJson("SMS permission required"))
                    return
                }
                val json = runCatching { JSONObject(body) }.getOrNull()
                if (json == null) {
                    writeJson(output, 400, errorJson("Invalid JSON payload"))
                    return
                }
                val result = enqueueAndDispatchFromJson(json, principal)
                writeJson(output, result.first, result.second)
            }

            method == "POST" && path == "/v1/messages/bulk" -> {
                val prj = principal.project
                if (!principal.permits("SMS")) {
                    writeJson(output, 403, errorJson("SMS permission required"))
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
                    val (_, resJson) = enqueueAndDispatchFromJson(item, principal)
                    results.put(resJson)
                }
                writeJson(output, 202, JSONObject().put("ok", true).put("results", results))
            }

            method == "GET" && path == "/v1/messages" -> {
                if (!principal.permits("SMS")) {
                    writeJson(output, 403, errorJson("SMS permission required"))
                    return
                }
                val jobs = database.smsJobDao().observeRecentJobs().first()
                    .filter { principal.isMasterKey || it.direction == "PRJ:${principal.project?.id}" }.take(50)
                // Inbound messages have no project ownership. Never disclose them to project keys.
                val inbound = if (principal.isMasterKey) database.inboundSmsDao().observeRecentInbound().first().take(50)
                    else emptyList()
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
                if (!principal.permits("SMS")) {
                    writeJson(output, 403, errorJson("SMS permission required"))
                    return
                }
                if (job == null || (!principal.isMasterKey && job.direction != "PRJ:${principal.project?.id}")) {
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
        principal: AuthPrincipal
    ): Pair<Int, JSONObject> {
        val project = principal.project
        val to = json.optString("to", "").trim()
        val rawContent = json.optString("content", json.optString("message", ""))
        val encryptedFlag = json.optBoolean("encrypted", false)
        if (project?.assignedSimSubscriptionId != null && json.has("simSubscriptionId") &&
            json.optInt("simSubscriptionId") != project.assignedSimSubscriptionId) {
            return 403 to errorJson("Project SIM scope mismatch")
        }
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

        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest("$to\u0000$resolvedContent\u0000${simSubId ?: -1}".toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        suspend fun duplicate(): Pair<Int, JSONObject> {
            val existing = database.smsJobDao().getByScopedIdempotencyKey(principal.idempotencyScope, idempotency)
                ?: return 409 to errorJson("Idempotency reservation conflict")
            if (existing.payloadFingerprint != fingerprint) {
                return 409 to errorJson("Idempotency key reused with a different payload")
            }
            return 200 to JSONObject().put("ok", true).put("deduplicated", true)
                .put("data", jobToJson(existing))
        }
        if (database.smsJobDao().getByScopedIdempotencyKey(principal.idempotencyScope, idempotency) != null) {
            return duplicate()
        }

        val segInfo = SmsSegmentCalculator.analyze(resolvedContent)
        val jobId = "gw-${UUID.randomUUID().toString().take(12)}"
        val job = SmsJobEntity(
            id = jobId,
            remoteJobId = null,
            idempotencyKey = idempotency,
            idempotencyScope = principal.idempotencyScope,
            payloadFingerprint = fingerprint,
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
        if (database.smsJobDao().insertIfAbsent(job) == -1L) return duplicate()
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
            431 -> "Request Header Fields Too Large"
            409 -> "Conflict"
            422 -> "Unprocessable Entity"
            429 -> "Too Many Requests"
            502 -> "Bad Gateway"
            else -> "Error"
        }
        val payloadBytes = body.toString().toByteArray(StandardCharsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 $statusCode $statusText\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${payloadBytes.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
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
            append("Cache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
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

    private fun readLine(input: BufferedInputStream, deadline: Long): String? {
        val baos = ByteArrayOutputStream()
        var foundAny = false
        while (true) {
            if (System.currentTimeMillis() > deadline) throw IllegalArgumentException("Request timeout")
            val b = input.read()
            if (b == -1) {
                return if (foundAny) baos.toString(StandardCharsets.US_ASCII.name()) else null
            }
            foundAny = true
            if (b == '\n'.code) break
            if (b != '\r'.code) baos.write(b)
            if (baos.size() > 8192) throw IllegalArgumentException("Request line or header too long")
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
