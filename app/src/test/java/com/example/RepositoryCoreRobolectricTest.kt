package com.example

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.gateway.alore.AloReEngine
import com.example.gateway.alore.FreeAiGatewayClient
import com.example.gateway.calling.data.CallingRepository
import com.example.gateway.calling.domain.AloCallingEngine
import com.example.gateway.calling.webrtc.AloAudioRouter
import com.example.gateway.calling.webrtc.AloSignalingSocketClient
import com.example.gateway.calling.webrtc.AloWebRtcClient
import com.example.gateway.data.local.AloGatewayDatabase
import com.example.gateway.data.local.SmsJobStatus
import com.example.gateway.data.remote.AloNetworkClient
import com.example.gateway.data.repository.GatewayRepository
import com.example.gateway.data.repository.OperationOutcome
import com.example.gateway.otp.ZeroCostOtpRouter
import com.example.gateway.security.GatewayPreferencesStore
import com.example.gateway.security.KeystoreCryptoManager
import com.example.gateway.server.ControlCenterHttpHandler
import com.example.gateway.server.LocalHttpGatewayServer
import com.example.gateway.sms.PermissionManager
import com.example.gateway.sms.SmsDispatcher
import com.example.gateway.telemetry.DeviceTelemetryCollector
import com.example.gateway.telemetry.SimInfoManager
import com.example.gateway.webhook.WebhookDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.spec.SecretKeySpec

/**
 * First direct tests for the two repository cores (previously zero coverage):
 * enqueue validation/normalization, batch dedup, AI-gateway URL policy, and
 * calling-project binding URL policy — all against an in-memory Room database.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RepositoryCoreRobolectricTest {
    private lateinit var db: AloGatewayDatabase
    private lateinit var repository: GatewayRepository
    private lateinit var callingRepository: CallingRepository

    @Before fun setup() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(context, AloGatewayDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val crypto = KeystoreCryptoManager { SecretKeySpec(ByteArray(32) { 3 }, "AES") }
        val prefs = GatewayPreferencesStore(context, crypto)
        val permissions = PermissionManager(context)
        val simInfo = SimInfoManager(context, permissions)
        val telemetry = DeviceTelemetryCollector(context, db.simConfigDao(), permissions, simInfo)
        val dispatcher = SmsDispatcher(
            context = context,
            smsJobDao = db.smsJobDao(),
            simConfigDao = db.simConfigDao(),
            auditLogDao = db.auditLogDao(),
            prefsStore = prefs,
            smsLogDao = db.smsLogDao(),
            smsSegmentDao = db.smsSegmentDao(),
            permissionChecker = permissions
        )
        val webhook = WebhookDispatcher(db.webhookDao(), crypto)
        val external = OkHttpClient()
        val otp = ZeroCostOtpRouter(db, crypto, dispatcher, external)
        val handler = ControlCenterHttpHandler(db, prefs, crypto, AloReEngine(external), FreeAiGatewayClient(external))
        val localServer = LocalHttpGatewayServer(db, prefs, crypto, telemetry, dispatcher, otp, handler)
        repository = GatewayRepository(
            database = db,
            networkClient = AloNetworkClient(),
            prefsStore = prefs,
            crypto = crypto,
            telemetryCollector = telemetry,
            smsDispatcher = dispatcher,
            webhookDispatcher = webhook,
            localHttpServer = localServer,
            zeroCostOtpRouter = otp,
            aloReEngine = AloReEngine(external),
            freeAiGatewayClient = FreeAiGatewayClient(external)
        )
        callingRepository = CallingRepository(
            database = db,
            networkClient = AloNetworkClient(),
            prefsStore = prefs,
            crypto = crypto,
            webRtcClient = AloWebRtcClient(context),
            signalingClient = AloSignalingSocketClient(external),
            audioRouter = AloAudioRouter(context)
        )
    }

    @After fun tearDown() { db.close() }

    @Test fun `enqueue rejects invalid recipient and blank body without writing jobs`() = runTest {
        val badPhone = repository.enqueuePendingSmsTask("not-a-number", "hello", null)
        assertTrue(badPhone is OperationOutcome.Failure)
        val blankBody = repository.enqueuePendingSmsTask("+8801711000101", "  ", null)
        assertTrue(blankBody is OperationOutcome.Failure)
        assertEquals(0, db.smsJobDao().observeQueueDepth().first())
    }

    @Test fun `enqueue valid task normalizes recipient and queues it`() = runTest {
        val result = repository.enqueuePendingSmsTask("+880 1711-000101", "Your code is 123456", null)
        assertTrue(result is OperationOutcome.Success)
        val job = (result as OperationOutcome.Success).data
        assertEquals("+8801711000101", job.recipient)
        assertEquals(SmsJobStatus.QUEUED.name, job.status)
        assertEquals(1, db.smsJobDao().observeQueueDepth().first())
    }

    @Test fun `batch enqueue deduplicates recipients and skips invalid tokens`() = runTest {
        val result = repository.enqueueBatchSmsTasks(
            recipientsRaw = "+8801711000101, +8801711000101\nbad-token\n+8801811000202",
            body = "Batch hello",
            simSubscriptionId = null,
            dispatchImmediately = false
        )
        assertTrue(result is OperationOutcome.Success)
        val created = (result as OperationOutcome.Success).data
        assertEquals(2, created.size)
        assertEquals(2, db.smsJobDao().observeQueueDepth().first())
        assertTrue(result.message.contains("invalid skipped"))
    }

    @Test fun `ai gateway requires https or debug lan literal and rejects lookalikes`() = runTest {
        val lookalike = repository.addAiGateway(
            companyCode = "ALL", name = "Evil", gatewayType = "AI_MODEL_GATEWAY",
            endpointUrl = "http://192.168.evil.example:11434", modelId = "m1", apiKey = "sk-test"
        )
        assertTrue(lookalike is OperationOutcome.Failure)

        val withCreds = repository.addAiGateway(
            companyCode = "ALL", name = "Creds", gatewayType = "AI_MODEL_GATEWAY",
            endpointUrl = "https://user:pass@api.example.com/v1", modelId = "m1", apiKey = "sk-test"
        )
        assertTrue(withCreds is OperationOutcome.Failure)

        val https = repository.addAiGateway(
            companyCode = "ALL", name = "Groq", gatewayType = "AI_MODEL_GATEWAY",
            endpointUrl = "https://api.example.com/openai/v1", modelId = "llama-test", apiKey = "sk-test"
        )
        assertTrue(https is OperationOutcome.Success)
        assertEquals(1, db.aiGatewayDao().observeAll().first().size)
    }

    @Test fun `calling project binding rejects lookalike http host and accepts https`() = runTest {
        val rejected = callingRepository.bindInternalProject(
            name = "Evil", productCode = "ALO_TEST", baseUrl = "http://192.168.evil.example/api",
            webhookUrl = "", senderPhoneLabel = "", senderEmailAddress = "", smtpHostLabel = "",
            assignedSimSubId = null, branchScope = "ALL", allowedChannelsCsv = "SMS",
            allowPrivateLanHttp = true
        )
        assertTrue(rejected is OperationOutcome.Failure)

        val accepted = callingRepository.bindInternalProject(
            name = "Good", productCode = "ALO_TEST", baseUrl = "https://crm.example.com/api",
            webhookUrl = "", senderPhoneLabel = "", senderEmailAddress = "", smtpHostLabel = "",
            assignedSimSubId = null, branchScope = "ALL", allowedChannelsCsv = "SMS",
            allowPrivateLanHttp = true
        )
        assertTrue(accepted is OperationOutcome.Success)
        val (entity, rawKey) = (accepted as OperationOutcome.Success).data
        assertTrue(rawKey.startsWith("alo_prj_"))
        assertTrue(entity.encryptedApiKey != rawKey)
        // The generic URL policy and the repository gate agree on this host.
        assertTrue(AloCallingEngine.isAllowedProjectUrl("https://crm.example.com/api", false))
    }
}
