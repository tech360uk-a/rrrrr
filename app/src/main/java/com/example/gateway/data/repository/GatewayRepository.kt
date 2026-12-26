package com.example.gateway.data.repository

import android.os.Build
import com.example.BuildConfig
import com.example.gateway.alore.AiCompletionResult
import com.example.gateway.alore.AloReEngine
import com.example.gateway.alore.FreeAiGatewayClient
import com.example.gateway.calling.domain.AloCallingEngine
import com.example.gateway.data.local.AiGatewayEntity
import com.example.gateway.data.local.AloGatewayDatabase
import com.example.gateway.data.local.AuditLogEntity
import com.example.gateway.data.local.AuditSeverity
import com.example.gateway.data.local.BlueprintAnalysisEntity
import com.example.gateway.data.local.InboundSmsEntity
import com.example.gateway.data.local.SimConfigEntity
import com.example.gateway.data.local.SmsJobEntity
import com.example.gateway.data.local.SmsJobStatus
import com.example.gateway.data.local.SmsLogEntity
import com.example.gateway.data.local.WebhookDeliveryEntity
import com.example.gateway.data.local.WebhookEndpointEntity
import com.example.gateway.data.remote.AloNetworkClient
import com.example.gateway.data.remote.EnrollDeviceRequest
import com.example.gateway.data.remote.HeartbeatRequest
import com.example.gateway.data.remote.InboundSmsPayload
import com.example.gateway.data.remote.PublicApiResponse
import com.example.gateway.data.remote.PublicHealthResponse
import com.example.gateway.data.remote.ReportJobStatusRequest
import com.example.gateway.data.remote.RevokeDeviceRequest
import com.example.gateway.data.remote.RotateTokenRequest
import com.example.gateway.data.remote.SendEmailApiRequest
import com.example.gateway.data.remote.SendOtpApiRequest
import com.example.gateway.data.remote.SendSmsApiRequest
import com.example.gateway.data.remote.UsageSummaryResponse
import com.example.gateway.data.remote.VerifyOtpApiRequest
import com.example.gateway.otp.OtpVerifyResult
import com.example.gateway.otp.ZeroCostOtpDispatchResult
import com.example.gateway.otp.ZeroCostOtpRouter
import com.example.gateway.security.AuthHeaderScheme
import com.example.gateway.security.BackendPlatformMode
import com.example.gateway.security.E2eeCipher
import com.example.gateway.security.EnrollmentStatus
import com.example.gateway.security.GatewayConfig
import com.example.gateway.security.GatewayPreferencesStore
import com.example.gateway.security.KeystoreCryptoManager
import com.example.gateway.server.LocalHttpGatewayServer
import com.example.gateway.sms.SmsDispatcher
import com.example.gateway.sms.SmsSegmentCalculator
import com.example.gateway.telemetry.DeviceTelemetryCollector
import com.example.gateway.telemetry.DeviceTelemetrySnapshot
import com.example.gateway.telemetry.SystemHealthMonitor
import com.example.gateway.telemetry.SystemHealthSnapshot
import com.example.gateway.webhook.MqttPublishConfig
import com.example.gateway.webhook.MqttTelemetryClient
import com.example.gateway.webhook.MqttTopicBuilder
import com.example.gateway.webhook.WebhookDispatcher
import com.example.gateway.webhook.WebhookEventTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URI
import java.util.UUID

sealed class OperationOutcome<out T> {
    data class Success<T>(val data: T, val message: String) : OperationOutcome<T>()
    data class Failure(val message: String, val httpCode: Int? = null) : OperationOutcome<Nothing>()
}

data class NodeRegistrationResult(
    val deviceId: String,
    val deviceToken: String,
    val apiSecretKey: String,
    val crmSynced: Boolean,
    val crmSyncNote: String
)

data class BackendHealthProbeResult(
    val targetUrl: String,
    val httpCode: Int,
    val latencyMs: Long,
    val serverStatus: String,
    val summary: String
)

class GatewayRepository(
    val database: AloGatewayDatabase,
    private val networkClient: AloNetworkClient,
    val prefsStore: GatewayPreferencesStore,
    private val crypto: KeystoreCryptoManager,
    private val telemetryCollector: DeviceTelemetryCollector,
    private val smsDispatcher: SmsDispatcher,
    private val webhookDispatcher: WebhookDispatcher,
    private val localHttpServer: LocalHttpGatewayServer,
    private val zeroCostOtpRouter: ZeroCostOtpRouter,
    private val aloReEngine: AloReEngine,
    private val freeAiGatewayClient: FreeAiGatewayClient,
    private val mqttTelemetryClient: MqttTelemetryClient = MqttTelemetryClient(),
    private val systemHealthMonitor: SystemHealthMonitor? = null,
    private val startupRecoveryGate: com.example.gateway.security.StartupRecoveryGate? = null
) {
    private val dispatchMutex = Mutex()
    val configFlow: Flow<GatewayConfig> = prefsStore.configFlow
    val recentJobsFlow: Flow<List<SmsJobEntity>> = database.smsJobDao().observeRecentJobs()
    val recentInboundFlow: Flow<List<InboundSmsEntity>> = database.inboundSmsDao().observeRecentInbound()
    val simConfigsFlow: Flow<List<SimConfigEntity>> = database.simConfigDao().observeSimConfigs()
    val auditLogsFlow: Flow<List<AuditLogEntity>> = database.auditLogDao().observeRecentLogs()
    val queueDepthFlow: Flow<Int> = database.smsJobDao().observeQueueDepth()
    val pendingDispatchJobsFlow: Flow<List<SmsJobEntity>> = database.smsJobDao().observePendingDispatchJobs()
    val webhookEndpointsFlow: Flow<List<WebhookEndpointEntity>> = database.webhookDao().observeEndpoints()
    val webhookDeliveriesFlow: Flow<List<WebhookDeliveryEntity>> = database.webhookDao().observeRecentDeliveries()
    val senderChannelsFlow = database.senderChannelDao().observeAll()
    val otpRecordsFlow = database.otpRecordDao().observeRecent()
    val aiGatewaysFlow = database.aiGatewayDao().observeAll()
    val blueprintsFlow = database.blueprintAnalysisDao().observeAll()
    val smsLogsFlow: Flow<List<SmsLogEntity>> = database.smsLogDao().observeAllLogs()

    fun observeSuccessToday(): Flow<Int> = database.smsJobDao().observeSuccessCountSince(startOfDayMillis())
    fun observeDeliveredToday(): Flow<Int> = database.smsJobDao().observeDeliveredCountSince(startOfDayMillis())
    fun observeFailedToday(): Flow<Int> = database.smsJobDao().observeFailedCountSince(startOfDayMillis())

    suspend fun refreshTelemetry(): DeviceTelemetrySnapshot {
        prefsStore.ensureDeviceId()
        return telemetryCollector.captureAndSyncSimConfigs()
    }

    suspend fun enrollDevice(
        enrollmentToken: String,
        serverBaseUrl: String,
        deviceName: String
    ): OperationOutcome<String> {
        val cleanUrl = serverBaseUrl.trim().trimEnd('/')
        if (!cleanUrl.startsWith("https://")) {
            return OperationOutcome.Failure("Server URL must use HTTPS (e.g., https://gateway.example.com).")
        }
        if (enrollmentToken.isBlank()) {
            return OperationOutcome.Failure("Enrollment token cannot be empty.")
        }

        val deviceId = prefsStore.ensureDeviceId()
        val snapshot = telemetryCollector.captureAndSyncSimConfigs()
        val simConfigs = database.simConfigDao().getAllSync()
        val requestId = UUID.randomUUID().toString()

        return runCatching {
            val response = networkClient.apiFor(cleanUrl).enrollDevice(
                requestId = requestId,
                body = EnrollDeviceRequest(
                    enrollmentToken = enrollmentToken.trim(),
                    deviceId = deviceId,
                    deviceName = deviceName.ifBlank { "${Build.MANUFACTURER} ${Build.MODEL}" },
                    model = Build.MODEL,
                    manufacturer = Build.MANUFACTURER,
                    androidVersion = Build.VERSION.RELEASE ?: "14",
                    appVersion = BuildConfig.VERSION_NAME,
                    sims = telemetryCollector.toDtoList(snapshot, simConfigs)
                )
            )

            val body = response.body()
            if (response.isSuccessful && body != null && body.ok && !body.deviceToken.isNullOrBlank()) {
                val resolvedDeviceId = body.deviceId ?: deviceId
                prefsStore.saveEnrollmentCredentials(
                    deviceId = resolvedDeviceId,
                    organizationId = body.organizationId.orEmpty(),
                    deviceToken = body.deviceToken,
                    deviceSecret = body.deviceSecret.orEmpty(),
                    expiresAt = body.tokenExpiresAt ?: 0L,
                    status = EnrollmentStatus.ACTIVE
                )
                val current = prefsStore.configFlow.first()
                val policy = body.policy
                prefsStore.updateServerSettings(
                    baseUrl = cleanUrl,
                    deviceName = deviceName.ifBlank { current.deviceName },
                    pollIntervalSec = policy?.pollingIntervalSeconds ?: current.pollingIntervalSeconds,
                    heartbeatIntervalSec = policy?.heartbeatIntervalSeconds ?: current.heartbeatIntervalSeconds,
                    maxPerMinute = policy?.maxMessagesPerMinute ?: current.maxMessagesPerMinute,
                    maxPerHour = policy?.maxMessagesPerHour ?: current.maxMessagesPerHour,
                    forwardInbound = current.forwardInboundSms
                )
                if (body.deviceSecret.isNullOrBlank()) {
                    logAudit(
                        category = "ENROLLMENT",
                        severity = AuditSeverity.WARN,
                        title = "Enrollment missing HMAC secret",
                        detail = "Server $cleanUrl issued a deviceToken without deviceSecret; heartbeats require HMAC-SHA256."
                    )
                }
                logAudit(
                    category = "ENROLLMENT",
                    severity = AuditSeverity.INFO,
                    title = "Device enrolled with ALO Labs",
                    detail = "Device ID $resolvedDeviceId linked to $cleanUrl (org=${body.organizationId ?: "default"})."
                )
                OperationOutcome.Success(resolvedDeviceId, "Device enrolled securely.")
            } else {
                val errMsg = body?.error ?: body?.message ?: "HTTP ${response.code()} ${response.message()}"
                logAudit("ENROLLMENT", AuditSeverity.ERROR, "Enrollment rejected", errMsg)
                OperationOutcome.Failure("Enrollment failed: $errMsg", response.code())
            }
        }.getOrElse { ex ->
            val msg = ex.message ?: "Network error contacting $cleanUrl"
            logAudit("ENROLLMENT", AuditSeverity.ERROR, "Enrollment connection error", msg)
            OperationOutcome.Failure("Could not reach $cleanUrl: $msg")
        }
    }

    /**
     * Registers this Android phone as an ALO CRM gateway node by generating a unique Device ID
     * and 256-bit API secret key encrypted in Android Keystore, then attempting an authenticated
     * registration heartbeat with the central ALO CRM endpoint.
     */
    suspend fun registerGatewayNode(
        serverBaseUrl: String,
        deviceName: String,
        organizationId: String = "ALO_CRM",
        regenerateDeviceId: Boolean = false
    ): OperationOutcome<NodeRegistrationResult> {
        val cleanUrl = serverBaseUrl.trim().trimEnd('/')
        if (!cleanUrl.startsWith("https://")) {
            return OperationOutcome.Failure("ALO CRM endpoint must start with https://.")
        }
        val cleanName = deviceName.trim().ifBlank { "${Build.MANUFACTURER} ${Build.MODEL}" }
        val (deviceId, nodeToken, apiSecret) = prefsStore.generateAndStoreNodeCredentials(
            serverBaseUrl = cleanUrl,
            deviceName = cleanName,
            organizationId = organizationId,
            regenerateDeviceId = regenerateDeviceId
        )

        val snapshot = telemetryCollector.captureAndSyncSimConfigs()
        val simConfigs = database.simConfigDao().getAllSync()
        val now = System.currentTimeMillis()
        val signature = crypto.computeHmacSha256(apiSecret, "$deviceId:$now:heartbeat")

        var crmSynced = false
        var crmNote = "Saved in Keystore (ALO CRM offline/unpaired yet)"
        runCatching {
            val response = networkClient.apiFor(cleanUrl).sendHeartbeat(
                bearerToken = "Bearer $nodeToken",
                deviceId = deviceId,
                timestamp = now.toString(),
                signature = signature,
                requestId = UUID.randomUUID().toString(),
                body = HeartbeatRequest(
                    deviceId = deviceId,
                    status = EnrollmentStatus.ACTIVE.name,
                    batteryPercent = snapshot.batteryPercent,
                    isCharging = snapshot.isCharging,
                    networkType = snapshot.networkType,
                    signalDbm = snapshot.primarySignalDbm,
                    queueDepth = database.smsJobDao().observeQueueDepth().first(),
                    activeSimCount = simConfigs.count { it.isEnabled },
                    rateLimitPerMinute = prefsStore.configFlow.first().maxMessagesPerMinute,
                    sims = telemetryCollector.toDtoList(snapshot, simConfigs),
                    timestamp = now
                )
            )
            if (response.isSuccessful && response.body()?.ok == true) {
                crmSynced = true
                crmNote = "Authenticated & synced with $cleanUrl"
                prefsStore.recordHeartbeatResult(true, null)
            } else {
                crmNote = "Generated locally • CRM returned HTTP ${response.code()} (copy Device ID + Secret to CRM)"
                prefsStore.recordHeartbeatResult(false, "HTTP ${response.code()}")
            }
        }.onFailure { ex ->
            crmNote = "Generated locally • CRM unreachable (${ex.message ?: "offline"})"
            prefsStore.recordHeartbeatResult(false, ex.message)
        }

        logAudit(
            category = "REGISTRATION",
            severity = AuditSeverity.INFO,
            title = "Gateway node registered ($deviceId)",
            detail = "Keystore API secret ${crypto.maskCredential(apiSecret)} generated • $crmNote"
        )
        return OperationOutcome.Success(
            data = NodeRegistrationResult(
                deviceId = deviceId,
                deviceToken = nodeToken,
                apiSecretKey = apiSecret,
                crmSynced = crmSynced,
                crmSyncNote = crmNote
            ),
            message = "Device ID & API Secret Key generated. $crmNote"
        )
    }

    suspend fun getDecryptedNodeCredentials(): Pair<String, String>? {
        val config = prefsStore.configFlow.first()
        val secret = prefsStore.getDecryptedDeviceSecret()
        if (config.deviceId.isBlank() || secret.isBlank()) return null
        return config.deviceId to secret
    }

    suspend fun rotateDeviceToken(): OperationOutcome<String> {
        val config = prefsStore.configFlow.first()
        val token = prefsStore.getDecryptedDeviceToken()
        if (token.isBlank()) {
            return OperationOutcome.Failure("Device is not enrolled.")
        }
        return runCatching {
            val response = networkClient.apiFor(config.serverBaseUrl).rotateDeviceToken(
                bearerToken = "Bearer $token",
                deviceId = config.deviceId,
                requestId = UUID.randomUUID().toString(),
                body = RotateTokenRequest(deviceId = config.deviceId)
            )
            val body = response.body()
            if (response.isSuccessful && body != null && body.ok && !body.deviceToken.isNullOrBlank()) {
                prefsStore.updateRotatedToken(
                    deviceToken = body.deviceToken,
                    deviceSecret = body.deviceSecret.orEmpty(),
                    expiresAt = body.tokenExpiresAt ?: 0L
                )
                logAudit("TOKEN", AuditSeverity.INFO, "Device token rotated", "New credential fingerprint stored in Keystore.")
                OperationOutcome.Success(body.deviceToken, "Device token rotated.")
            } else {
                val err = body?.message ?: "HTTP ${response.code()}"
                logAudit("TOKEN", AuditSeverity.ERROR, "Token rotation failed", err)
                OperationOutcome.Failure("Token rotation failed: $err", response.code())
            }
        }.getOrElse { ex ->
            logAudit("TOKEN", AuditSeverity.ERROR, "Token rotation error", ex.message ?: "Unknown")
            OperationOutcome.Failure("Network error: ${ex.message}")
        }
    }

    suspend fun revokeDevice(): OperationOutcome<Unit> {
        val config = prefsStore.configFlow.first()
        val token = prefsStore.getDecryptedDeviceToken()

        var serverNotice = ""
        if (token.isNotBlank()) {
            runCatching {
                val res = networkClient.apiFor(config.serverBaseUrl).revokeDevice(
                    bearerToken = "Bearer $token",
                    deviceId = config.deviceId,
                    requestId = UUID.randomUUID().toString(),
                    body = RevokeDeviceRequest(deviceId = config.deviceId)
                )
                if (!res.isSuccessful) {
                    serverNotice = " (Server returned HTTP ${res.code()}; local key wiped)"
                }
            }.onFailure {
                serverNotice = " (Offline; local key wiped)"
            }
        }
        prefsStore.clearEnrollmentCredentials(EnrollmentStatus.REVOKED)
        logAudit("SECURITY", AuditSeverity.WARN, "Device enrollment revoked", "Encrypted credentials wiped$serverNotice.")
        return OperationOutcome.Success(Unit, "Device enrollment revoked$serverNotice.")
    }

    suspend fun sendHeartbeat(): OperationOutcome<Int> {
        val config = prefsStore.configFlow.first()
        if (config.serverBaseUrl.isBlank()) {
            prefsStore.recordHeartbeatResult(false, "Backend URL not configured")
            return OperationOutcome.Failure("Backend URL not configured. Scan a pairing QR code or set your HTTPS gateway URL.")
        }
        val token = prefsStore.getDecryptedDeviceToken()
        if (token.isBlank()) {
            prefsStore.recordHeartbeatResult(false, "Device not enrolled")
            return OperationOutcome.Failure("Device not enrolled.")
        }
        val secret = prefsStore.getDecryptedDeviceSecret()
        if (secret.isBlank()) {
            prefsStore.recordHeartbeatResult(false, "Device HMAC secret missing — re-pair device via QR")
            return OperationOutcome.Failure("Device HMAC secret missing. Re-pair this device using a fresh QR code from your dashboard.")
        }
        val snapshot = telemetryCollector.captureAndSyncSimConfigs()
        val simConfigs = database.simConfigDao().getAllSync()
        val queueDepth = database.smsJobDao().observeQueueDepth().first()
        val now = System.currentTimeMillis()
        val signature = crypto.computeHmacSha256(secret, "${config.deviceId}:$now:heartbeat")

        return runCatching {
            val response = networkClient.apiFor(config.serverBaseUrl).sendHeartbeat(
                bearerToken = "Bearer $token",
                deviceId = config.deviceId,
                timestamp = now.toString(),
                signature = signature,
                requestId = UUID.randomUUID().toString(),
                body = HeartbeatRequest(
                    deviceId = config.deviceId,
                    status = config.enrollmentStatus.name,
                    batteryPercent = snapshot.batteryPercent,
                    isCharging = snapshot.isCharging,
                    networkType = snapshot.networkType,
                    signalDbm = snapshot.primarySignalDbm,
                    queueDepth = queueDepth,
                    activeSimCount = simConfigs.count { it.isEnabled },
                    rateLimitPerMinute = config.maxMessagesPerMinute,
                    sims = telemetryCollector.toDtoList(snapshot, simConfigs),
                    timestamp = now
                )
            )
            val body = response.body()
            if (response.isSuccessful && body != null && body.ok) {
                prefsStore.recordHeartbeatResult(true, null)
                logAudit(
                    "HEARTBEAT",
                    AuditSeverity.INFO,
                    "Heartbeat acknowledged",
                    "Battery ${snapshot.batteryPercent}% • Net ${snapshot.networkType} • Queue $queueDepth • SIMs ${simConfigs.count { it.isEnabled }}"
                )
                pushWatchdogAndTelemetrySilently(config, snapshot, queueDepth, includeTelemetry = config.mqttPublishSimTelemetry)
                when (body.status?.uppercase()) {
                    "SUSPENDED" -> {
                        prefsStore.updateEnrollmentStatus(EnrollmentStatus.SUSPENDED)
                        prefsStore.updateGatewayRunning(false)
                        logAudit("SECURITY", AuditSeverity.WARN, "Device suspended by Super Admin", body.message ?: "Remote suspension")
                    }
                    "REVOKED" -> {
                        prefsStore.clearEnrollmentCredentials(EnrollmentStatus.REVOKED)
                        logAudit("SECURITY", AuditSeverity.ERROR, "Device revoked by Super Admin", body.message ?: "Remote revocation")
                    }
                    "ACTIVE" -> {
                        if (config.enrollmentStatus == EnrollmentStatus.SUSPENDED) {
                            prefsStore.updateEnrollmentStatus(EnrollmentStatus.ACTIVE)
                        }
                    }
                }
                OperationOutcome.Success(body.pendingJobsCount ?: 0, "Heartbeat acknowledged.")
            } else {
                val err = body?.message ?: "HTTP ${response.code()}"
                prefsStore.recordHeartbeatResult(false, err)
                logAudit("HEARTBEAT", AuditSeverity.WARN, "Heartbeat rejected", err)
                OperationOutcome.Failure("Heartbeat rejected: $err", response.code())
            }
        }.getOrElse { ex ->
            val err = ex.message ?: "Connection failed"
            prefsStore.recordHeartbeatResult(false, err)
            logAudit("HEARTBEAT", AuditSeverity.ERROR, "Heartbeat failed", err)
            OperationOutcome.Failure("Heartbeat failed: $err")
        }
    }

    suspend fun pollAndProcessJobs(): OperationOutcome<Int> {
        val config = prefsStore.configFlow.first()
        val token = prefsStore.getDecryptedDeviceToken()
        var fetchedCount = 0

        if (token.isNotBlank() && config.enrollmentStatus == EnrollmentStatus.ACTIVE) {
            runCatching {
                val pollRes = networkClient.apiFor(config.serverBaseUrl).pollJobs(
                    bearerToken = "Bearer $token",
                    deviceId = config.deviceId,
                    requestId = UUID.randomUUID().toString(),
                    deviceIdQuery = config.deviceId,
                    limit = 10
                )
                val pollBody = pollRes.body()
                if (pollRes.isSuccessful && pollBody != null && pollBody.ok) {
                    fetchedCount = pollBody.jobs.size
                    for (remote in pollBody.jobs) {
                        val segmentInfo = SmsSegmentCalculator.analyze(remote.message)
                        val idempotency = remote.idempotencyKey?.takeIf { it.isNotBlank() } ?: "remote:${remote.jobId}"
                        val job = SmsJobEntity(
                            id = remote.jobId,
                            remoteJobId = remote.jobId,
                            idempotencyKey = idempotency,
                            recipient = remote.to,
                            body = remote.message,
                            simSubscriptionId = remote.subscriptionId,
                            simSlotIndex = remote.simSlot,
                            segmentCount = segmentInfo.segmentCount.coerceAtLeast(1),
                            isUnicode = segmentInfo.isUnicode,
                            priority = remote.priority ?: 5,
                            status = SmsJobStatus.ACCEPTED.name,
                            maxRetries = remote.maxRetries ?: 3,
                            scheduledAt = remote.scheduledAt,
                            campaignId = remote.campaignId
                        )
                        val inserted = database.smsJobDao().insertIfAbsent(job)
                        if (inserted != -1L) {
                            syncJobStatusIfRemote(job.id)
                        }
                    }
                    if (fetchedCount > 0) {
                        logAudit("DISPATCH", AuditSeverity.INFO, "Polled $fetchedCount SMS job(s)", "Inserted into local persistent queue.")
                    }
                }
            }.onFailure { ex ->
                logAudit("DISPATCH", AuditSeverity.WARN, "Job poll error", ex.message ?: "Network unavailable")
            }
        }

        // Dispatch pending local & retryable jobs under mutex
        val dispatched = dispatchPendingFromDatabaseLocked()

        // Retry any unsynced remote status reports & inbound SMS
        syncAllPendingRemoteReports()
        forwardPendingInboundSms()

        return OperationOutcome.Success(fetchedCount + dispatched, "Processed $fetchedCount polled / $dispatched dispatched.")
    }

    /**
     * Called reactively by SmsGatewayService whenever the local `sms_jobs` table changes,
     * dispatching due QUEUED/ACCEPTED tasks via SmsManager and reporting status back to ALO CRM.
     */
    suspend fun dispatchPendingFromDatabaseLocked(): Int {
        // See SmsDispatcher.dispatchJob: startup recovery precedes first dispatch.
        startupRecoveryGate?.await()
        return dispatchMutex.withLock {
        val now = System.currentTimeMillis()
        val pending = database.smsJobDao().getPendingDispatchJobs(now)
            .filter { it.scheduledAt == null || it.scheduledAt <= now }
        val retries = database.smsJobDao().getRetryableFailedJobs(now)

        var dispatched = 0
        for (job in (pending + retries).distinctBy { it.id }) {
            val status = smsDispatcher.dispatchJob(job)
            if (status == SmsJobStatus.SUBMITTED) {
                dispatched++
            }
            syncJobStatusIfRemote(job.id)
        }
        dispatched
        }
    }

    suspend fun enqueuePendingSmsTask(
        recipient: String,
        body: String,
        simSubscriptionId: Int?
    ): OperationOutcome<SmsJobEntity> {
        if (!SmsSegmentCalculator.isValidPhoneNumber(recipient)) {
            return OperationOutcome.Failure("Enter a valid phone number in international format (e.g. +8801711000000).")
        }
        if (body.isBlank()) {
            return OperationOutcome.Failure("Message body cannot be empty.")
        }
        val segmentInfo = SmsSegmentCalculator.analyze(body)
        val jobId = "task-${UUID.randomUUID().toString().take(12)}"
        val job = SmsJobEntity(
            id = jobId,
            remoteJobId = jobId,
            idempotencyKey = "db:$jobId",
            recipient = SmsSegmentCalculator.normalizePhoneNumber(recipient),
            body = body,
            simSubscriptionId = simSubscriptionId,
            simSlotIndex = null,
            segmentCount = segmentInfo.segmentCount.coerceAtLeast(1),
            isUnicode = segmentInfo.isUnicode,
            priority = 1,
            status = SmsJobStatus.QUEUED.name,
            direction = "DB_WATCHER"
        )
        database.smsJobDao().upsert(job)
        database.smsLogDao().insertLog(
            SmsLogEntity(
                id = job.id,
                messageBody = job.body,
                timestamp = job.acceptedAt,
                recipient = job.recipient,
                deliveryStatus = "PENDING",
                direction = "OUTBOUND",
                simSubscriptionId = job.simSubscriptionId
            )
        )
        logAudit(
            category = "QUEUE",
            severity = AuditSeverity.INFO,
            title = "Pending SMS task inserted",
            detail = "Queued $jobId for background DB watcher -> SmsManager (${job.recipient})."
        )
        val isRunning = prefsStore.configFlow.first().isGatewayRunning
        val msg = if (isRunning) {
            "Task saved in local DB; background service is dispatching it now."
        } else {
            "Task saved as QUEUED in local DB. Start Gateway Service to watch and dispatch automatically."
        }
        return OperationOutcome.Success(job, msg)
    }

    suspend fun enqueueBatchSmsTasks(
        recipientsRaw: String,
        body: String,
        simSubscriptionId: Int?,
        priority: Int = 5,
        dispatchImmediately: Boolean = true
    ): OperationOutcome<List<SmsJobEntity>> {
        val parsed = SmsSegmentCalculator.parseRecipientBatch(recipientsRaw)
        if (parsed.validRecipients.isEmpty()) {
            val detail = if (parsed.invalidTokens.isNotEmpty()) {
                "No valid E.164 numbers found (${parsed.invalidTokens.size} invalid)."
            } else {
                "Enter at least one valid phone number (e.g., +8801711000000)."
            }
            return OperationOutcome.Failure(detail)
        }
        if (body.isBlank()) {
            return OperationOutcome.Failure("Message body cannot be empty.")
        }
        val segmentInfo = SmsSegmentCalculator.analyze(body)
        val batchId = "batch-${UUID.randomUUID().toString().take(8)}"
        val now = System.currentTimeMillis()
        val created = parsed.validRecipients.mapIndexed { idx, recipient ->
            val jobId = "con-${UUID.randomUUID().toString().take(12)}"
            SmsJobEntity(
                id = jobId,
                remoteJobId = null,
                idempotencyKey = "console:$batchId:$idx:$jobId",
                recipient = recipient,
                body = body,
                simSubscriptionId = simSubscriptionId,
                simSlotIndex = null,
                segmentCount = segmentInfo.segmentCount.coerceAtLeast(1),
                isUnicode = segmentInfo.isUnicode,
                priority = priority.coerceIn(1, 10),
                status = SmsJobStatus.QUEUED.name,
                acceptedAt = now + idx,
                direction = "CONSOLE_BATCH",
                campaignId = batchId
            )
        }
        for (job in created) {
            database.smsJobDao().upsert(job)
            database.smsLogDao().insertLog(
                SmsLogEntity(
                    id = job.id,
                    messageBody = job.body,
                    timestamp = job.acceptedAt,
                    recipient = job.recipient,
                    deliveryStatus = "PENDING",
                    direction = "OUTBOUND",
                    simSubscriptionId = job.simSubscriptionId,
                    updatedAt = now
                )
            )
        }
        logAudit(
            category = "DISPATCH",
            severity = AuditSeverity.INFO,
            title = "Batch queued (${created.size} recipient(s))",
            detail = "Campaign $batchId • priority=$priority • SIM=${simSubscriptionId ?: "AUTO"}" +
                if (parsed.invalidTokens.isNotEmpty()) " • ${parsed.invalidTokens.size} invalid skipped" else ""
        )

        var dispatchedCount = 0
        if (dispatchImmediately) {
            dispatchedCount = dispatchPendingFromDatabaseLocked()
        }
        val skippedNote = if (parsed.invalidTokens.isNotEmpty()) {
            " (${parsed.invalidTokens.size} invalid skipped)"
        } else {
            ""
        }
        val summary = if (dispatchImmediately) {
            "Submitted $dispatchedCount / ${created.size} message(s) to SIM modem$skippedNote."
        } else {
            "Queued ${created.size} message(s) in batch queue$skippedNote."
        }
        return OperationOutcome.Success(created, summary)
    }

    suspend fun retrySmsJob(jobOrLogId: String): OperationOutcome<SmsJobEntity> {
        val now = System.currentTimeMillis()
        val existingJob = database.smsJobDao().getById(jobOrLogId)
        val targetJob = if (existingJob != null) {
            if (existingJob.status != SmsJobStatus.FAILED.name || existingJob.submittedAt != null) {
                return OperationOutcome.Failure("Cannot retry an ambiguous or partly submitted message in place; review carrier outcome before creating a new send.")
            }
            val newMax = maxOf(existingJob.maxRetries, existingJob.retryCount + 1)
            if (database.smsJobDao().requeueJobForManualRetry(existingJob.id, newMax) != 1) {
                return OperationOutcome.Failure("Job state changed before it could be re-queued.")
            }
            database.smsLogDao().updateDeliveryStatus(
                id = existingJob.id,
                deliveryStatus = "PENDING",
                errorReason = null,
                updatedAt = now
            )
            database.smsJobDao().getById(existingJob.id) ?: existingJob.copy(
                status = SmsJobStatus.QUEUED.name,
                errorCode = null,
                errorMessage = null,
                nextRetryAt = null,
                maxRetries = newMax
            )
        } else {
            return OperationOutcome.Failure("No claimable job exists for this log; inspect carrier state and create a new send explicitly.")
        }

        logAudit(
            category = "RETRY",
            severity = AuditSeverity.INFO,
            title = "Manual retry triggered",
            detail = "Re-queued ${targetJob.id.take(10)} for ${targetJob.recipient}."
        )
        val resultStatus = dispatchMutex.withLock { smsDispatcher.dispatchJob(targetJob) }
        val updated = database.smsJobDao().getById(targetJob.id) ?: targetJob
        syncJobStatusIfRemote(updated.id)
        return if (resultStatus == SmsJobStatus.SUBMITTED) {
            OperationOutcome.Success(updated, "Retry submitted to carrier modem for ${updated.recipient}.")
        } else {
            OperationOutcome.Failure(updated.errorMessage ?: "Retry queued/status: ${resultStatus.displayLabel}")
        }
    }

    suspend fun retryAllFailedJobs(): OperationOutcome<Int> {
        val failed = database.smsJobDao().getManualRetryablePreSubmissionFailures()
        if (failed.isEmpty()) {
            return OperationOutcome.Failure("No safe pre-submission failures to retry; unconfirmed carrier outcomes require manual review.")
        }
        val now = System.currentTimeMillis()
        var requeued = 0
        for (job in failed) {
            val newMax = maxOf(job.maxRetries, job.retryCount + 1)
            if (database.smsJobDao().requeueJobForManualRetry(job.id, newMax) != 1) continue
            requeued++
            database.smsLogDao().updateDeliveryStatus(
                id = job.id,
                deliveryStatus = "PENDING",
                errorReason = null,
                updatedAt = now
            )
        }
        val dispatched = dispatchPendingFromDatabaseLocked()
        logAudit(
            category = "RETRY",
            severity = AuditSeverity.INFO,
            title = "Batch retry triggered",
            detail = "Re-queued $requeued safe pre-submission failure(s); submitted $dispatched to SIM."
        )
        return OperationOutcome.Success(dispatched, "Retried $requeued safe pre-submission failure(s); submitted $dispatched.")
    }

    suspend fun dispatchQueuedJobNow(jobId: String): OperationOutcome<SmsJobEntity> {
        val job = database.smsJobDao().getById(jobId)
            ?: return OperationOutcome.Failure("Queued job not found.")
        val status = dispatchMutex.withLock { smsDispatcher.dispatchJob(job) }
        val updated = database.smsJobDao().getById(jobId) ?: job
        syncJobStatusIfRemote(jobId)
        return if (status == SmsJobStatus.SUBMITTED) {
            OperationOutcome.Success(updated, "Dispatched ${updated.recipient} to SIM modem.")
        } else {
            OperationOutcome.Failure(updated.errorMessage ?: "Job status: ${status.displayLabel}")
        }
    }

    suspend fun prioritizeQueuedJob(jobId: String): OperationOutcome<Unit> {
        if (database.smsJobDao().updatePriority(jobId, 1) != 1) {
            return OperationOutcome.Failure("Only pending jobs can be prioritized.")
        }
        return OperationOutcome.Success(Unit, "Job moved to High Priority.")
    }

    suspend fun cancelQueuedJob(jobId: String): OperationOutcome<Unit> {
        if (database.smsJobDao().deleteById(jobId) != 1) {
            return OperationOutcome.Failure("Only queued, unclaimed jobs can be cancelled.")
        }
        database.smsLogDao().updateDeliveryStatus(
            id = jobId,
            deliveryStatus = "CANCELLED",
            errorReason = "Cancelled by operator before dispatch"
        )
        logAudit("QUEUE", AuditSeverity.INFO, "Queued SMS cancelled", "Removed job ${jobId.take(10)} from queue.")
        return OperationOutcome.Success(Unit, "Removed job from pending queue.")
    }

    suspend fun clearPendingBatchQueue(): OperationOutcome<Int> {
        val removed = database.smsJobDao().clearPendingQueuedJobs()
        logAudit("QUEUE", AuditSeverity.WARN, "Pending queue cleared", "Removed $removed pending SMS job(s).")
        return OperationOutcome.Success(removed, "Cleared $removed pending queued item(s).")
    }

    suspend fun enqueueLocalTestSms(
        recipient: String,
        body: String,
        simSubscriptionId: Int?
    ): OperationOutcome<SmsJobEntity> {
        if (!SmsSegmentCalculator.isValidPhoneNumber(recipient)) {
            return OperationOutcome.Failure("Enter a valid phone number in international format (e.g. +15551234567).")
        }
        if (body.isBlank()) {
            return OperationOutcome.Failure("Message body cannot be empty.")
        }
        val segmentInfo = SmsSegmentCalculator.analyze(body)
        val jobId = "local-${UUID.randomUUID().toString().take(12)}"
        val job = SmsJobEntity(
            id = jobId,
            remoteJobId = null,
            idempotencyKey = "local:$jobId",
            recipient = SmsSegmentCalculator.normalizePhoneNumber(recipient),
            body = body,
            simSubscriptionId = simSubscriptionId,
            simSlotIndex = null,
            segmentCount = segmentInfo.segmentCount.coerceAtLeast(1),
            isUnicode = segmentInfo.isUnicode,
            priority = 1,
            status = SmsJobStatus.ACCEPTED.name,
            direction = "TEST"
        )
        database.smsJobDao().upsert(job)
        val resultStatus = dispatchMutex.withLock { smsDispatcher.dispatchJob(job) }
        val updated = database.smsJobDao().getById(jobId) ?: job
        return if (resultStatus == SmsJobStatus.SUBMITTED) {
            OperationOutcome.Success(updated, "Submitted to SIM modem; awaiting SENT and DELIVERED carrier callbacks.")
        } else {
            OperationOutcome.Failure(updated.errorMessage ?: "Dispatch status: ${resultStatus.displayLabel}")
        }
    }

    suspend fun syncJobStatusIfRemote(jobId: String) {
        val job = database.smsJobDao().getById(jobId) ?: return
        val remoteId = job.remoteJobId
            ?: if (job.direction == "DB_WATCHER") job.id else return
        val config = prefsStore.configFlow.first()
        val token = prefsStore.getDecryptedDeviceToken()
        if (token.isBlank()) return

        val now = System.currentTimeMillis()
        val secret = prefsStore.getDecryptedDeviceSecret()
        val statusEnum = SmsJobStatus.fromString(job.status)
        val signature = crypto.computeHmacSha256(secret, "${config.deviceId}:$remoteId:${statusEnum.apiValue}:$now")

        runCatching {
            val res = networkClient.apiFor(config.serverBaseUrl).reportJobStatus(
                jobId = remoteId,
                bearerToken = "Bearer $token",
                deviceId = config.deviceId,
                timestamp = now.toString(),
                signature = signature,
                requestId = UUID.randomUUID().toString(),
                body = ReportJobStatusRequest(
                    deviceId = config.deviceId,
                    jobId = remoteId,
                    status = statusEnum.apiValue,
                    segmentCount = job.segmentCount,
                    simSubscriptionId = job.simSubscriptionId,
                    errorCode = job.errorCode,
                    errorMessage = job.errorMessage,
                    timestamp = now,
                    requestId = UUID.randomUUID().toString()
                )
            )
            if (res.isSuccessful) {
                database.smsJobDao().markSynced(jobId, true)
            }
        }
    }

    private suspend fun syncAllPendingRemoteReports() {
        val unsynced = database.smsJobDao().getUnsyncedRemoteJobs()
        for (job in unsynced) {
            syncJobStatusIfRemote(job.id)
        }
    }

    suspend fun processIncomingSms(prepared: com.example.gateway.sms.PreparedIncomingSms) {
        val inbound = InboundSmsEntity(
            id = prepared.messageId,
            sender = prepared.normalizedSender,
            body = prepared.body,
            simSubscriptionId = prepared.simSubscriptionId,
            simSlotIndex = prepared.simSlotIndex,
            receivedAt = prepared.receivedAt,
            syncedToServer = false
        )
        val insertedRow = database.inboundSmsDao().insert(inbound)
        if (insertedRow == -1L) {
            return
        }
        database.smsLogDao().insertLog(
            SmsLogEntity(
                id = prepared.messageId,
                messageBody = prepared.body,
                timestamp = prepared.receivedAt,
                recipient = prepared.normalizedSender,
                deliveryStatus = "RECEIVED",
                direction = "INBOUND",
                simSubscriptionId = prepared.simSubscriptionId,
                updatedAt = prepared.receivedAt
            )
        )
        val severity = if (prepared.classification == com.example.gateway.sms.InboundSmsClassification.OPT_OUT) {
            AuditSeverity.WARN
        } else {
            AuditSeverity.INFO
        }
        logAudit(
            category = "INBOUND",
            severity = severity,
            title = "Inbound SMS (${prepared.classification.name})",
            detail = "From ${prepared.normalizedSender} (${prepared.segmentCount} seg, subId=${prepared.simSubscriptionId ?: "default"})"
        )
        emitInboundWebhookEvent(prepared)
        forwardPendingInboundSms()
    }

    suspend fun emitInboundWebhookEvent(prepared: com.example.gateway.sms.PreparedIncomingSms) {
        val config = prefsStore.configFlow.first()
        val deviceId = prefsStore.ensureDeviceId()
        val contentToSend = if (config.e2eeEnabled) {
            val passphrase = prefsStore.getDecryptedE2eePassphrase()
            if (passphrase.isNotBlank()) E2eeCipher.encrypt(prepared.body, passphrase) else prepared.body
        } else {
            prepared.body
        }
        webhookDispatcher.dispatchEvent(
            eventType = WebhookEventTypes.MESSAGE_RECEIVED,
            deviceId = deviceId,
            data = mapOf(
                "message_id" to prepared.messageId,
                "from" to prepared.normalizedSender,
                "content" to contentToSend,
                "encrypted" to (config.e2eeEnabled && E2eeCipher.isEncryptedPayload(contentToSend)),
                "classification" to prepared.classification.name.lowercase(),
                "sim_subscription_id" to prepared.simSubscriptionId,
                "sim_slot_index" to prepared.simSlotIndex,
                "segment_count" to prepared.segmentCount,
                "received_at" to prepared.receivedAt
            )
        )
    }

    suspend fun emitJobWebhookEvent(jobId: String) {
        val job = database.smsJobDao().getById(jobId) ?: return
        val status = SmsJobStatus.fromString(job.status)
        val eventType = when (status) {
            SmsJobStatus.SENT -> WebhookEventTypes.MESSAGE_SENT
            SmsJobStatus.DELIVERED -> WebhookEventTypes.MESSAGE_DELIVERED
            SmsJobStatus.FAILED -> WebhookEventTypes.MESSAGE_FAILED
            else -> return
        }
        val deviceId = prefsStore.ensureDeviceId()
        val data = mapOf(
            "message_id" to job.id,
            "remote_job_id" to job.remoteJobId,
            "to" to job.recipient,
            "status" to status.apiValue,
            "segment_count" to job.segmentCount,
            "sim_subscription_id" to job.simSubscriptionId,
            "error_code" to job.errorCode,
            "error_message" to job.errorMessage,
            "timestamp" to (job.deliveredAt ?: job.sentAt ?: System.currentTimeMillis())
        )
        webhookDispatcher.dispatchEvent(
            eventType = eventType,
            deviceId = deviceId,
            data = data
        )

        val config = prefsStore.configFlow.first()
        if (config.mqttEnabled && config.mqttPublishDeliveryReports && config.mqttHost.isNotBlank()) {
            val topic = MqttTopicBuilder.deliveryReportTopic(config.mqttTopicPrefix, deviceId)
            val payload = webhookDispatcher.buildCloudEventJson(eventType, deviceId, data)
            publishToMqtt(config, deviceId, topic, eventType, payload)
        }
    }

    suspend fun forwardPendingInboundSms() {
        val config = prefsStore.configFlow.first()
        if (!config.forwardInboundSms) return
        val token = prefsStore.getDecryptedDeviceToken()
        if (token.isBlank()) return

        val pending = database.inboundSmsDao().getUnsyncedInbound()
        for (sms in pending) {
            runCatching {
                val res = networkClient.apiFor(config.serverBaseUrl).forwardInboundSms(
                    bearerToken = "Bearer $token",
                    deviceId = config.deviceId,
                    requestId = UUID.randomUUID().toString(),
                    body = InboundSmsPayload(
                        deviceId = config.deviceId,
                        messageId = sms.id,
                        from = sms.sender,
                        body = sms.body,
                        subscriptionId = sms.simSubscriptionId,
                        slotIndex = sms.simSlotIndex,
                        receivedAt = sms.receivedAt
                    )
                )
                if (res.isSuccessful) {
                    database.inboundSmsDao().updateSyncState(sms.id, true, null)
                } else {
                    database.inboundSmsDao().updateSyncState(sms.id, false, "HTTP ${res.code()}")
                }
            }.onFailure { ex ->
                database.inboundSmsDao().updateSyncState(sms.id, false, ex.message)
            }
        }
    }

    // --- Public ALO Labs Communication API v1 Console Calls ---

    suspend fun checkPublicHubHealth(): OperationOutcome<PublicHealthResponse> {
        val config = prefsStore.configFlow.first()
        val apiKey = prefsStore.getDecryptedPublicApiKey()
        val auth = apiKey.takeIf { it.isNotBlank() }?.let { "Bearer $it" }
        return runCatching {
            val res = networkClient.apiFor(config.serverBaseUrl).checkPublicHealth(auth, UUID.randomUUID().toString())
            val body = res.body()
            if (res.isSuccessful && body != null) {
                OperationOutcome.Success(body, "Connected to ${config.serverBaseUrl}")
            } else {
                OperationOutcome.Failure("HTTP ${res.code()} ${res.message()}", res.code())
            }
        }.getOrElse { ex ->
            OperationOutcome.Failure(ex.message ?: "Unable to reach ${config.serverBaseUrl}")
        }
    }

    suspend fun saveBackendAuthConfig(
        serverBaseUrl: String,
        authHeaderScheme: AuthHeaderScheme,
        authEndpointPath: String,
        primaryApiKey: String?,
        secondaryApiKey: String?
    ): OperationOutcome<Unit> {
        val cleanUrl = serverBaseUrl.trim().trimEnd('/')
        if (!cleanUrl.startsWith("https://")) {
            return OperationOutcome.Failure("Backend URL must start with https:// for encrypted token transport.")
        }
        if (primaryApiKey != null && primaryApiKey.isNotBlank() && primaryApiKey.trim().length < 8) {
            return OperationOutcome.Failure("API token must be at least 8 characters long.")
        }
        prefsStore.saveBackendAuthConfig(
            serverBaseUrl = cleanUrl,
            authHeaderScheme = authHeaderScheme,
            authEndpointPath = authEndpointPath,
            primaryApiKey = primaryApiKey,
            secondaryApiKey = secondaryApiKey
        )
        logAudit(
            "SECURITY",
            AuditSeverity.INFO,
            "Backend API auth config updated",
            "URL=$cleanUrl • Scheme=${authHeaderScheme.headerName} • Primary=${if (primaryApiKey != null) "updated" else "kept"} • Secondary=${if (secondaryApiKey != null) "updated" else "kept"}"
        )
        return OperationOutcome.Success(Unit, "API authentication settings encrypted and saved.")
    }

    fun validateHttpsBackendUrl(rawUrl: String): OperationOutcome<String> {
        val cleanUrl = rawUrl.trim().trimEnd('/')
        if (cleanUrl.isBlank()) {
            return OperationOutcome.Failure("Backend API URL cannot be empty.")
        }
        if (!cleanUrl.startsWith("https://")) {
            return OperationOutcome.Failure("Backend API URL must start with https:// (TLS required).")
        }
        val uri = runCatching { URI(cleanUrl) }.getOrNull()
            ?: return OperationOutcome.Failure("Backend API URL is malformed.")
        if (uri.host.isNullOrBlank()) {
            return OperationOutcome.Failure("Backend API URL must include a valid hostname.")
        }
        if (!uri.userInfo.isNullOrBlank() || !uri.rawQuery.isNullOrBlank() || !uri.rawFragment.isNullOrBlank()) {
            return OperationOutcome.Failure("Backend API URL must not include embedded credentials, query parameters, or fragments.")
        }
        return OperationOutcome.Success(cleanUrl, "Valid HTTPS endpoint.")
    }

    suspend fun saveBackendEndpointConfig(
        serverBaseUrl: String,
        platformMode: BackendPlatformMode,
        healthEndpointPath: String,
        pairingClaimPath: String,
        enrollmentPath: String,
        clearCredentialsOnOriginChange: Boolean
    ): OperationOutcome<String> {
        val validated = validateHttpsBackendUrl(serverBaseUrl)
        val cleanUrl = when (validated) {
            is OperationOutcome.Success -> validated.data
            is OperationOutcome.Failure -> return validated
        }
        val previousUrl = prefsStore.configFlow.first().serverBaseUrl.trim().trimEnd('/')
        val originChanged = !previousUrl.equals(cleanUrl, ignoreCase = true)

        prefsStore.saveBackendEndpointConfig(
            serverBaseUrl = cleanUrl,
            platformMode = platformMode,
            healthEndpointPath = healthEndpointPath,
            pairingClaimPath = pairingClaimPath,
            enrollmentPath = enrollmentPath,
            clearCredentialsOnOriginChange = clearCredentialsOnOriginChange
        )
        logAudit(
            "CONFIG",
            if (originChanged && clearCredentialsOnOriginChange) AuditSeverity.WARN else AuditSeverity.INFO,
            "Backend API endpoint updated",
            "host=$cleanUrl • mode=${platformMode.name} • credentialsCleared=${originChanged && clearCredentialsOnOriginChange}"
        )
        val note = if (originChanged && clearCredentialsOnOriginChange) {
            "Backend updated to $cleanUrl. Prior host credentials cleared for security — pair or enter new tokens."
        } else {
            "Backend endpoint saved: $cleanUrl"
        }
        return OperationOutcome.Success(cleanUrl, note)
    }

    suspend fun probeBackendEndpoint(
        serverBaseUrl: String,
        healthPath: String
    ): OperationOutcome<BackendHealthProbeResult> = withContext(Dispatchers.IO) {
        val cleanUrl = when (val v = validateHttpsBackendUrl(serverBaseUrl)) {
            is OperationOutcome.Success -> v.data
            is OperationOutcome.Failure -> {
                prefsStore.recordEndpointCheckResult(false, 0L, v.message)
                return@withContext v
            }
        }
        val normalizedPath = healthPath.trim().let {
            if (it.isBlank()) "/api/v1/health" else if (it.startsWith("/")) it else "/$it"
        }
        val targetUrl = "$cleanUrl$normalizedPath"
        val startNs = System.nanoTime()
        val request = Request.Builder()
            .url(targetUrl)
            .get()
            .header("Accept", "application/json")
            .header("X-Request-Id", UUID.randomUUID().toString())
            .build()

        runCatching {
            networkClient.newCall(request).execute().use { res ->
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                val rawBody = res.body?.string().orEmpty()
                val json = runCatching { JSONObject(rawBody) }.getOrNull()
                val serverStatus = json?.optString("status").orEmpty()
                    .ifBlank { if (res.isSuccessful) "ok" else "error" }
                val serviceName = json?.optString("service").orEmpty()
                val releaseGate = json?.optString("releaseGate").orEmpty()
                val details = buildList {
                    add("HTTP ${res.code}")
                    add("${latencyMs}ms")
                    add("status=$serverStatus")
                    if (serviceName.isNotBlank()) add(serviceName)
                    if (releaseGate.isNotBlank()) add("gate=$releaseGate")
                }.joinToString(" • ")

                prefsStore.recordEndpointCheckResult(res.isSuccessful, latencyMs, details)
                logAudit(
                    "CONFIG",
                    if (res.isSuccessful) AuditSeverity.INFO else AuditSeverity.WARN,
                    "Backend health probe",
                    "$targetUrl -> $details"
                )
                val result = BackendHealthProbeResult(
                    targetUrl = targetUrl,
                    httpCode = res.code,
                    latencyMs = latencyMs,
                    serverStatus = serverStatus,
                    summary = details
                )
                if (res.isSuccessful) {
                    OperationOutcome.Success(result, "Connected: $details")
                } else {
                    OperationOutcome.Failure("Backend responded with $details", res.code)
                }
            }
        }.getOrElse { ex ->
            val err = ex.message ?: "Unable to reach $targetUrl"
            prefsStore.recordEndpointCheckResult(false, 0L, err)
            logAudit("CONFIG", AuditSeverity.ERROR, "Backend health probe failed", "$targetUrl -> $err")
            OperationOutcome.Failure("Connection failed: $err")
        }
    }

    /**
     * Claims a short-lived, single-use QR pairing token via the legacy
     * `/api/v1/pairing-sessions/claim` endpoint (archived `alo-gateway-platform`).
     * The canonical `platform/` backend uses [enrollDevice] (`/api/internal/communication/devices/enroll`).
     * Never logs raw pairing tokens or issued device tokens.
     */
    suspend fun claimPlatformPairingSession(
        pairingToken: String,
        serverBaseUrl: String,
        deviceName: String
    ): OperationOutcome<String> = withContext(Dispatchers.IO) {
        val cleanUrl = when (val v = validateHttpsBackendUrl(serverBaseUrl)) {
            is OperationOutcome.Success -> v.data
            is OperationOutcome.Failure -> return@withContext v
        }
        val cleanToken = pairingToken.trim()
        if (cleanToken.length < 8) {
            return@withContext OperationOutcome.Failure("Pairing token is missing or too short.")
        }
        val config = prefsStore.configFlow.first()
        val claimPath = config.pairingClaimPath.let {
            if (it.isBlank()) "/api/v1/pairing-sessions/claim" else if (it.startsWith("/")) it else "/$it"
        }
        val targetUrl = "$cleanUrl$claimPath"
        val resolvedName = deviceName.trim().ifBlank { "${Build.MANUFACTURER} ${Build.MODEL}" }

        val payload = JSONObject()
            .put("pairingToken", cleanToken)
            .put("deviceName", resolvedName)
            .put("appVersion", BuildConfig.VERSION_NAME)
            .toString()

        val request = Request.Builder()
            .url(targetUrl)
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Accept", "application/json")
            .header("X-Request-Id", UUID.randomUUID().toString())
            .build()

        runCatching {
            networkClient.newCall(request).execute().use { res ->
                val rawBody = res.body?.string().orEmpty()
                val json = runCatching { JSONObject(rawBody) }.getOrNull()
                val issuedToken = json?.optString("deviceToken").orEmpty()
                val issuedSecret = json?.optString("deviceSecret").orEmpty()
                val deviceObj = json?.optJSONObject("device")
                val deviceId = deviceObj?.optString("id").orEmpty().ifBlank { prefsStore.ensureDeviceId() }
                val orgId = deviceObj?.optString("organizationId").orEmpty()

                if (res.isSuccessful && json?.optBoolean("ok") == true && issuedToken.isNotBlank()) {
                    prefsStore.saveBackendEndpointConfig(
                        serverBaseUrl = cleanUrl,
                        platformMode = BackendPlatformMode.INDEPENDENT_PLATFORM,
                        healthEndpointPath = config.healthEndpointPath,
                        pairingClaimPath = claimPath,
                        enrollmentPath = config.enrollmentPath,
                        clearCredentialsOnOriginChange = false
                    )
                    prefsStore.saveEnrollmentCredentials(
                        deviceId = deviceId,
                        organizationId = orgId,
                        deviceToken = issuedToken,
                        deviceSecret = issuedSecret,
                        expiresAt = 0L,
                        status = EnrollmentStatus.ACTIVE
                    )
                    logAudit(
                        category = "ENROLLMENT",
                        severity = AuditSeverity.INFO,
                        title = "Device paired via QR session",
                        detail = "deviceId=$deviceId • host=$cleanUrl • org=${orgId.ifBlank { "default" }} • tokenFp=${crypto.sha256Prefix(issuedToken)}"
                    )
                    OperationOutcome.Success(deviceId, "Device securely paired with $cleanUrl.")
                } else {
                    val err = json?.optString("error").orEmpty()
                        .ifBlank { json?.optString("message").orEmpty() }
                        .ifBlank { "HTTP ${res.code} ${res.message}" }
                    logAudit(
                        category = "ENROLLMENT",
                        severity = AuditSeverity.ERROR,
                        title = "QR pairing session rejected",
                        detail = "host=$cleanUrl • http=${res.code} • reason=$err"
                    )
                    OperationOutcome.Failure("Pairing failed: $err", res.code)
                }
            }
        }.getOrElse { ex ->
            val err = ex.message ?: "Network error"
            logAudit("ENROLLMENT", AuditSeverity.ERROR, "QR pairing request error", "host=$cleanUrl • $err")
            OperationOutcome.Failure("Pairing request failed: $err")
        }
    }

    suspend fun generateAndSaveBackendApiToken(): OperationOutcome<String> {
        val token = prefsStore.generateSecureToken("alo_tok")
        prefsStore.savePublicApiKey(token)
        logAudit(
            "SECURITY",
            AuditSeverity.INFO,
            "Generated new backend API token",
            "SHA-256 prefix=${crypto.sha256Prefix(token)} (stored in Android Keystore)"
        )
        return OperationOutcome.Success(token, "New secure API token generated and encrypted.")
    }

    suspend fun getDecryptedApiAuthTokens(): Pair<String, String> {
        val primary = prefsStore.getDecryptedPublicApiKey()
        val secondary = prefsStore.getDecryptedSecondaryApiKey()
        return primary to secondary
    }

    suspend fun clearAllApiAuthTokens(): OperationOutcome<Unit> {
        prefsStore.clearAllApiAuthTokens()
        logAudit("SECURITY", AuditSeverity.WARN, "Backend API tokens wiped", "Primary and secondary auth tokens removed from Keystore.")
        return OperationOutcome.Success(Unit, "Stored API tokens cleared.")
    }

    suspend fun verifyBackendApiAuth(): OperationOutcome<Int> = withContext(Dispatchers.IO) {
        val config = prefsStore.configFlow.first()
        val cleanBase = config.serverBaseUrl.trim().trimEnd('/')
        if (!cleanBase.startsWith("https://")) {
            val msg = "Backend URL must use HTTPS."
            prefsStore.recordAuthCheckResult(false, msg)
            return@withContext OperationOutcome.Failure(msg)
        }
        val token = prefsStore.getDecryptedPublicApiKey()
        if (token.isBlank()) {
            val msg = "Save a primary API key or token before testing authentication."
            prefsStore.recordAuthCheckResult(false, msg)
            return@withContext OperationOutcome.Failure(msg)
        }
        val path = config.authEndpointPath.let { if (it.startsWith("/")) it else "/$it" }
        val targetUrl = "$cleanBase$path"
        val startNs = System.nanoTime()

        val request = Request.Builder()
            .url(targetUrl)
            .get()
            .header(config.authHeaderScheme.headerName, config.authHeaderScheme.formatHeaderValue(token))
            .header("X-Request-Id", UUID.randomUUID().toString())
            .build()

        runCatching {
            networkClient.newCall(request).execute().use { res ->
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                val code = res.code
                val ok = res.isSuccessful
                val msg = if (ok) {
                    "Authenticated HTTP $code (${latencyMs}ms) via ${config.authHeaderScheme.headerName}"
                } else {
                    "Rejected HTTP $code ${res.message} (${latencyMs}ms)"
                }
                prefsStore.recordAuthCheckResult(ok, msg)
                logAudit(
                    "SECURITY",
                    if (ok) AuditSeverity.INFO else AuditSeverity.WARN,
                    "Backend API auth check",
                    "$targetUrl -> $msg"
                )
                if (ok) OperationOutcome.Success(code, msg) else OperationOutcome.Failure(msg, code)
            }
        }.getOrElse { ex ->
            val err = ex.message ?: "Connection failed"
            prefsStore.recordAuthCheckResult(false, err)
            logAudit("SECURITY", AuditSeverity.ERROR, "Backend API auth check failed", "$targetUrl -> $err")
            OperationOutcome.Failure("Auth check failed: $err")
        }
    }

    suspend fun fetchPublicUsage(): OperationOutcome<UsageSummaryResponse> {
        val config = prefsStore.configFlow.first()
        val apiKey = prefsStore.getDecryptedPublicApiKey()
        if (apiKey.isBlank()) return OperationOutcome.Failure("Configure an ALO Labs API Key first.")
        return runCatching {
            val res = networkClient.apiFor(config.serverBaseUrl).getPublicUsage("Bearer $apiKey", UUID.randomUUID().toString())
            val body = res.body()
            if (res.isSuccessful && body != null) {
                OperationOutcome.Success(body, "Usage fetched.")
            } else {
                OperationOutcome.Failure(body?.error ?: "HTTP ${res.code()}", res.code())
            }
        }.getOrElse { ex ->
            OperationOutcome.Failure(ex.message ?: "Request failed")
        }
    }

    suspend fun dispatchPublicApiSms(to: String, message: String): OperationOutcome<PublicApiResponse> {
        val config = prefsStore.configFlow.first()
        val apiKey = prefsStore.getDecryptedPublicApiKey()
        if (apiKey.isBlank()) return OperationOutcome.Failure("Configure an ALO Labs API Key first.")
        return runCatching {
            val res = networkClient.apiFor(config.serverBaseUrl).sendSmsViaPublicApi(
                bearerApiKey = "Bearer $apiKey",
                requestId = UUID.randomUUID().toString(),
                body = SendSmsApiRequest(
                    to = SmsSegmentCalculator.normalizePhoneNumber(to),
                    message = message,
                    idempotencyKey = UUID.randomUUID().toString(),
                    preferredDeviceId = config.deviceId.takeIf { it.isNotBlank() }
                )
            )
            val body = res.body()
            if (res.isSuccessful && body != null) {
                logAudit("API", AuditSeverity.INFO, "Public SMS API call", "messageId=${body.messageId}, status=${body.status}")
                OperationOutcome.Success(body, body.message ?: "SMS request accepted.")
            } else {
                OperationOutcome.Failure(body?.error ?: "HTTP ${res.code()}", res.code())
            }
        }.getOrElse { ex ->
            OperationOutcome.Failure(ex.message ?: "Request failed")
        }
    }

    suspend fun dispatchPublicApiEmail(to: String, subject: String, text: String): OperationOutcome<PublicApiResponse> {
        val config = prefsStore.configFlow.first()
        val apiKey = prefsStore.getDecryptedPublicApiKey()
        if (apiKey.isBlank()) return OperationOutcome.Failure("Configure an ALO Labs API Key first.")
        return runCatching {
            val res = networkClient.apiFor(config.serverBaseUrl).sendEmailViaPublicApi(
                bearerApiKey = "Bearer $apiKey",
                requestId = UUID.randomUUID().toString(),
                body = SendEmailApiRequest(to = to.trim(), subject = subject.trim(), text = text)
            )
            val body = res.body()
            if (res.isSuccessful && body != null) {
                logAudit("API", AuditSeverity.INFO, "Public Email API call", "messageId=${body.messageId}, status=${body.status}")
                OperationOutcome.Success(body, body.message ?: "Email request accepted.")
            } else {
                OperationOutcome.Failure(body?.error ?: "HTTP ${res.code()}", res.code())
            }
        }.getOrElse { ex ->
            OperationOutcome.Failure(ex.message ?: "Request failed")
        }
    }

    suspend fun sendPublicApiOtp(recipient: String, channel: String): OperationOutcome<PublicApiResponse> {
        val config = prefsStore.configFlow.first()
        val apiKey = prefsStore.getDecryptedPublicApiKey()
        if (apiKey.isBlank()) return OperationOutcome.Failure("Configure an ALO Labs API Key first.")
        return runCatching {
            val res = networkClient.apiFor(config.serverBaseUrl).sendOtpViaPublicApi(
                bearerApiKey = "Bearer $apiKey",
                requestId = UUID.randomUUID().toString(),
                body = SendOtpApiRequest(recipient = recipient.trim(), channel = channel)
            )
            val body = res.body()
            if (res.isSuccessful && body != null) {
                OperationOutcome.Success(body, body.message ?: "OTP sent via $channel.")
            } else {
                OperationOutcome.Failure(body?.error ?: "HTTP ${res.code()}", res.code())
            }
        }.getOrElse { ex ->
            OperationOutcome.Failure(ex.message ?: "Request failed")
        }
    }

    suspend fun verifyPublicApiOtp(recipient: String, code: String): OperationOutcome<PublicApiResponse> {
        val config = prefsStore.configFlow.first()
        val apiKey = prefsStore.getDecryptedPublicApiKey()
        if (apiKey.isBlank()) return OperationOutcome.Failure("Configure an ALO Labs API Key first.")
        return runCatching {
            val res = networkClient.apiFor(config.serverBaseUrl).verifyOtpViaPublicApi(
                bearerApiKey = "Bearer $apiKey",
                requestId = UUID.randomUUID().toString(),
                body = VerifyOtpApiRequest(recipient = recipient.trim(), code = code.trim())
            )
            val body = res.body()
            if (res.isSuccessful && body != null) {
                OperationOutcome.Success(body, if (body.verified == true) "OTP Verified" else "OTP Invalid")
            } else {
                OperationOutcome.Failure(body?.error ?: "HTTP ${res.code()}", res.code())
            }
        }.getOrElse { ex ->
            OperationOutcome.Failure(ex.message ?: "Request failed")
        }
    }

    suspend fun setSimEnabled(subscriptionId: Int, enabled: Boolean) {
        database.simConfigDao().setSimEnabled(subscriptionId, enabled)
        logAudit("SIM", AuditSeverity.INFO, "SIM slot ${if (enabled) "enabled" else "disabled"}", "subId=$subscriptionId")
    }

    suspend fun setSimLimit(subscriptionId: Int, limit: Int) {
        database.simConfigDao().setSimLimit(subscriptionId, limit.coerceIn(1, 120))
    }

    suspend fun setPreferredSim(subscriptionId: Int) {
        prefsStore.updatePreferredSim(subscriptionId)
    }

    /**
     * Stores or clears an encrypted manual SIM phone number override (MSISDN fallback)
     * for carriers/devices where SubscriptionInfo does not expose line1Number (Section 31B #6).
     * Plaintext phone numbers are never written to audit logs.
     */
    suspend fun saveManualSimNumber(subscriptionId: Int, rawPhone: String): OperationOutcome<String> {
        val trimmed = rawPhone.trim()
        if (trimmed.isEmpty()) {
            prefsStore.saveManualSimNumber(subscriptionId, "")
            logAudit("SIM", AuditSeverity.INFO, "Manual SIM number cleared", "subId=$subscriptionId, action=cleared")
            return OperationOutcome.Success("", "Manual number cleared for SIM subId=$subscriptionId.")
        }
        val normalized = AloCallingEngine.validateUrgentHotlineE164(trimmed)
            ?: return OperationOutcome.Failure("Enter a valid E.164 or Bangladesh mobile number (e.g. +8801XXXXXXXXX).")
        prefsStore.saveManualSimNumber(subscriptionId, normalized)
        logAudit("SIM", AuditSeverity.INFO, "Manual SIM number updated", "subId=$subscriptionId, action=updated")
        return OperationOutcome.Success(normalized, "Saved encrypted manual number for SIM subId=$subscriptionId.")
    }

    suspend fun addWebhookEndpoint(
        label: String,
        url: String,
        signingSecret: String,
        eventsCsv: String = WebhookEventTypes.ALL.joinToString(",")
    ): OperationOutcome<WebhookEndpointEntity> {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("https://")) {
            return OperationOutcome.Failure("Webhook URL must use HTTPS (e.g., https://your-server.com/webhook).")
        }
        val cleanEvents = eventsCsv.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(",")
            .ifBlank { WebhookEventTypes.ALL.joinToString(",") }
        val endpoint = WebhookEndpointEntity(
            id = "wh-${UUID.randomUUID().toString().take(10)}",
            label = label.trim().ifBlank { "Custom Webhook" },
            url = cleanUrl,
            encryptedSigningSecret = crypto.encrypt(signingSecret.trim()),
            isEnabled = true,
            eventsCsv = cleanEvents
        )
        database.webhookDao().upsertEndpoint(endpoint)
        logAudit("WEBHOOK", AuditSeverity.INFO, "Webhook endpoint added", "${endpoint.label} -> $cleanUrl")
        return OperationOutcome.Success(endpoint, "Webhook endpoint saved.")
    }

    suspend fun updateWebhookEndpointEvents(endpoint: WebhookEndpointEntity, eventsCsv: String) {
        val cleanEvents = eventsCsv.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(",")
            .ifBlank { WebhookEventTypes.ALL.joinToString(",") }
        database.webhookDao().upsertEndpoint(endpoint.copy(eventsCsv = cleanEvents))
        logAudit("WEBHOOK", AuditSeverity.INFO, "Webhook subscriptions updated", "${endpoint.label}: $cleanEvents")
    }

    suspend fun toggleWebhookEndpoint(id: String, enabled: Boolean) {
        database.webhookDao().setEndpointEnabled(id, enabled)
    }

    suspend fun deleteWebhookEndpoint(id: String) {
        database.webhookDao().deleteEndpoint(id)
    }

    suspend fun testWebhookEndpoint(endpoint: WebhookEndpointEntity): OperationOutcome<Int> {
        val deviceId = prefsStore.ensureDeviceId()
        val result = webhookDispatcher.sendTestPing(endpoint, deviceId)
        return result.fold(
            onSuccess = { code -> OperationOutcome.Success(code, "Webhook test succeeded (HTTP $code).") },
            onFailure = { ex -> OperationOutcome.Failure("Webhook test failed: ${ex.message}") }
        )
    }

    suspend fun saveMqttConfig(
        enabled: Boolean,
        host: String,
        port: Int,
        useTls: Boolean,
        clientId: String,
        username: String,
        password: String?,
        topicPrefix: String,
        publishSimTelemetry: Boolean,
        publishDeliveryReports: Boolean,
        qos: Int
    ): OperationOutcome<Unit> {
        val cleanHost = host.trim()
        if (enabled && cleanHost.isBlank()) {
            return OperationOutcome.Failure("Enter an MQTT broker host (e.g., broker.alolabs.net) before enabling.")
        }
        if (port !in 1..65535) {
            return OperationOutcome.Failure("MQTT port must be between 1 and 65535.")
        }
        val scheme = if (useTls) "mqtts" else "mqtt"
        prefsStore.saveMqttConfig(
            enabled = enabled,
            host = cleanHost,
            port = port,
            useTls = useTls,
            clientId = clientId,
            username = username,
            password = password,
            topicPrefix = topicPrefix,
            publishSimTelemetry = publishSimTelemetry,
            publishDeliveryReports = publishDeliveryReports,
            qos = qos
        )
        logAudit(
            "WEBHOOK",
            AuditSeverity.INFO,
            "MQTT broker config saved",
            "${if (enabled) "ENABLED" else "DISABLED"} • $scheme://$cleanHost:$port • prefix=${MqttTopicBuilder.normalizePrefix(topicPrefix)}"
        )
        return OperationOutcome.Success(Unit, "MQTT configuration saved ($scheme://$cleanHost:$port).")
    }

    suspend fun testMqttPublish(): OperationOutcome<Unit> {
        val config = prefsStore.configFlow.first()
        if (config.mqttHost.isBlank()) {
            return OperationOutcome.Failure("Configure and save an MQTT broker host first.")
        }
        val deviceId = prefsStore.ensureDeviceId()
        val topic = MqttTopicBuilder.heartbeatTopic(config.mqttTopicPrefix, deviceId)
        val payload = webhookDispatcher.buildCloudEventJson(
            eventType = WebhookEventTypes.HEARTBEAT_ONLINE,
            deviceId = deviceId,
            data = mapOf(
                "device_id" to deviceId,
                "test" to true,
                "status" to "online",
                "timestamp" to System.currentTimeMillis()
            )
        )
        val result = publishToMqtt(config, deviceId, topic, WebhookEventTypes.HEARTBEAT_ONLINE, payload)
        return result.fold(
            onSuccess = { OperationOutcome.Success(Unit, "MQTT test packet published to $topic.") },
            onFailure = { ex -> OperationOutcome.Failure("MQTT publish failed: ${ex.message}") }
        )
    }

    suspend fun captureSystemHealth(): SystemHealthSnapshot? {
        val monitor = systemHealthMonitor ?: return null
        val config = prefsStore.configFlow.first()
        return monitor.captureSnapshot(
            isGatewayRunning = config.isGatewayRunning,
            lastHeartbeatAt = config.lastHeartbeatAt,
            heartbeatIntervalSeconds = config.heartbeatIntervalSeconds
        )
    }

    suspend fun recordWatchdogHeartbeat(reason: String = "Scheduled watchdog tick"): SystemHealthSnapshot? {
        val health = captureSystemHealth() ?: return null
        val config = prefsStore.configFlow.first()
        val queueDepth = database.smsJobDao().observeQueueDepth().first()
        val severity = when (health.watchdogStatus.name) {
            "CRITICAL" -> AuditSeverity.ERROR
            "WARNING" -> AuditSeverity.WARN
            else -> AuditSeverity.INFO
        }
        logAudit(
            "HEARTBEAT",
            severity,
            "Watchdog heartbeat • ${health.watchdogStatus.label}",
            "$reason • CPU ${health.cpuLoadPercent}% • RAM ${health.memoryPercent}% • Bat ${health.batteryPercent}% • Q:$queueDepth"
        )
        if (!config.hasDeviceToken && (config.mqttEnabled || database.webhookDao().getEnabledEndpoints().isNotEmpty())) {
            val snapshot = telemetryCollector.captureAndSyncSimConfigs()
            pushWatchdogAndTelemetrySilently(config, snapshot, queueDepth, includeTelemetry = config.mqttPublishSimTelemetry)
        }
        return health
    }

    suspend fun pushSimTelemetryNow(): OperationOutcome<Int> {
        val config = prefsStore.configFlow.first()
        val deviceId = prefsStore.ensureDeviceId()
        val snapshot = telemetryCollector.captureAndSyncSimConfigs()
        val simConfigs = database.simConfigDao().getAllSync()
        val queueDepth = database.smsJobDao().observeQueueDepth().first()
        val health = captureSystemHealth()
        val data = buildSimTelemetryData(deviceId, snapshot, simConfigs, queueDepth, health)

        val httpCount = webhookDispatcher.dispatchEvent(
            eventType = WebhookEventTypes.SIM_TELEMETRY,
            deviceId = deviceId,
            data = data
        )

        var mqttOk = false
        var mqttErr: String? = null
        if (config.mqttEnabled && config.mqttHost.isNotBlank()) {
            val topic = MqttTopicBuilder.simTelemetryTopic(config.mqttTopicPrefix, deviceId)
            val payload = webhookDispatcher.buildCloudEventJson(WebhookEventTypes.SIM_TELEMETRY, deviceId, data)
            publishToMqtt(config, deviceId, topic, WebhookEventTypes.SIM_TELEMETRY, payload)
                .onSuccess { mqttOk = true }
                .onFailure { mqttErr = it.message }
        }

        val totalSucceeded = httpCount + if (mqttOk) 1 else 0
        val hasHttpEndpoints = database.webhookDao().getEnabledEndpoints().isNotEmpty()
        val hasMqtt = config.mqttEnabled && config.mqttHost.isNotBlank()
        if (!hasHttpEndpoints && !hasMqtt) {
            return OperationOutcome.Failure("Add an HTTPS webhook or enable an MQTT broker first.")
        }

        logAudit(
            "TELEMETRY",
            if (totalSucceeded > 0) AuditSeverity.INFO else AuditSeverity.WARN,
            "SIM telemetry pushed ($totalSucceeded target(s))",
            "HTTP=$httpCount • MQTT=${if (mqttOk) "OK" else (mqttErr ?: "OFF")} • SIMs=${snapshot.sims.size}"
        )

        return if (totalSucceeded > 0) {
            OperationOutcome.Success(
                totalSucceeded,
                "SIM telemetry pushed (HTTP: $httpCount, MQTT: ${if (mqttOk) "OK" else "skipped/failed"})."
            )
        } else {
            OperationOutcome.Failure("Telemetry push failed. ${mqttErr ?: "Check webhook URLs and delivery log."}")
        }
    }

    private suspend fun pushWatchdogAndTelemetrySilently(
        config: GatewayConfig,
        snapshot: DeviceTelemetrySnapshot,
        queueDepth: Int,
        includeTelemetry: Boolean
    ) {
        val deviceId = prefsStore.ensureDeviceId()
        val simConfigs = database.simConfigDao().getAllSync()
        val health = captureSystemHealth()
        val data = buildSimTelemetryData(deviceId, snapshot, simConfigs, queueDepth, health)
        webhookDispatcher.dispatchEvent(WebhookEventTypes.WATCHDOG_HEARTBEAT, deviceId, data)
        if (includeTelemetry) {
            webhookDispatcher.dispatchEvent(WebhookEventTypes.SIM_TELEMETRY, deviceId, data)
        }
        if (config.mqttEnabled && config.mqttHost.isNotBlank()) {
            val hbTopic = MqttTopicBuilder.heartbeatTopic(config.mqttTopicPrefix, deviceId)
            val hbPayload = webhookDispatcher.buildCloudEventJson(WebhookEventTypes.WATCHDOG_HEARTBEAT, deviceId, data)
            publishToMqtt(config, deviceId, hbTopic, WebhookEventTypes.WATCHDOG_HEARTBEAT, hbPayload)
            if (includeTelemetry) {
                val telTopic = MqttTopicBuilder.simTelemetryTopic(config.mqttTopicPrefix, deviceId)
                val telPayload = webhookDispatcher.buildCloudEventJson(WebhookEventTypes.SIM_TELEMETRY, deviceId, data)
                publishToMqtt(config, deviceId, telTopic, WebhookEventTypes.SIM_TELEMETRY, telPayload)
            }
        }
    }

    private fun buildSimTelemetryData(
        deviceId: String,
        snapshot: DeviceTelemetrySnapshot,
        simConfigs: List<SimConfigEntity>,
        queueDepth: Int,
        health: SystemHealthSnapshot?
    ): Map<String, Any?> {
        val configMap = simConfigs.associateBy { it.subscriptionId }
        val simsSummary = snapshot.sims.joinToString("; ") { sim ->
            val enabled = configMap[sim.subscriptionId]?.isEnabled ?: true
            "slot=${sim.slotIndex + 1},carrier=${sim.operatorName},mccmnc=${sim.mccMnc},dbm=${sim.signalDbm ?: -999},roaming=${sim.isRoaming},net=${sim.networkType},enabled=$enabled"
        }
        return mapOf(
            "device_id" to deviceId,
            "battery_percent" to snapshot.batteryPercent,
            "is_charging" to snapshot.isCharging,
            "network_type" to snapshot.networkType,
            "is_online" to snapshot.isOnline,
            "queue_depth" to queueDepth,
            "active_sim_count" to simConfigs.count { it.isEnabled },
            "primary_signal_dbm" to snapshot.primarySignalDbm,
            "sims_summary" to simsSummary,
            "cpu_load_percent" to health?.cpuLoadPercent,
            "memory_percent" to health?.memoryPercent,
            "memory_used_mb" to health?.memoryUsedMb,
            "memory_total_mb" to health?.memoryTotalMb,
            "battery_temp_c" to health?.batteryTempC,
            "watchdog_status" to health?.watchdogStatus?.label,
            "captured_at" to snapshot.capturedAt
        )
    }

    private suspend fun publishToMqtt(
        config: GatewayConfig,
        deviceId: String,
        topic: String,
        eventType: String,
        payloadJson: String
    ): Result<Unit> {
        val scheme = if (config.mqttUseTls) "mqtts" else "mqtt"
        val targetUri = "$scheme://${config.mqttHost}:${config.mqttPort}/$topic"
        val password = prefsStore.getDecryptedMqttPassword()
        val publishConfig = MqttPublishConfig(
            host = config.mqttHost,
            port = config.mqttPort,
            useTls = config.mqttUseTls,
            clientId = config.mqttClientId.ifBlank { "alo-${deviceId.takeLast(8)}" },
            username = config.mqttUsername,
            password = password
        )
        val result = mqttTelemetryClient.publish(publishConfig, topic, payloadJson, qos = config.mqttQos)
        result.onSuccess {
            prefsStore.recordMqttPublishResult(true, null)
            webhookDispatcher.recordExternalDelivery("mqtt", eventType, targetUri, true, "MQTT QoS ${config.mqttQos} ACK")
        }.onFailure { ex ->
            val err = ex.message ?: "MQTT error"
            prefsStore.recordMqttPublishResult(false, err)
            webhookDispatcher.recordExternalDelivery("mqtt", eventType, targetUri, false, err)
        }
        return result
    }

    suspend fun toggleLocalHttpServer(enabled: Boolean, port: Int): OperationOutcome<String> {
        val cleanPort = port.coerceIn(1024, 65535)
        prefsStore.setLocalServerConfig(enabled, cleanPort)
        val key = prefsStore.ensureLocalServerApiKey()
        if (enabled) {
            localHttpServer.start(cleanPort)
        } else {
            localHttpServer.stop()
        }
        return OperationOutcome.Success(
            key,
            if (enabled) "On-device HTTP server enabled on port $cleanPort." else "On-device HTTP server stopped."
        )
    }

    suspend fun rotateLocalHttpApiKey(): OperationOutcome<String> {
        val newKey = prefsStore.rotateLocalServerApiKey()
        logAudit("SECURITY", AuditSeverity.INFO, "Local HTTP API key rotated", "Generated new x-api-key credential.")
        return OperationOutcome.Success(newKey, "New x-api-key generated. Copy it now.")
    }

    suspend fun getDecryptedLocalApiKey(): String = prefsStore.ensureLocalServerApiKey()

    suspend fun saveE2eeConfig(enabled: Boolean, passphrase: String?): OperationOutcome<Unit> {
        if (enabled && passphrase.isNullOrBlank() && !prefsStore.configFlow.first().hasE2eePassphrase) {
            return OperationOutcome.Failure("Enter an E2EE passphrase before enabling encryption.")
        }
        prefsStore.saveE2eeSettings(enabled, passphrase)
        logAudit("SECURITY", AuditSeverity.INFO, "E2EE ${if (enabled) "enabled" else "disabled"}", "AES-256-GCM payload encryption updated.")
        return OperationOutcome.Success(Unit, if (enabled) "E2EE enabled." else "E2EE disabled.")
    }

    // --- Free Zero-Cost Multi-Company Sender Channels & Student OTP Router ---

    suspend fun addSenderChannel(
        companyCode: String,
        label: String,
        channelType: String,
        addressOrPhone: String,
        simSubscriptionId: Int?,
        whatsappBridgeUrl: String,
        smtpHost: String,
        smtpPort: Int,
        smtpUsername: String,
        smtpPassword: String
    ): OperationOutcome<com.example.gateway.data.local.SenderChannelEntity> {
        val result = zeroCostOtpRouter.addSenderChannel(
            companyCode = companyCode,
            label = label,
            channelType = channelType,
            addressOrPhone = addressOrPhone,
            simSubscriptionId = simSubscriptionId,
            whatsappBridgeUrl = whatsappBridgeUrl,
            smtpHost = smtpHost,
            smtpPort = smtpPort,
            smtpUsername = smtpUsername,
            smtpPassword = smtpPassword
        )
        return result.fold(
            onSuccess = { ch -> OperationOutcome.Success(ch, "Added ${ch.channelType} sender (${ch.addressOrPhone}) for ${ch.companyCode}.") },
            onFailure = { ex -> OperationOutcome.Failure(ex.message ?: "Failed to save sender channel.") }
        )
    }

    suspend fun toggleSenderChannel(id: String, active: Boolean) {
        database.senderChannelDao().setActive(id, active)
    }

    suspend fun deleteSenderChannel(id: String) {
        database.senderChannelDao().delete(id)
    }

    suspend fun dispatchFreeStudentOtp(
        companyCode: String,
        phone: String,
        email: String,
        preferWhatsApp: Boolean
    ): OperationOutcome<ZeroCostOtpDispatchResult> {
        val result = zeroCostOtpRouter.dispatchFreeOtp(
            companyCode = companyCode,
            recipientPhone = phone,
            recipientEmail = email,
            preferWhatsApp = preferWhatsApp
        )
        return result.fold(
            onSuccess = { out ->
                OperationOutcome.Success(out, "Free OTP sent via ${out.channelUsed} (${out.senderAddress}).")
            },
            onFailure = { ex ->
                OperationOutcome.Failure(ex.message ?: "Could not deliver OTP.")
            }
        )
    }

    suspend fun verifyStudentOtp(companyCode: String, recipient: String, code: String): OperationOutcome<OtpVerifyResult> {
        val res = zeroCostOtpRouter.verifyOtp(recipient, code, companyCode)
        return if (res.verified) {
            OperationOutcome.Success(res, res.message)
        } else {
            OperationOutcome.Failure(res.message)
        }
    }

    // --- AloRE Engine & Free Multi-Company AI Model Gateways / Coding Agents ---

    suspend fun addAiGateway(
        companyCode: String,
        name: String,
        gatewayType: String,
        endpointUrl: String,
        modelId: String,
        apiKey: String
    ): OperationOutcome<AiGatewayEntity> {
        val cleanUrl = endpointUrl.trim().trimEnd('/')
        // HTTPS is required in production (the endpoint receives a Bearer API key);
        // private-LAN HTTP is a debug-build-only development allowance.
        if (!AloCallingEngine.isAllowedProjectUrl(cleanUrl, allowPrivateLanHttp = BuildConfig.DEBUG)) {
            return OperationOutcome.Failure(
                "Gateway endpoint must use HTTPS. Private LAN HTTP is allowed only in debug builds " +
                    "(e.g. http://192.168.1.50:11434)."
            )
        }
        val cleanModel = modelId.trim()
        if (cleanModel.isBlank()) {
            return OperationOutcome.Failure("Model ID is required (e.g., qwen2.5-coder:7b or llama-3.3-70b-versatile).")
        }
        val cleanName = name.trim().ifBlank { cleanModel }
        val cleanCompany = companyCode.trim().uppercase().ifBlank { "ALL" }
        val cleanKey = apiKey.trim()
        val encrypted = if (cleanKey.isNotBlank()) crypto.encrypt(cleanKey) else ""
        val prefix = if (cleanKey.isNotBlank()) crypto.maskCredential(cleanKey) else "Keyless / Local"

        val entity = AiGatewayEntity(
            id = "ai-${UUID.randomUUID().toString().take(8)}",
            companyCode = cleanCompany,
            name = cleanName,
            gatewayType = if (gatewayType == "CODING_AGENT") "CODING_AGENT" else "AI_MODEL_GATEWAY",
            endpointUrl = cleanUrl,
            modelId = cleanModel,
            encryptedApiKey = encrypted,
            keyPrefix = prefix,
            isActive = true,
            isPrivateLocked = true
        )
        database.aiGatewayDao().upsert(entity)
        logAudit(
            category = "AI_GATEWAY",
            severity = AuditSeverity.INFO,
            title = "Registered ${entity.gatewayType} (${entity.name})",
            detail = "Scope=$cleanCompany • Model=$cleanModel • Endpoint=$cleanUrl"
        )
        return OperationOutcome.Success(entity, "Connected ${entity.name} for $cleanCompany.")
    }

    suspend fun toggleAiGateway(id: String, active: Boolean) {
        database.aiGatewayDao().setActive(id, active)
    }

    suspend fun deleteAiGateway(id: String) {
        database.aiGatewayDao().delete(id)
    }

    suspend fun probeAiGateway(id: String): OperationOutcome<String> {
        val gw = database.aiGatewayDao().getById(id)
            ?: return OperationOutcome.Failure("AI gateway not found.")
        val key = crypto.decrypt(gw.encryptedApiKey)
        val probe = freeAiGatewayClient.probeGateway(gw.endpointUrl, key)
        return probe.fold(
            onSuccess = { (latency, note) ->
                database.aiGatewayDao().updateProbeResult(id, latency, note)
                OperationOutcome.Success(note, "${gw.name}: $note")
            },
            onFailure = { ex ->
                val note = ex.message ?: "Unreachable"
                database.aiGatewayDao().updateProbeResult(id, null, note)
                OperationOutcome.Failure("${gw.name} probe failed: $note")
            }
        )
    }

    suspend fun runAloReAnalysis(
        companyCode: String,
        sourceRepoUrl: String,
        useConnectedAi: Boolean
    ): OperationOutcome<BlueprintAnalysisEntity> {
        val inspected = aloReEngine.inspectOpenSourceBlueprint(companyCode, sourceRepoUrl)
        if (inspected.isFailure) {
            return OperationOutcome.Failure(inspected.exceptionOrNull()?.message ?: "AloRE analysis failed.")
        }
        var entity = inspected.getOrThrow()
        if (useConnectedAi) {
            val active = database.aiGatewayDao().getActive().filter { it.isPrivateLocked }
            val gw = active.firstOrNull { it.companyCode.equals(entity.companyCode, ignoreCase = true) }
                ?: active.firstOrNull { it.companyCode.equals("ALL", ignoreCase = true) }
                ?: active.firstOrNull()
            if (gw != null) {
                val key = crypto.decrypt(gw.encryptedApiKey)
                val aiRes = freeAiGatewayClient.sendPrompt(
                    endpointUrl = gw.endpointUrl,
                    modelId = gw.modelId,
                    apiKey = key,
                    systemPrompt = "You are ${AloReEngine.ENGINE_BRAND} Protocol Architect. Provide 3 concise adaptation steps mapping an open-source communication tool into ALO private multi-company routes.",
                    userPrompt = "Source: ${entity.sourceRepoUrl}\nProtocol: ${entity.detectedProtocol}\nMapped endpoint: ${entity.rebrandedEndpointPath}\nCompany: ${entity.companyCode}"
                )
                aiRes.getOrNull()?.let { out ->
                    database.aiGatewayDao().updateProbeResult(gw.id, out.latencyMs, "Active (${out.latencyMs}ms)")
                    entity = entity.copy(aiAnalysisNote = "[${gw.name} • ${out.modelUsed}]: ${out.content}")
                }
            }
        }
        database.blueprintAnalysisDao().upsert(entity)
        logAudit(
            category = "ALORE_ENGINE",
            severity = AuditSeverity.INFO,
            title = "AloRE blueprint saved (${entity.detectedProtocol})",
            detail = "Scope=${entity.companyCode} -> ${entity.rebrandedEndpointPath}"
        )
        return OperationOutcome.Success(entity, "AloRE Engine mapped ${entity.detectedProtocol} for ${entity.companyCode}.")
    }

    suspend fun deleteAloReBlueprint(id: String) {
        database.blueprintAnalysisDao().delete(id)
    }

    suspend fun runAiCodingPrompt(
        gatewayId: String,
        companyCode: String,
        prompt: String
    ): OperationOutcome<AiCompletionResult> {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isBlank()) {
            return OperationOutcome.Failure("Enter a prompt or coding agent task.")
        }
        val cleanCompany = companyCode.trim().uppercase().ifBlank { "ALL" }
        val active = database.aiGatewayDao().getActive().filter { it.isPrivateLocked }
        val gw = if (gatewayId.isNotBlank()) {
            active.firstOrNull { it.id == gatewayId }
        } else {
            active.firstOrNull { it.companyCode.equals(cleanCompany, ignoreCase = true) }
                ?: active.firstOrNull { it.companyCode.equals("ALL", ignoreCase = true) }
                ?: active.firstOrNull()
        } ?: return OperationOutcome.Failure("Add and enable at least one free AI model gateway or coding agent first.")

        val key = crypto.decrypt(gw.encryptedApiKey)
        val systemPrompt = if (gw.gatewayType == "CODING_AGENT") {
            "You are a private ALO Multi-Company Coding Agent powered by ${AloReEngine.ENGINE_BRAND}. Write concise, copy-ready integration code for /v1/otp/send, /v1/messages/send, and private x-api-key headers."
        } else {
            "You are an internal ALO Multi-Company Control Center AI running on a zero-cost private model gateway."
        }

        val res = freeAiGatewayClient.sendPrompt(
            endpointUrl = gw.endpointUrl,
            modelId = gw.modelId,
            apiKey = key,
            systemPrompt = systemPrompt,
            userPrompt = "Company Scope: $cleanCompany\nTask: $cleanPrompt"
        )
        return res.fold(
            onSuccess = { out ->
                database.aiGatewayDao().updateProbeResult(gw.id, out.latencyMs, "Active (${out.latencyMs}ms)")
                OperationOutcome.Success(out, "${gw.name} (${out.modelUsed}) responded in ${out.latencyMs}ms.")
            },
            onFailure = { ex ->
                database.aiGatewayDao().updateProbeResult(gw.id, null, ex.message ?: "Request failed")
                OperationOutcome.Failure(ex.message ?: "Upstream AI gateway request failed.")
            }
        )
    }

    suspend fun logAudit(category: String, severity: AuditSeverity, title: String, detail: String) {
        database.auditLogDao().insert(
            AuditLogEntity(
                category = category,
                severity = severity.name,
                title = title,
                detail = detail
            )
        )
        database.auditLogDao().trimOldLogs()
    }

    private fun startOfDayMillis(): Long {
        val cal = java.util.Calendar.getInstance()
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }
}
