package com.example.gateway.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.gateway.data.local.AiGatewayEntity
import com.example.gateway.data.local.AuditLogEntity
import com.example.gateway.data.local.BlueprintAnalysisEntity
import com.example.gateway.data.local.InboundSmsEntity
import com.example.gateway.data.local.OtpRecordEntity
import com.example.gateway.data.local.SenderChannelEntity
import com.example.gateway.data.local.SimConfigEntity
import com.example.gateway.data.local.SmsJobEntity
import com.example.gateway.data.local.SmsLogEntity
import com.example.gateway.data.local.WebhookDeliveryEntity
import com.example.gateway.data.local.WebhookEndpointEntity
import com.example.gateway.data.remote.PublicHealthResponse
import com.example.gateway.data.remote.UsageSummaryResponse
import com.example.gateway.data.repository.GatewayRepository
import com.example.gateway.data.repository.OperationOutcome
import com.example.gateway.otp.ZeroCostOtpDispatchResult
import com.example.gateway.security.AuthHeaderScheme
import com.example.gateway.security.BackendPlatformMode
import com.example.gateway.security.ClusterProvisioningPayload
import com.example.gateway.security.GatewayConfig
import com.example.gateway.security.QrParseResult
import com.example.gateway.security.QrProvisioningManager
import com.example.gateway.server.LocalHttpGatewayServer
import com.example.gateway.telemetry.DeviceTelemetrySnapshot
import com.example.gateway.telemetry.SystemHealthSnapshot
import com.example.gateway.webhook.WebhookEventTypes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ApiConsoleState(
    val isLoading: Boolean = false,
    val healthResult: PublicHealthResponse? = null,
    val usageResult: UsageSummaryResponse? = null,
    val lastOutputMessage: String? = null,
    val lastOutputSuccess: Boolean = true
)

data class GatewayUiState(
    val config: GatewayConfig = GatewayConfig(),
    val telemetry: DeviceTelemetrySnapshot? = null,
    val systemHealth: SystemHealthSnapshot? = null,
    val healthHistory: List<SystemHealthSnapshot> = emptyList(),
    val jobs: List<SmsJobEntity> = emptyList(),
    val inboundSms: List<InboundSmsEntity> = emptyList(),
    val simConfigs: List<SimConfigEntity> = emptyList(),
    val auditLogs: List<AuditLogEntity> = emptyList(),
    val webhookEndpoints: List<WebhookEndpointEntity> = emptyList(),
    val webhookDeliveries: List<WebhookDeliveryEntity> = emptyList(),
    val senderChannels: List<SenderChannelEntity> = emptyList(),
    val otpRecords: List<OtpRecordEntity> = emptyList(),
    val aiGateways: List<AiGatewayEntity> = emptyList(),
    val blueprints: List<BlueprintAnalysisEntity> = emptyList(),
    val smsLogs: List<SmsLogEntity> = emptyList(),
    val lastAiOutput: Pair<String, Boolean>? = null,
    val lastOtpResult: ZeroCostOtpDispatchResult? = null,
    val pendingProvisioningPayload: ClusterProvisioningPayload? = null,
    val localIpAddresses: List<String> = emptyList(),
    val revealedLocalApiKey: String? = null,
    val revealedNodeCredentials: Pair<String, String>? = null,
    val revealedApiAuthTokens: Pair<String, String>? = null,
    val queueDepth: Int = 0,
    val sentTodayCount: Int = 0,
    val deliveredTodayCount: Int = 0,
    val failedTodayCount: Int = 0,
    val isBusy: Boolean = false,
    val bannerMessage: String? = null,
    val bannerIsError: Boolean = false,
    val apiConsole: ApiConsoleState = ApiConsoleState()
)

private data class LocalCounts(
    val queueDepth: Int,
    val sentToday: Int,
    val deliveredToday: Int,
    val failedToday: Int
)

private data class LocalLists(
    val jobs: List<SmsJobEntity>,
    val inbound: List<InboundSmsEntity>,
    val sims: List<SimConfigEntity>,
    val logs: List<AuditLogEntity>,
    val webhooks: List<WebhookEndpointEntity>,
    val webhookDeliveries: List<WebhookDeliveryEntity>,
    val senderChannels: List<SenderChannelEntity>,
    val otpRecords: List<OtpRecordEntity>,
    val aiGateways: List<AiGatewayEntity>,
    val blueprints: List<BlueprintAnalysisEntity>,
    val smsLogs: List<SmsLogEntity>
)

private data class RevealedStateBundle(
    val localApiKey: String?,
    val nodeCreds: Pair<String, String>?,
    val lastOtpResult: ZeroCostOtpDispatchResult?,
    val lastAiOutput: Pair<String, Boolean>?,
    val pendingProvisioning: ClusterProvisioningPayload?,
    val systemHealth: SystemHealthSnapshot? = null,
    val healthHistory: List<SystemHealthSnapshot> = emptyList(),
    val apiAuthTokens: Pair<String, String>? = null
)

private data class OpsUiState(
    val isBusy: Boolean,
    val banner: Pair<String, Boolean>?,
    val console: ApiConsoleState,
    val localIps: List<String>,
    val revealed: RevealedStateBundle
)

class GatewayViewModel(
    private val repository: GatewayRepository
) : ViewModel() {

    private val telemetryFlow = MutableStateFlow<DeviceTelemetrySnapshot?>(null)
    private val busyFlow = MutableStateFlow(false)
    private val bannerFlow = MutableStateFlow<Pair<String, Boolean>?>(null)
    private val apiConsoleFlow = MutableStateFlow(ApiConsoleState())
    private val localIpsFlow = MutableStateFlow<List<String>>(emptyList())
    private val revealedLocalKeyFlow = MutableStateFlow<String?>(null)
    private val revealedNodeCredsFlow = MutableStateFlow<Pair<String, String>?>(null)
    private val lastOtpResultFlow = MutableStateFlow<ZeroCostOtpDispatchResult?>(null)
    private val lastAiOutputFlow = MutableStateFlow<Pair<String, Boolean>?>(null)
    private val pendingProvisioningFlow = MutableStateFlow<ClusterProvisioningPayload?>(null)
    private val healthStateFlow = MutableStateFlow<Pair<SystemHealthSnapshot?, List<SystemHealthSnapshot>>>(null to emptyList())
    private val revealedApiAuthTokensFlow = MutableStateFlow<Pair<String, String>?>(null)

    private val countsFlow = combine(
        repository.queueDepthFlow,
        repository.observeSuccessToday(),
        repository.observeDeliveredToday(),
        repository.observeFailedToday()
    ) { queue, sent, delivered, failed ->
        LocalCounts(queue, sent, delivered, failed)
    }

    private val listsFlow = combine(
        combine(repository.recentJobsFlow, repository.recentInboundFlow) { jobs, inbound -> jobs to inbound },
        combine(repository.simConfigsFlow, repository.auditLogsFlow) { sims, logs -> sims to logs },
        combine(repository.webhookEndpointsFlow, repository.webhookDeliveriesFlow) { wh, del -> wh to del },
        combine(repository.senderChannelsFlow, repository.otpRecordsFlow) { ch, otps -> ch to otps },
        combine(repository.aiGatewaysFlow, repository.blueprintsFlow, repository.smsLogsFlow) { gws, bps, smsLogs ->
            Triple(gws, bps, smsLogs)
        }
    ) { (jobs, inbound), (sims, logs), (webhooks, deliveries), (channels, otps), (gws, bps, smsLogs) ->
        LocalLists(jobs, inbound, sims, logs, webhooks, deliveries, channels, otps, gws, bps, smsLogs)
    }

    private val revealedKeysFlow = combine(
        combine(revealedLocalKeyFlow, revealedNodeCredsFlow, revealedApiAuthTokensFlow) { localKey, nodeCreds, apiTokens ->
            Triple(localKey, nodeCreds, apiTokens)
        },
        combine(lastOtpResultFlow, lastAiOutputFlow, pendingProvisioningFlow) { otpRes, aiOut, pendingProv ->
            Triple(otpRes, aiOut, pendingProv)
        },
        healthStateFlow
    ) { (localKey, nodeCreds, apiTokens), (otpRes, aiOut, pendingProv), (health, history) ->
        RevealedStateBundle(localKey, nodeCreds, otpRes, aiOut, pendingProv, health, history, apiTokens)
    }

    private val opsFlow = combine(
        busyFlow,
        bannerFlow,
        apiConsoleFlow,
        localIpsFlow,
        revealedKeysFlow
    ) { busy, banner, console, ips, revealed ->
        OpsUiState(busy, banner, console, ips, revealed)
    }

    val uiState: StateFlow<GatewayUiState> = combine(
        repository.configFlow,
        telemetryFlow,
        countsFlow,
        listsFlow,
        opsFlow
    ) { config, telemetry, counts, lists, ops ->
        GatewayUiState(
            config = config,
            telemetry = telemetry,
            systemHealth = ops.revealed.systemHealth,
            healthHistory = ops.revealed.healthHistory,
            jobs = lists.jobs,
            inboundSms = lists.inbound,
            simConfigs = lists.sims,
            auditLogs = lists.logs,
            webhookEndpoints = lists.webhooks,
            webhookDeliveries = lists.webhookDeliveries,
            senderChannels = lists.senderChannels,
            otpRecords = lists.otpRecords,
            aiGateways = lists.aiGateways,
            blueprints = lists.blueprints,
            smsLogs = lists.smsLogs,
            lastAiOutput = ops.revealed.lastAiOutput,
            lastOtpResult = ops.revealed.lastOtpResult,
            pendingProvisioningPayload = ops.revealed.pendingProvisioning,
            localIpAddresses = ops.localIps,
            revealedLocalApiKey = ops.revealed.localApiKey,
            revealedNodeCredentials = ops.revealed.nodeCreds,
            revealedApiAuthTokens = ops.revealed.apiAuthTokens,
            queueDepth = counts.queueDepth,
            sentTodayCount = counts.sentToday,
            deliveredTodayCount = counts.deliveredToday,
            failedTodayCount = counts.failedToday,
            isBusy = ops.isBusy,
            bannerMessage = ops.banner?.first,
            bannerIsError = ops.banner?.second ?: false,
            apiConsole = ops.console
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = GatewayUiState()
    )

    init {
        refreshTelemetry()
    }

    fun dismissBanner() {
        bannerFlow.value = null
    }

    fun refreshTelemetry() {
        viewModelScope.launch {
            telemetryFlow.value = repository.refreshTelemetry()
            localIpsFlow.value = LocalHttpGatewayServer.discoverLocalIpv4Addresses()
            appendHealthSnapshot(repository.captureSystemHealth())
        }
    }

    fun refreshSystemHealth(recordHeartbeatLog: Boolean = false) {
        viewModelScope.launch {
            if (recordHeartbeatLog) {
                busyFlow.value = true
                val snap = repository.recordWatchdogHeartbeat("Manual watchdog check")
                appendHealthSnapshot(snap)
                if (snap != null) {
                    setBanner(
                        "Watchdog ${snap.watchdogStatus.label} • CPU ${snap.cpuLoadPercent}% • RAM ${snap.memoryPercent}% • Bat ${snap.batteryPercent}%",
                        isError = snap.watchdogStatus.name == "CRITICAL"
                    )
                }
                busyFlow.value = false
            } else {
                appendHealthSnapshot(repository.captureSystemHealth())
            }
        }
    }

    private fun appendHealthSnapshot(snapshot: SystemHealthSnapshot?) {
        if (snapshot == null) return
        healthStateFlow.update { (_, existing) ->
            val updated = (existing + snapshot).takeLast(20)
            snapshot to updated
        }
    }

    fun handleIncomingProvisioningUri(rawUri: String): Boolean {
        val defaultUrl = uiState.value.config.serverBaseUrl
        return when (val result = QrProvisioningManager.parseClusterProvisioningPayload(rawUri, defaultClusterUrl = defaultUrl)) {
            is QrParseResult.Success -> {
                pendingProvisioningFlow.value = result.payload
                setBanner("QR provisioning payload loaded for ${result.payload.clusterUrl}", isError = false)
                true
            }
            is QrParseResult.Error -> {
                setBanner(result.reason, isError = true)
                false
            }
        }
    }

    fun clearPendingProvisioningPayload() {
        pendingProvisioningFlow.value = null
    }

    fun enrollDevice(enrollmentToken: String, serverUrl: String, deviceName: String) {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.enrollDevice(enrollmentToken, serverUrl, deviceName)) {
                is OperationOutcome.Success -> setBanner(res.message, isError = false)
                is OperationOutcome.Failure -> setBanner(res.message, isError = true)
            }
            telemetryFlow.value = repository.refreshTelemetry()
            busyFlow.value = false
        }
    }

    fun registerGatewayNode(
        serverUrl: String,
        deviceName: String,
        organizationId: String,
        regenerateDeviceId: Boolean
    ) {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.registerGatewayNode(serverUrl, deviceName, organizationId, regenerateDeviceId)) {
                is OperationOutcome.Success -> {
                    revealedNodeCredsFlow.value = res.data.deviceId to res.data.apiSecretKey
                    setBanner(res.message, isError = false)
                }
                is OperationOutcome.Failure -> setBanner(res.message, isError = true)
            }
            telemetryFlow.value = repository.refreshTelemetry()
            busyFlow.value = false
        }
    }

    fun toggleRevealNodeCredentials() {
        viewModelScope.launch {
            if (revealedNodeCredsFlow.value != null) {
                revealedNodeCredsFlow.value = null
            } else {
                val creds = repository.getDecryptedNodeCredentials()
                if (creds != null) {
                    revealedNodeCredsFlow.value = creds
                } else {
                    setBanner("No API secret key stored yet. Register this node first.", isError = true)
                }
            }
        }
    }

    fun clearRevealedNodeCredentials() {
        revealedNodeCredsFlow.value = null
    }

    fun rotateDeviceToken() {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.rotateDeviceToken()) {
                is OperationOutcome.Success -> setBanner(res.message, isError = false)
                is OperationOutcome.Failure -> setBanner(res.message, isError = true)
            }
            busyFlow.value = false
        }
    }

    fun revokeDevice() {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.revokeDevice()) {
                is OperationOutcome.Success -> setBanner(res.message, isError = false)
                is OperationOutcome.Failure -> setBanner(res.message, isError = true)
            }
            busyFlow.value = false
        }
    }

    fun sendHeartbeatNow() {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.sendHeartbeat()) {
                is OperationOutcome.Success -> setBanner("${res.message} Pending jobs: ${res.data}", false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            telemetryFlow.value = repository.refreshTelemetry()
            busyFlow.value = false
        }
    }

    fun pollJobsNow() {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.pollAndProcessJobs()) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun sendLocalTestSms(recipient: String, body: String, simSubscriptionId: Int?) {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.enqueueLocalTestSms(recipient, body, simSubscriptionId)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun enqueuePendingSmsTask(recipient: String, body: String, simSubscriptionId: Int?) {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.enqueuePendingSmsTask(recipient, body, simSubscriptionId)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun dispatchBatchSms(
        recipientsRaw: String,
        body: String,
        simSubscriptionId: Int?,
        priority: Int = 5,
        dispatchImmediately: Boolean = true
    ) {
        viewModelScope.launch {
            busyFlow.value = true
            when (
                val res = repository.enqueueBatchSmsTasks(
                    recipientsRaw = recipientsRaw,
                    body = body,
                    simSubscriptionId = simSubscriptionId,
                    priority = priority,
                    dispatchImmediately = dispatchImmediately
                )
            ) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun retrySmsJob(jobOrLogId: String) {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.retrySmsJob(jobOrLogId)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun retryAllFailedJobs() {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.retryAllFailedJobs()) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun dispatchQueuedJobNow(jobId: String) {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.dispatchQueuedJobNow(jobId)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun prioritizeQueuedJob(jobId: String) {
        viewModelScope.launch {
            when (val res = repository.prioritizeQueuedJob(jobId)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
        }
    }

    fun cancelQueuedJob(jobId: String) {
        viewModelScope.launch {
            when (val res = repository.cancelQueuedJob(jobId)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
        }
    }

    fun clearPendingBatchQueue() {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.clearPendingBatchQueue()) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun toggleSimEnabled(subId: Int, enabled: Boolean) {
        viewModelScope.launch {
            repository.setSimEnabled(subId, enabled)
        }
    }

    fun updateSimLimit(subId: Int, limit: Int) {
        viewModelScope.launch {
            repository.setSimLimit(subId, limit)
        }
    }

    fun setPreferredSim(subId: Int) {
        viewModelScope.launch {
            repository.setPreferredSim(subId)
        }
    }

    fun saveManualSimNumber(subId: Int, rawPhone: String) {
        viewModelScope.launch {
            when (val res = repository.saveManualSimNumber(subId, rawPhone)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
        }
    }

    fun toggleLocalHttpServer(enabled: Boolean, port: Int) {
        viewModelScope.launch {
            when (val res = repository.toggleLocalHttpServer(enabled, port)) {
                is OperationOutcome.Success -> {
                    revealedLocalKeyFlow.value = res.data
                    localIpsFlow.value = LocalHttpGatewayServer.discoverLocalIpv4Addresses()
                    setBanner(res.message, false)
                }
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
        }
    }

    fun rotateLocalApiKey() {
        viewModelScope.launch {
            when (val res = repository.rotateLocalHttpApiKey()) {
                is OperationOutcome.Success -> {
                    revealedLocalKeyFlow.value = res.data
                    setBanner(res.message, false)
                }
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
        }
    }

    fun toggleRevealLocalApiKey() {
        viewModelScope.launch {
            if (revealedLocalKeyFlow.value != null) {
                revealedLocalKeyFlow.value = null
            } else {
                revealedLocalKeyFlow.value = repository.getDecryptedLocalApiKey()
            }
        }
    }

    fun addWebhookEndpoint(
        label: String,
        url: String,
        secret: String,
        eventsCsv: String = WebhookEventTypes.ALL.joinToString(",")
    ) {
        viewModelScope.launch {
            when (val res = repository.addWebhookEndpoint(label, url, secret, eventsCsv)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
        }
    }

    fun updateWebhookEndpointEvents(endpoint: WebhookEndpointEntity, eventsCsv: String) {
        viewModelScope.launch {
            repository.updateWebhookEndpointEvents(endpoint, eventsCsv)
            setBanner("Webhook event subscriptions updated.", false)
        }
    }

    fun toggleWebhookEndpoint(id: String, enabled: Boolean) {
        viewModelScope.launch {
            repository.toggleWebhookEndpoint(id, enabled)
        }
    }

    fun deleteWebhookEndpoint(id: String) {
        viewModelScope.launch {
            repository.deleteWebhookEndpoint(id)
            setBanner("Webhook removed.", false)
        }
    }

    fun testWebhookEndpoint(endpoint: WebhookEndpointEntity) {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.testWebhookEndpoint(endpoint)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun saveMqttConfig(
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
    ) {
        viewModelScope.launch {
            busyFlow.value = true
            when (
                val res = repository.saveMqttConfig(
                    enabled = enabled,
                    host = host,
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
            ) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun testMqttPublish() {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.testMqttPublish()) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun pushSimTelemetryNow() {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.pushSimTelemetryNow()) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun saveE2eeConfig(enabled: Boolean, passphrase: String?) {
        viewModelScope.launch {
            when (val res = repository.saveE2eeConfig(enabled, passphrase)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
        }
    }

    fun saveServerSettings(
        baseUrl: String,
        deviceName: String,
        pollIntervalSec: Int,
        heartbeatIntervalSec: Int,
        maxPerMinute: Int,
        maxPerHour: Int,
        forwardInbound: Boolean
    ) {
        val clean = baseUrl.trim().trimEnd('/')
        if (!clean.startsWith("https://")) {
            setBanner("Server URL must start with https://", isError = true)
            return
        }
        viewModelScope.launch {
            repository.prefsStore.updateServerSettings(
                baseUrl = clean,
                deviceName = deviceName,
                pollIntervalSec = pollIntervalSec,
                heartbeatIntervalSec = heartbeatIntervalSec,
                maxPerMinute = maxPerMinute,
                maxPerHour = maxPerHour,
                forwardInbound = forwardInbound
            )
            setBanner("Gateway configuration saved.", isError = false)
        }
    }

    fun savePublicApiKey(apiKey: String) {
        viewModelScope.launch {
            repository.prefsStore.savePublicApiKey(apiKey)
            setBanner(
                if (apiKey.isBlank()) "ALO API key cleared." else "ALO API key encrypted and stored.",
                isError = false
            )
        }
    }

    fun saveBackendAuthConfig(
        serverBaseUrl: String,
        authHeaderScheme: AuthHeaderScheme,
        authEndpointPath: String,
        primaryApiKey: String?,
        secondaryApiKey: String?
    ) {
        viewModelScope.launch {
            busyFlow.value = true
            when (
                val res = repository.saveBackendAuthConfig(
                    serverBaseUrl = serverBaseUrl,
                    authHeaderScheme = authHeaderScheme,
                    authEndpointPath = authEndpointPath,
                    primaryApiKey = primaryApiKey,
                    secondaryApiKey = secondaryApiKey
                )
            ) {
                is OperationOutcome.Success -> {
                    revealedApiAuthTokensFlow.value = null
                    setBanner(res.message, isError = false)
                }
                is OperationOutcome.Failure -> setBanner(res.message, isError = true)
            }
            busyFlow.value = false
        }
    }

    fun claimPlatformPairingSession(pairingToken: String, serverUrl: String, deviceName: String) {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.claimPlatformPairingSession(pairingToken, serverUrl, deviceName)) {
                is OperationOutcome.Success -> setBanner(res.message, isError = false)
                is OperationOutcome.Failure -> setBanner(res.message, isError = true)
            }
            busyFlow.value = false
        }
    }

    fun saveBackendEndpointConfig(
        serverBaseUrl: String,
        platformMode: BackendPlatformMode,
        healthEndpointPath: String,
        pairingClaimPath: String,
        enrollmentPath: String,
        clearCredentialsOnOriginChange: Boolean
    ) {
        viewModelScope.launch {
            busyFlow.value = true
            when (
                val res = repository.saveBackendEndpointConfig(
                    serverBaseUrl = serverBaseUrl,
                    platformMode = platformMode,
                    healthEndpointPath = healthEndpointPath,
                    pairingClaimPath = pairingClaimPath,
                    enrollmentPath = enrollmentPath,
                    clearCredentialsOnOriginChange = clearCredentialsOnOriginChange
                )
            ) {
                is OperationOutcome.Success -> {
                    revealedApiAuthTokensFlow.value = null
                    setBanner(res.message, isError = false)
                }
                is OperationOutcome.Failure -> setBanner(res.message, isError = true)
            }
            busyFlow.value = false
        }
    }

    fun probeBackendEndpoint(serverBaseUrl: String, healthPath: String) {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.probeBackendEndpoint(serverBaseUrl, healthPath)) {
                is OperationOutcome.Success -> setBanner(res.message, isError = false)
                is OperationOutcome.Failure -> setBanner(res.message, isError = true)
            }
            busyFlow.value = false
        }
    }

    fun generateBackendApiToken() {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.generateAndSaveBackendApiToken()) {
                is OperationOutcome.Success -> {
                    val secondary = repository.getDecryptedApiAuthTokens().second
                    revealedApiAuthTokensFlow.value = res.data to secondary
                    setBanner(res.message, isError = false)
                }
                is OperationOutcome.Failure -> setBanner(res.message, isError = true)
            }
            busyFlow.value = false
        }
    }

    fun toggleRevealApiAuthTokens() {
        viewModelScope.launch {
            if (revealedApiAuthTokensFlow.value != null) {
                revealedApiAuthTokensFlow.value = null
            } else {
                val pair = repository.getDecryptedApiAuthTokens()
                if (pair.first.isBlank() && pair.second.isBlank()) {
                    setBanner("No backend API keys saved yet.", isError = true)
                } else {
                    revealedApiAuthTokensFlow.value = pair
                }
            }
        }
    }

    fun verifyBackendApiAuth() {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.verifyBackendApiAuth()) {
                is OperationOutcome.Success -> setBanner(res.message, isError = false)
                is OperationOutcome.Failure -> setBanner(res.message, isError = true)
            }
            busyFlow.value = false
        }
    }

    fun clearAllApiAuthTokens() {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.clearAllApiAuthTokens()) {
                is OperationOutcome.Success -> {
                    revealedApiAuthTokensFlow.value = null
                    setBanner(res.message, isError = false)
                }
                is OperationOutcome.Failure -> setBanner(res.message, isError = true)
            }
            busyFlow.value = false
        }
    }

    fun checkPublicHealth() {
        viewModelScope.launch {
            apiConsoleFlow.update { it.copy(isLoading = true) }
            when (val res = repository.checkPublicHubHealth()) {
                is OperationOutcome.Success -> apiConsoleFlow.update {
                    it.copy(
                        isLoading = false,
                        healthResult = res.data,
                        lastOutputMessage = "Health OK (${res.data.status ?: "healthy"})",
                        lastOutputSuccess = true
                    )
                }
                is OperationOutcome.Failure -> apiConsoleFlow.update {
                    it.copy(isLoading = false, lastOutputMessage = res.message, lastOutputSuccess = false)
                }
            }
        }
    }

    fun fetchPublicUsage() {
        viewModelScope.launch {
            apiConsoleFlow.update { it.copy(isLoading = true) }
            when (val res = repository.fetchPublicUsage()) {
                is OperationOutcome.Success -> apiConsoleFlow.update {
                    it.copy(
                        isLoading = false,
                        usageResult = res.data,
                        lastOutputMessage = "Usage metrics loaded.",
                        lastOutputSuccess = true
                    )
                }
                is OperationOutcome.Failure -> apiConsoleFlow.update {
                    it.copy(isLoading = false, lastOutputMessage = res.message, lastOutputSuccess = false)
                }
            }
        }
    }

    fun sendPublicApiSms(to: String, message: String) {
        viewModelScope.launch {
            apiConsoleFlow.update { it.copy(isLoading = true) }
            when (val res = repository.dispatchPublicApiSms(to, message)) {
                is OperationOutcome.Success -> apiConsoleFlow.update {
                    it.copy(
                        isLoading = false,
                        lastOutputMessage = "SMS queued • id=${res.data.messageId ?: "ok"} • ${res.data.status ?: "accepted"}",
                        lastOutputSuccess = true
                    )
                }
                is OperationOutcome.Failure -> apiConsoleFlow.update {
                    it.copy(isLoading = false, lastOutputMessage = res.message, lastOutputSuccess = false)
                }
            }
        }
    }

    fun sendPublicApiEmail(to: String, subject: String, text: String) {
        viewModelScope.launch {
            apiConsoleFlow.update { it.copy(isLoading = true) }
            when (val res = repository.dispatchPublicApiEmail(to, subject, text)) {
                is OperationOutcome.Success -> apiConsoleFlow.update {
                    it.copy(
                        isLoading = false,
                        lastOutputMessage = "Email accepted • id=${res.data.messageId ?: "ok"} • ${res.data.status ?: "accepted"}",
                        lastOutputSuccess = true
                    )
                }
                is OperationOutcome.Failure -> apiConsoleFlow.update {
                    it.copy(isLoading = false, lastOutputMessage = res.message, lastOutputSuccess = false)
                }
            }
        }
    }

    fun sendPublicApiOtp(recipient: String, channel: String) {
        viewModelScope.launch {
            apiConsoleFlow.update { it.copy(isLoading = true) }
            when (val res = repository.sendPublicApiOtp(recipient, channel)) {
                is OperationOutcome.Success -> apiConsoleFlow.update {
                    it.copy(isLoading = false, lastOutputMessage = res.message, lastOutputSuccess = true)
                }
                is OperationOutcome.Failure -> apiConsoleFlow.update {
                    it.copy(isLoading = false, lastOutputMessage = res.message, lastOutputSuccess = false)
                }
            }
        }
    }

    fun verifyPublicApiOtp(recipient: String, code: String) {
        viewModelScope.launch {
            apiConsoleFlow.update { it.copy(isLoading = true) }
            when (val res = repository.verifyPublicApiOtp(recipient, code)) {
                is OperationOutcome.Success -> apiConsoleFlow.update {
                    it.copy(
                        isLoading = false,
                        lastOutputMessage = res.message,
                        lastOutputSuccess = res.data.verified == true
                    )
                }
                is OperationOutcome.Failure -> apiConsoleFlow.update {
                    it.copy(isLoading = false, lastOutputMessage = res.message, lastOutputSuccess = false)
                }
            }
        }
    }

    fun addSenderChannel(
        companyCode: String,
        label: String,
        channelType: String,
        addressOrPhone: String,
        simSubId: Int?,
        whatsappBridgeUrl: String,
        smtpHost: String,
        smtpPort: Int,
        smtpUsername: String,
        smtpPassword: String
    ) {
        viewModelScope.launch {
            busyFlow.value = true
            when (
                val res = repository.addSenderChannel(
                    companyCode = companyCode,
                    label = label,
                    channelType = channelType,
                    addressOrPhone = addressOrPhone,
                    simSubscriptionId = simSubId,
                    whatsappBridgeUrl = whatsappBridgeUrl,
                    smtpHost = smtpHost,
                    smtpPort = smtpPort,
                    smtpUsername = smtpUsername,
                    smtpPassword = smtpPassword
                )
            ) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun toggleSenderChannel(id: String, active: Boolean) {
        viewModelScope.launch {
            repository.toggleSenderChannel(id, active)
        }
    }

    fun deleteSenderChannel(id: String) {
        viewModelScope.launch {
            repository.deleteSenderChannel(id)
            setBanner("Sender line removed.", false)
        }
    }

    fun dispatchFreeStudentOtp(companyCode: String, phone: String, email: String, preferWhatsApp: Boolean) {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.dispatchFreeStudentOtp(companyCode, phone, email, preferWhatsApp)) {
                is OperationOutcome.Success -> {
                    lastOtpResultFlow.value = res.data
                    setBanner(res.message, false)
                }
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun verifyFreeStudentOtp(companyCode: String, recipient: String, code: String) {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.verifyStudentOtp(companyCode, recipient, code)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun runAloReAnalysis(companyCode: String, sourceUrl: String, useConnectedAi: Boolean) {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.runAloReAnalysis(companyCode, sourceUrl, useConnectedAi)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun deleteAloReBlueprint(id: String) {
        viewModelScope.launch {
            repository.deleteAloReBlueprint(id)
            setBanner("Blueprint removed.", false)
        }
    }

    fun addAiGateway(
        companyCode: String,
        name: String,
        gatewayType: String,
        endpointUrl: String,
        modelId: String,
        apiKey: String
    ) {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.addAiGateway(companyCode, name, gatewayType, endpointUrl, modelId, apiKey)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun toggleAiGateway(id: String, active: Boolean) {
        viewModelScope.launch {
            repository.toggleAiGateway(id, active)
        }
    }

    fun probeAiGateway(id: String) {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.probeAiGateway(id)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun deleteAiGateway(id: String) {
        viewModelScope.launch {
            repository.deleteAiGateway(id)
            setBanner("AI gateway removed.", false)
        }
    }

    fun runAiCodingPrompt(gatewayId: String, companyCode: String, prompt: String) {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = repository.runAiCodingPrompt(gatewayId, companyCode, prompt)) {
                is OperationOutcome.Success -> {
                    lastAiOutputFlow.value = res.data.content to true
                    setBanner(res.message, false)
                }
                is OperationOutcome.Failure -> {
                    lastAiOutputFlow.value = res.message to false
                    setBanner(res.message, true)
                }
            }
            busyFlow.value = false
        }
    }

    private fun setBanner(message: String, isError: Boolean) {
        bannerFlow.value = message to isError
    }

    class Factory(private val repository: GatewayRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return GatewayViewModel(repository) as T
        }
    }
}
