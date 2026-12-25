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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

class AppContainer(context: Context) {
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
        permissionChecker = smsPermissionChecker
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
        systemHealthMonitor = systemHealthMonitor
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
}

class AloGatewayApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Complete recovery before any service, receiver or UI may dispatch a new job.
        runBlocking(Dispatchers.IO) {
            container.prefsStore.purgeLegacyPlaintextCredentials()
            container.database.boundProjectDao().purgeLegacyPlaintextKeys()
            container.database.senderChannelDao().purgeLegacyPlaintextKeys()
            container.database.aiGatewayDao().purgeLegacyPlaintextKeys()
            container.database.webhookDao().purgeLegacyPlaintextKeys()
            container.database.smsJobDao().markInterruptedSubmissionsUnknown()
        }
    }
}
