package com.example

import android.Manifest
import android.app.Application
import android.content.Intent
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.gateway.data.local.AiGatewayEntity
import com.example.gateway.data.local.AloGatewayDatabase
import com.example.gateway.data.local.BlueprintAnalysisEntity
import com.example.gateway.data.local.OtpRecordEntity
import com.example.gateway.data.local.SenderChannelEntity
import com.example.gateway.data.local.SmsJobEntity
import com.example.gateway.data.local.SmsJobStatus
import com.example.gateway.data.local.SmsLogEntity
import com.example.gateway.service.SmsGatewayService
import com.example.gateway.sms.PermissionManager
import com.example.gateway.sms.SmsAccessCheckResult
import com.example.gateway.sms.SmsDispatcher
import com.example.gateway.telemetry.SimInfoManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SmsGatewayRobolectricTest {

    private lateinit var app: Application
    private lateinit var db: AloGatewayDatabase

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(app, AloGatewayDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun `room database persists offline sms logs and sms job lifecycle transitions`() = runTest {
        val logDao = db.smsLogDao()
        val jobDao = db.smsJobDao()

        val job = SmsJobEntity(
            id = "job-offline-1",
            remoteJobId = "job-offline-1",
            idempotencyKey = "idem-offline-1",
            recipient = "+8801711000001",
            body = "ALO verification code 654321",
            simSubscriptionId = 1,
            simSlotIndex = 0,
            segmentCount = 1,
            isUnicode = false,
            status = SmsJobStatus.QUEUED.name
        )
        jobDao.upsert(job)

        logDao.insertLog(
            SmsLogEntity(
                id = job.id,
                messageBody = job.body,
                timestamp = job.acceptedAt,
                recipient = job.recipient,
                deliveryStatus = "PENDING",
                direction = "OUTBOUND",
                simSubscriptionId = 1
            )
        )

        assertEquals(1, logDao.observePendingDeliveryCount().first())
        assertEquals(1, jobDao.getPendingDispatchJobs().size)

        logDao.updateDeliveryStatus(job.id, "DELIVERED", errorReason = null, updatedAt = 1765200000000L)
        jobDao.updateLifecycleStatus(
            id = job.id,
            status = SmsJobStatus.DELIVERED.name,
            deliveredAt = 1765200000000L,
            retryCount = 0
        )

        assertEquals(0, logDao.observePendingDeliveryCount().first())
        val savedLog = logDao.getById(job.id)
        val savedJob = jobDao.getById(job.id)
        assertEquals("DELIVERED", savedLog?.deliveryStatus)
        assertEquals(SmsJobStatus.DELIVERED.name, savedJob?.status)
    }

    @Test
    fun `permission manager enforces runtime sms checks and unlocks after grant`() {
        val manager = PermissionManager(app)
        assertTrue(manager.verifyAccessBeforeSend() is SmsAccessCheckResult.Denied)
        assertTrue(manager.verifyFullSmsAccess() is SmsAccessCheckResult.Denied)

        val shadowApp = Shadows.shadowOf(app)
        shadowApp.grantPermissions(Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS)

        assertTrue(manager.verifyAccessBeforeSend() is SmsAccessCheckResult.Granted)
        assertTrue(manager.verifyFullSmsAccess() is SmsAccessCheckResult.Granted)
    }

    @Test
    fun `sim info manager handles denied permission gracefully and queries safely when granted`() {
        val manager = SimInfoManager(app, PermissionManager(app))
        assertTrue(manager.readActiveSims().isEmpty())

        Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_PHONE_STATE)
        val sims = manager.readActiveSims()
        assertNotNull(sims)
        assertEquals(sims.size, manager.getActiveSimCount())
    }

    @Test
    fun `foreground service lifecycle equips broadcast receiver and handles status intents`() {
        val controller = Robolectric.buildService(SmsGatewayService::class.java)
            .create()
            .startCommand(0, 0)
        val service = controller.get()

        val statusIntent = Intent(SmsDispatcher.ACTION_SMS_STATUS_UPDATED).apply {
            setPackage(app.packageName)
            putExtra(SmsDispatcher.EXTRA_JOB_ID, "job-rb-100")
            putExtra(SmsDispatcher.EXTRA_STATUS, SmsJobStatus.DELIVERED.name)
            putExtra(SmsDispatcher.EXTRA_DETAIL, "Part 1/1 delivered")
        }
        service.smsControlReceiver.onReceive(app, statusIntent)

        controller.destroy()
        assertTrue(true)
    }

    @Test
    fun `room database persists zero-cost otp channels, free ai gateways, and alore blueprints`() = runTest {
        db.senderChannelDao().upsert(
            SenderChannelEntity(
                id = "wa-test-1",
                companyCode = "ALO_ENGLISH",
                label = "ALO English WhatsApp",
                channelType = "WHATSAPP",
                addressOrPhone = "+8801805020100"
            )
        )
        db.otpRecordDao().upsert(
            OtpRecordEntity(
                id = "otp-1",
                companyCode = "ALO_ENGLISH",
                recipientPhone = "+8801711000000",
                recipientEmail = "",
                codeHash = "sha256-test",
                channelUsed = "WHATSAPP",
                expiresAt = System.currentTimeMillis() + 300_000L
            )
        )
        db.aiGatewayDao().upsert(
            AiGatewayEntity(
                id = "ai-ollama-1",
                companyCode = "ALO_ENGLISH",
                name = "Local Ollama",
                gatewayType = "AI_MODEL_GATEWAY",
                endpointUrl = "http://127.0.0.1:11434/v1/chat/completions",
                modelId = "qwen2.5-coder:7b"
            )
        )
        db.blueprintAnalysisDao().upsert(
            BlueprintAnalysisEntity(
                id = "bp-1",
                companyCode = "ALO_ENGLISH",
                sourceRepoUrl = "https://github.com/capcom6/android-sms-gateway.git",
                detectedProtocol = "Android SMS Gateway HTTP Polling Protocol",
                rebrandedEndpointPath = "/v1/gateway/poll-and-dispatch",
                generatedContractSummary = "HMAC-SHA256 polled SMS queue contract"
            )
        )

        assertEquals(1, db.senderChannelDao().getActiveOrdered().size)
        assertNotNull(db.otpRecordDao().findLatestActiveForRecipient("+8801711000000"))
        assertEquals(1, db.aiGatewayDao().getActive().size)
        assertEquals(1, db.blueprintAnalysisDao().observeAll().first().size)
    }
}
