package com.example

import android.app.Application
import android.content.Context
import com.example.gateway.data.local.AloGatewayDatabase
import com.example.gateway.data.remote.AloNetworkClient
import com.example.gateway.data.repository.GatewayRepository
import com.example.gateway.security.GatewayPreferencesStore
import com.example.gateway.security.KeystoreCryptoManager
import com.example.gateway.server.LocalHttpGatewayServer
import com.example.gateway.sms.PermissionManager
import com.example.gateway.sms.SmsDispatcher
import com.example.gateway.sms.SmsPermissionChecker
import com.example.gateway.telemetry.DeviceTelemetryCollector
import com.example.gateway.telemetry.SimInfoManager
import com.example.gateway.telemetry.SystemHealthMonitor
import com.example.gateway.webhook.MqttTelemetryClient
import com.example.gateway.webhook.WebhookDispatcher

import com.example.gateway.alore.AloReEngine
import com.example.gateway.alore.FreeAiGatewayClient
import com.example.gateway.otp.ZeroCostOtpRouter
import com.example.gateway.server.ControlCenterHttpHandler
import com.example.gateway.calling.data.CallingRepository
import com.example.gateway.calling.webrtc.AloAudioRouter
import com.example.gateway.calling.webrtc.AloSignalingSocketClient
import com.example.gateway.calling.webrtc.AloWebRtcClient
import com.example.gateway.security.StartupRecoveryGate
import com.example.gateway.security.StartupRecoveryState
import com.example.gateway.security.StartupRecoveryStatus
import com.example.gateway.security.runStartupRecoverySteps
import com.example.gateway.update.AppUpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class AppContainer(context: Context) {
    /**
     * Opened only when asynchronous startup recovery finishes. Dispatch paths
     * (GatewayRepository / SmsDispatcher) await this so recovery reliably precedes
     * the first send without ever blocking Application.onCreate.
     */
    val startupRecoveryGate: StartupRecoveryGate = StartupRecoveryGate()
    val database: AloGatewayDatabase = AloGatewayDatabase.getInstance(context)
    val crypto: KeystoreCryptoManager = KeystoreCryptoManager()
    val prefsStore: GatewayPreferencesStore = GatewayPreferencesStore(context, crypto)
    val networkClient: AloNetworkClient = AloNetworkClient()
    val permissionManager: PermissionManager = PermissionManager(context)
    val smsPermissionChecker: SmsPermissionChecker = permissionManager
    val simInfoManager: SimInfoManager = SimInfoManager(context, permissionManager)
    val telemetryCollector: DeviceTelemetryCollector =
        DeviceTelemetryCollector(context, database.simConfigDao(), permissionManager, simInfoManager)
    val smsDispatcher: SmsDispatcher = SmsDispatcher(
        context = context,
        smsJobDao = database.smsJobDao(),
        simConfigDao = database.simConfigDao(),
        auditLogDao = database.auditLogDao(),
        prefsStore = prefsStore,
        smsLogDao = database.smsLogDao(),
        smsSegmentDao = database.smsSegmentDao(),
        permissionChecker = smsPermissionChecker,
        startupRecoveryGate = startupRecoveryGate
    )
    val zeroCostOtpRouter: ZeroCostOtpRouter = ZeroCostOtpRouter(
        database = database,
        crypto = crypto,
        smsDispatcher = smsDispatcher,
        httpClient = networkClient.newExternalClient()
    )
    val freeAiGatewayClient: FreeAiGatewayClient = FreeAiGatewayClient(networkClient.newExternalClient())
    val aloReEngine: AloReEngine = AloReEngine(networkClient.newExternalClient())
    val controlCenterHttpHandler: ControlCenterHttpHandler = ControlCenterHttpHandler(
        database = database,
        prefsStore = prefsStore,
        crypto = crypto,
        aloReEngine = aloReEngine,
        freeAiClient = freeAiGatewayClient
    )
    val systemHealthMonitor: SystemHealthMonitor = SystemHealthMonitor(context)
    val mqttTelemetryClient: MqttTelemetryClient = MqttTelemetryClient()
    val webhookDispatcher: WebhookDispatcher = WebhookDispatcher(
        webhookDao = database.webhookDao(),
        crypto = crypto
    )
    val localHttpServer: LocalHttpGatewayServer = LocalHttpGatewayServer(
        database = database,
        prefsStore = prefsStore,
        crypto = crypto,
        telemetryCollector = telemetryCollector,
        smsDispatcher = smsDispatcher,
        zeroCostOtpRouter = zeroCostOtpRouter,
        controlCenterHandler = controlCenterHttpHandler
    )
    val repository: GatewayRepository = GatewayRepository(
        database = database,
        networkClient = networkClient,
        prefsStore = prefsStore,
        crypto = crypto,
        telemetryCollector = telemetryCollector,
        smsDispatcher = smsDispatcher,
        webhookDispatcher = webhookDispatcher,
        localHttpServer = localHttpServer,
        zeroCostOtpRouter = zeroCostOtpRouter,
        aloReEngine = aloReEngine,
        freeAiGatewayClient = freeAiGatewayClient,
        mqttTelemetryClient = mqttTelemetryClient,
        systemHealthMonitor = systemHealthMonitor,
        startupRecoveryGate = startupRecoveryGate
    )
    val webRtcClient: AloWebRtcClient = AloWebRtcClient(context)
    val signalingClient: AloSignalingSocketClient = AloSignalingSocketClient(networkClient.newExternalClient())
    val audioRouter: AloAudioRouter = AloAudioRouter(context)
    val callingRepository: CallingRepository = CallingRepository(
        database = database,
        networkClient = networkClient,
        prefsStore = prefsStore,
        crypto = crypto,
        webRtcClient = webRtcClient,
        signalingClient = signalingClient,
        audioRouter = audioRouter
    )
    val appUpdateManager: AppUpdateManager = AppUpdateManager(context.applicationContext)
}

class AloGatewayApp : Application() {
    lateinit var container: AppContainer
        private set

    private val recoveryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val recoveryStarted = AtomicBoolean(false)

    private val _startupRecoveryState = MutableStateFlow(StartupRecoveryState())

    /** Observable startup-recovery state; remains diagnosable if recovery fails. */
    val startupRecoveryState: StateFlow<StartupRecoveryState> = _startupRecoveryState.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        startStartupRecovery()
    }

    /**
     * Asynchronous, fail-soft startup recovery. Each cleanup step is independent:
     * a step that times out or throws is retried once, recorded in
     * [startupRecoveryState], and never blocks the remaining steps — so a corrupt
     * table or failing Keystore cannot turn into an app-wide crash loop. The
     * dispatch gate opens in `finally`, after which normal operation proceeds with
     * whatever recovery succeeded (uncertain SMS submissions are marked UNKNOWN by
     * their step and are never silently resent or discarded).
     */
    private fun startStartupRecovery() {
        if (!recoveryStarted.compareAndSet(false, true)) return
        _startupRecoveryState.value = StartupRecoveryState(StartupRecoveryStatus.RUNNING)
        recoveryScope.launch {
            val steps: List<Pair<String, suspend () -> Unit>> = listOf(
                "purgeLegacyPlaintextCredentials" to {
                    container.prefsStore.purgeLegacyPlaintextCredentials()
                },
                "purgeBoundProjectPlaintextKeys" to {
                    container.database.boundProjectDao().purgeLegacyPlaintextKeys()
                },
                "purgeSenderChannelPlaintextKeys" to {
                    container.database.senderChannelDao().purgeLegacyPlaintextKeys()
                },
                "purgeAiGatewayPlaintextKeys" to {
                    container.database.aiGatewayDao().purgeLegacyPlaintextKeys()
                },
                "purgeWebhookPlaintextKeys" to {
                    container.database.webhookDao().purgeLegacyPlaintextKeys()
                },
                "markInterruptedSubmissionsUnknown" to {
                    container.database.smsJobDao().markInterruptedSubmissionsUnknown()
                }
            )
            try {
                val failed = runStartupRecoverySteps(
                    steps = steps,
                    onStepFailed = { step, attempt, error ->
                        // Redacted: step name + exception type only, never messages
                        // that could contain credential material.
                        android.util.Log.w(
                            TAG,
                            "startup recovery step '$step' attempt $attempt failed (${error.javaClass.simpleName})"
                        )
                    }
                )
                _startupRecoveryState.value = StartupRecoveryState(
                    status = if (failed.isEmpty()) {
                        StartupRecoveryStatus.COMPLETED
                    } else {
                        StartupRecoveryStatus.COMPLETED_WITH_FAILURES
                    },
                    failedSteps = failed
                )
                // Best-effort audit; skipped silently if the DB itself is the problem.
                try {
                    container.database.auditLogDao().insert(
                        com.example.gateway.data.local.AuditLogEntity(
                            category = "STARTUP",
                            severity = if (failed.isEmpty()) {
                                com.example.gateway.data.local.AuditSeverity.INFO.name
                            } else {
                                com.example.gateway.data.local.AuditSeverity.WARN.name
                            },
                            title = "Startup recovery finished",
                            detail = if (failed.isEmpty()) {
                                "All recovery steps completed."
                            } else {
                                "Failed steps: ${failed.joinToString(", ")}"
                            }
                        )
                    )
                } catch (_: Exception) {
                    android.util.Log.w(TAG, "startup recovery audit insert skipped")
                }
            } finally {
                container.startupRecoveryGate.complete()
            }
        }
    }

    private companion object {
        const val TAG = "ALOStartup"
    }
}
