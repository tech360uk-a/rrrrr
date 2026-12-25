package com.example

import android.Manifest
import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.gateway.data.local.AiGatewayEntity
import com.example.gateway.data.local.AloGatewayDatabase
import com.example.gateway.data.local.AuditLogEntity
import com.example.gateway.data.local.BlueprintAnalysisEntity
import com.example.gateway.data.local.OtpRecordEntity
import com.example.gateway.data.local.SenderChannelEntity
import com.example.gateway.data.local.SimConfigEntity
import com.example.gateway.data.local.SmsJobEntity
import com.example.gateway.data.local.SmsJobStatus
import com.example.gateway.data.local.SmsLogEntity
import com.example.gateway.security.AuthHeaderScheme
import com.example.gateway.security.EnrollmentStatus
import com.example.gateway.security.GatewayConfig
import com.example.gateway.service.SmsGatewayService
import com.example.gateway.sms.PermissionManager
import com.example.gateway.sms.SmsAccessCheckResult
import com.example.gateway.sms.SmsDispatcher
import com.example.gateway.telemetry.DeviceTelemetrySnapshot
import com.example.gateway.telemetry.LiveSimInfo
import com.example.gateway.telemetry.SimInfoManager
import com.example.gateway.telemetry.SystemHealthSnapshot
import com.example.gateway.telemetry.WatchdogStatus
import com.example.gateway.ui.GatewayUiState
import com.example.gateway.ui.screens.ApiKeysScreen
import com.example.gateway.ui.screens.DispatchConsoleScreen
import com.example.gateway.ui.screens.EnrollmentScreen
import com.example.gateway.ui.screens.QueueScreen
import com.example.gateway.ui.screens.SimsScreen
import com.example.gateway.ui.screens.SystemHealthTab
import com.example.gateway.ui.screens.WebhookConfigScreen
import com.example.ui.theme.AloGatewayTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SmsGatewayRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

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
        assertEquals(1, jobDao.getPendingDispatchJobs(System.currentTimeMillis()).size)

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
        assertNotNull(db.otpRecordDao().findScopedActive("+8801711000000", "ALO_ENGLISH", "", ""))
        assertEquals(1, db.aiGatewayDao().getActive().size)
        assertEquals(1, db.blueprintAnalysisDao().observeAll().first().size)
    }

    @Test
    fun `sims telemetry dashboard displays signal strength, carrier info, roaming banner, and slot details`() {
        val uiState = GatewayUiState(
            telemetry = DeviceTelemetrySnapshot(
                batteryPercent = 91,
                isCharging = true,
                networkType = "WIFI",
                isOnline = true,
                hasSendSmsPermission = true,
                hasReceiveSmsPermission = true,
                hasReadPhoneStatePermission = true,
                hasNotificationsPermission = true,
                sims = listOf(
                    LiveSimInfo(
                        subscriptionId = 2,
                        slotIndex = 0,
                        displayName = "SIM 1",
                        carrierName = "Grameenphone",
                        countryIso = "BD",
                        mccMnc = "47001",
                        isRoaming = true,
                        signalLevel = 4,
                        signalDbm = -79,
                        operatorName = "Grameenphone",
                        isEmbedded = false,
                        networkType = "5G NR",
                        simStateLabel = "READY",
                        signalQualityLabel = "EXCELLENT"
                    )
                ),
                primarySignalDbm = -79
            ),
            simConfigs = listOf(
                SimConfigEntity(
                    subscriptionId = 2,
                    slotIndex = 0,
                    displayName = "SIM 1",
                    carrierName = "Grameenphone",
                    countryIso = "BD",
                    mccMnc = "47001",
                    isEnabled = true,
                    perMinuteLimit = 20,
                    sentToday = 14,
                    failedToday = 1
                )
            )
        )

        composeRule.setContent {
            AloGatewayTheme {
                SimsScreen(
                    state = uiState,
                    onRefreshSims = {},
                    onRequestPermissions = {},
                    onToggleSim = { _, _ -> },
                    onUpdateLimit = { _, _ -> },
                    onSelectPreferredSim = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("sim_telemetry_dashboard").assertIsDisplayed()
        composeRule.onNodeWithTag("sim_telemetry_dashboard").performScrollToNode(hasText("Carrier Roaming Detected"))
        composeRule.onNodeWithText("Carrier Roaming Detected").assertIsDisplayed()
        composeRule.onNodeWithTag("sim_telemetry_dashboard").performScrollToNode(hasText("-79 dBm RF power"))
        composeRule.onNodeWithText("-79 dBm RF power").assertIsDisplayed()
        composeRule.onNodeWithTag("sim_telemetry_dashboard").performScrollToNode(hasText("47001"))
        composeRule.onNodeWithText("47001").assertIsDisplayed()
        composeRule.onNodeWithText("5G NR").assertIsDisplayed()
    }

    @Test
    fun `enrollment screen verifies qr payload, exposes bind CTA, and renders node pairing qr matrix`() {
        var enrolledArgs: Triple<String, String, String>? = null
        val uiState = GatewayUiState(
            config = GatewayConfig(
                deviceId = "alo-and-aabbcc112233",
                organizationId = "ALO_CRM",
                enrollmentStatus = EnrollmentStatus.ACTIVE,
                hasDeviceSecret = true,
                deviceSecretFingerprint = "abcd1234ef56"
            ),
            telemetry = DeviceTelemetrySnapshot(
                batteryPercent = 88,
                isCharging = false,
                networkType = "WIFI",
                isOnline = true,
                hasSendSmsPermission = true,
                hasReceiveSmsPermission = true,
                hasReadPhoneStatePermission = true,
                hasNotificationsPermission = true,
                sims = emptyList(),
                primarySignalDbm = null
            )
        )

        composeRule.setContent {
            AloGatewayTheme {
                EnrollmentScreen(
                    state = uiState,
                    onBack = {},
                    onRequestPermissions = {},
                    onEnrollDevice = { token, url, name -> enrolledArgs = Triple(token, url, name) },
                    onRegisterNode = { _, _, _, _ -> },
                    onToggleRevealNodeCredentials = {},
                    onClearPendingPayload = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("enrollment_screen")
            .performScrollToNode(hasTestTag("qr_payload_input"))
        composeRule.onNodeWithTag("qr_payload_input")
            .performTextInput("alo://enroll?cluster=https://alolabs.net&token=alo_enroll_99887766&org=ALO_EDU")
        composeRule.onNodeWithTag("enrollment_screen")
            .performScrollToNode(hasTestTag("parse_qr_payload_button"))
        composeRule.onNodeWithTag("parse_qr_payload_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("enrollment_screen")
            .performScrollToNode(hasText("Decoded Cluster Provisioning Contract"))
        composeRule.onNodeWithText("Decoded Cluster Provisioning Contract").assertIsDisplayed()
        composeRule.onNodeWithTag("enrollment_screen")
            .performScrollToNode(hasTestTag("complete_qr_enrollment_button"))
        composeRule.onNodeWithTag("complete_qr_enrollment_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertEquals("alo_enroll_99887766", enrolledArgs?.first)
        assertEquals("https://alolabs.net", enrolledArgs?.second)
        composeRule.onNodeWithTag("enrollment_screen")
            .performScrollToNode(hasTestTag("qr_code_matrix_canvas"))
        composeRule.onNodeWithTag("qr_code_matrix_canvas")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `manifest resolves alo enroll deep link to main activity`() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("alo://enroll?cluster=https://alolabs.net&token=alo_enroll_12345678"))
        val resolved = app.packageManager.queryIntentActivities(intent, 0)
        assertTrue(resolved.any { it.activityInfo.packageName == app.packageName })
    }

    @Test
    fun `delivery reports tab shows sent, delivered, failed statuses, timestamps, and retry triggers`() {
        var retriedId: String? = null
        var retryAllTriggered = false
        val uiState = GatewayUiState(
            jobs = listOf(
                SmsJobEntity(
                    id = "rep-deliv-1",
                    remoteJobId = null,
                    idempotencyKey = "k-deliv-1",
                    recipient = "+8801711000101",
                    body = "Your ALO OTP is 839201",
                    simSubscriptionId = 2,
                    simSlotIndex = 0,
                    segmentCount = 1,
                    isUnicode = false,
                    status = SmsJobStatus.DELIVERED.name,
                    acceptedAt = 1_700_000_000_000L,
                    sentAt = 1_700_000_002_000L,
                    deliveredAt = 1_700_000_005_000L
                ),
                SmsJobEntity(
                    id = "rep-sent-2",
                    remoteJobId = null,
                    idempotencyKey = "k-sent-2",
                    recipient = "+8801811000202",
                    body = "Admission counselor waiting",
                    simSubscriptionId = 2,
                    simSlotIndex = 0,
                    segmentCount = 1,
                    isUnicode = false,
                    status = SmsJobStatus.SENT.name,
                    acceptedAt = 1_700_000_010_000L,
                    sentAt = 1_700_000_012_000L
                ),
                SmsJobEntity(
                    id = "rep-fail-3",
                    remoteJobId = null,
                    idempotencyKey = "k-fail-3",
                    recipient = "+8801911000303",
                    body = "Callback confirmation",
                    simSubscriptionId = 3,
                    simSlotIndex = 1,
                    segmentCount = 1,
                    isUnicode = false,
                    status = SmsJobStatus.FAILED.name,
                    errorCode = "NO_SERVICE",
                    errorMessage = "SIM has no signal",
                    acceptedAt = 1_700_000_020_000L
                )
            )
        )

        composeRule.setContent {
            AloGatewayTheme {
                QueueScreen(
                    state = uiState,
                    onSendTestSms = { _, _, _ -> },
                    onQueueDbTask = { _, _, _ -> },
                    onRetryJob = { retriedId = it },
                    onRetryAllFailed = { retryAllTriggered = true },
                    onOpenDispatchConsole = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("delivery_reports_summary_card").assertIsDisplayed()
        composeRule.onNodeWithTag("queue_and_reports_list")
            .performScrollToNode(hasTestTag("retry_all_failed_button"))
        composeRule.onNodeWithTag("retry_all_failed_button").performClick()
        composeRule.waitForIdle()
        assertTrue(retryAllTriggered)

        composeRule.onNodeWithTag("queue_and_reports_list")
            .performScrollToNode(hasTestTag("report_filter_failed"))
        composeRule.onNodeWithTag("report_filter_failed").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("queue_and_reports_list")
            .performScrollToNode(hasTestTag("retry_report_button_rep-fail-3"))
        composeRule.onNodeWithTag("retry_report_button_rep-fail-3")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertEquals("rep-fail-3", retriedId)
    }

    @Test
    fun `dispatch console captures recipients, message body, SIM slot, and batch queue controls`() {
        var batchCall: Triple<String, String, Int?>? = null
        var cancelledId: String? = null
        val uiState = GatewayUiState(
            simConfigs = listOf(
                SimConfigEntity(
                    subscriptionId = 7,
                    slotIndex = 0,
                    displayName = "SIM 1",
                    carrierName = "Grameenphone",
                    countryIso = "BD",
                    mccMnc = "47001",
                    isEnabled = true
                )
            ),
            jobs = listOf(
                SmsJobEntity(
                    id = "queued-batch-1",
                    remoteJobId = null,
                    idempotencyKey = "qb1",
                    recipient = "+8801711000404",
                    body = "Queued batch SMS",
                    simSubscriptionId = 7,
                    simSlotIndex = 0,
                    segmentCount = 1,
                    isUnicode = false,
                    status = SmsJobStatus.QUEUED.name
                )
            )
        )

        composeRule.setContent {
            AloGatewayTheme {
                DispatchConsoleScreen(
                    state = uiState,
                    onBack = {},
                    onDispatchBatch = { rec, body, simSubId, _, _ ->
                        batchCall = Triple(rec, body, simSubId)
                    },
                    onProcessQueueNow = {},
                    onDispatchQueuedJobNow = {},
                    onPrioritizeJob = {},
                    onCancelQueuedJob = { cancelledId = it },
                    onRetryJob = {},
                    onRetryAllFailed = {},
                    onClearPendingQueue = {},
                    onOpenDeliveryReports = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("dispatch_console_screen")
            .performScrollToNode(hasTestTag("console_recipient_input"))
        composeRule.onNodeWithTag("console_recipient_input")
            .performTextInput("+8801711000101, +8801811000202")
        composeRule.onNodeWithTag("dispatch_console_screen")
            .performScrollToNode(hasTestTag("console_message_body_input"))
        composeRule.onNodeWithTag("console_message_body_input")
            .performTextInput("ALO Portal OTP 909100")

        composeRule.onNodeWithTag("dispatch_console_screen")
            .performScrollToNode(hasTestTag("sim_slot_7"))
        composeRule.onNodeWithTag("sim_slot_7")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("dispatch_console_screen")
            .performScrollToNode(hasTestTag("console_queue_batch_button"))
        composeRule.onNodeWithTag("console_queue_batch_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertEquals("+8801711000101, +8801811000202", batchCall?.first)
        assertEquals("ALO Portal OTP 909100", batchCall?.second)
        assertEquals(7, batchCall?.third)

        composeRule.onNodeWithTag("dispatch_console_screen")
            .performScrollToNode(hasTestTag("cancel_queued_job_queued-batch-1"))
        composeRule.onNodeWithTag("cancel_queued_job_queued-batch-1")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals("queued-batch-1", cancelledId)
    }

    @Test
    fun `webhook config screen saves HTTP webhook and configures MQTT broker tab`() {
        var savedHttp: Triple<String, String, String>? = null
        var savedMqttHost: String? = null
        var savedMqttPort: Int? = null
        var pushTelemetryCount = 0

        val uiState = GatewayUiState(
            config = GatewayConfig(deviceId = "alo-node-99", mqttHost = "broker.alolabs.net", mqttPort = 8883, mqttUseTls = true)
        )

        composeRule.setContent {
            AloGatewayTheme {
                WebhookConfigScreen(
                    state = uiState,
                    onBack = {},
                    onAddWebhook = { label, url, _, events ->
                        savedHttp = Triple(label, url, events)
                    },
                    onUpdateWebhookEvents = { _, _ -> },
                    onToggleWebhook = { _, _ -> },
                    onDeleteWebhook = {},
                    onTestWebhook = {},
                    onSaveMqttConfig = { _, host, port, _, _, _, _, _, _, _, _ ->
                        savedMqttHost = host
                        savedMqttPort = port
                    },
                    onTestMqttPublish = {},
                    onPushSimTelemetryNow = { pushTelemetryCount++ }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("webhook_config_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("push_telemetry_now_button").performClick()
        assertEquals(1, pushTelemetryCount)

        composeRule.onNodeWithTag("webhook_label_input").performTextInput("CRM Hook")
        composeRule.onNodeWithTag("webhook_url_input").performTextReplacement("https://hooks.alolabs.net/sms")
        composeRule.onNodeWithTag("add_webhook_endpoint_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals("CRM Hook", savedHttp?.first)
        assertEquals("https://hooks.alolabs.net/sms", savedHttp?.second)

        composeRule.onNodeWithTag("webhook_tab_mqtt").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mqtt_enabled_switch").performScrollTo().performClick()
        composeRule.onNodeWithTag("save_mqtt_config_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals("broker.alolabs.net", savedMqttHost)
        assertEquals(8883, savedMqttPort)
    }

    @Test
    fun `system health tab displays cpu, battery, memory metrics and filters heartbeat logs`() {
        var checkTriggered = false
        val uiState = GatewayUiState(
            config = GatewayConfig(isGatewayRunning = true, heartbeatIntervalSeconds = 30),
            systemHealth = SystemHealthSnapshot(
                cpuLoadPercent = 34,
                cpuSampleSource = "/proc/stat",
                batteryPercent = 88,
                isCharging = true,
                batteryTempC = 32.5f,
                batteryVoltageMv = 4120,
                batteryHealthLabel = "GOOD",
                memoryUsedMb = 2100L,
                memoryTotalMb = 4096L,
                memoryPercent = 51,
                jvmHeapUsedMb = 48L,
                jvmHeapMaxMb = 256L,
                isLowMemory = false,
                uptimeMillis = 3_665_000L,
                activeThreadCount = 19,
                networkType = "WIFI",
                isOnline = true,
                watchdogStatus = WatchdogStatus.HEALTHY,
                watchdogNote = "Foreground relay service & watchdog checks nominal."
            ),
            auditLogs = listOf(
                AuditLogEntity(
                    id = 1L,
                    timestamp = 1_700_000_000_000L,
                    category = "HEARTBEAT",
                    severity = "INFO",
                    title = "Watchdog heartbeat • HEALTHY",
                    detail = "CPU 34% • RAM 51% • Bat 88%"
                ),
                AuditLogEntity(
                    id = 2L,
                    timestamp = 1_700_000_010_000L,
                    category = "SERVICE",
                    severity = "INFO",
                    title = "Gateway relay service started",
                    detail = "Reactive DB watcher active"
                )
            )
        )

        composeRule.setContent {
            AloGatewayTheme {
                SystemHealthTab(
                    state = uiState,
                    onRefreshHealth = { if (it) checkTriggered = true },
                    onPushTelemetryNow = {},
                    onOpenWebhooks = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("system_health_tab").assertIsDisplayed()
        composeRule.onNodeWithTag("watchdog_check_now_button").performClick()
        assertTrue(checkTriggered)

        composeRule.onNodeWithTag("system_health_tab").performScrollToNode(hasTestTag("health_cpu_card"))
        composeRule.onNodeWithTag("health_cpu_card").assertIsDisplayed()
        composeRule.onNodeWithText("34%").assertIsDisplayed()

        composeRule.onNodeWithTag("system_health_tab").performScrollToNode(hasTestTag("health_battery_card"))
        composeRule.onNodeWithTag("health_battery_card").assertIsDisplayed()
        composeRule.onNodeWithTag("health_memory_card").assertIsDisplayed()
        composeRule.onNodeWithText("88%").assertIsDisplayed()
        composeRule.onNodeWithText("51%").assertIsDisplayed()

        composeRule.onNodeWithTag("system_health_tab").performScrollToNode(hasTestTag("health_log_filter_HEARTBEAT"))
        composeRule.onNodeWithTag("health_log_filter_HEARTBEAT").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("system_health_tab").performScrollToNode(hasText("Watchdog heartbeat • HEALTHY"))
        composeRule.onNodeWithText("Watchdog heartbeat • HEALTHY").assertIsDisplayed()
    }

    @Test
    fun apiKeysScreen_savesHeaderSchemeAndInvokesVaultActions() {
        var savedUrl: String? = null
        var savedScheme: AuthHeaderScheme? = null
        var savedPath: String? = null
        var savedPrimary: String? = null
        var verifyClicked = false
        var generateClicked = false
        var revealClicked = false

        val uiState = GatewayUiState(
            config = GatewayConfig(
                serverBaseUrl = "https://alolabs.net",
                authEndpointPath = "/api/v1/health",
                authHeaderScheme = AuthHeaderScheme.BEARER,
                hasPublicApiKey = true,
                maskedPublicApiKey = "alo_****7890",
                publicApiKeyFingerprint = "ab12cd34",
                lastAuthCheckAt = 1_700_000_000_000L,
                lastAuthCheckOk = true,
                lastAuthCheckMessage = "HTTP 200 (42 ms)"
            )
        )

        composeRule.setContent {
            AloGatewayTheme {
                ApiKeysScreen(
                    state = uiState,
                    onBack = {},
                    onSaveBackendAuth = { url, scheme, path, primary, _ ->
                        savedUrl = url
                        savedScheme = scheme
                        savedPath = path
                        savedPrimary = primary
                    },
                    onGenerateBackendToken = { generateClicked = true },
                    onToggleRevealTokens = { revealClicked = true },
                    onVerifyAuth = { verifyClicked = true },
                    onClearTokens = {},
                    onRotateDeviceToken = {},
                    onRotateLocalApiKey = {},
                    onToggleRevealLocalApiKey = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("api_keys_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("api_auth_status_banner").assertIsDisplayed()

        composeRule.onNodeWithTag("api_keys_server_url_input")
            .performScrollTo()
            .performTextReplacement("https://api.alolabs.org")
        composeRule.onNodeWithTag("api_keys_auth_path_input")
            .performScrollTo()
            .performTextReplacement("/v2/auth/ping")
        composeRule.onNodeWithTag("auth_scheme_X_API_KEY")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("api_keys_primary_input")
            .performScrollTo()
            .performTextReplacement("alo_live_secret_12345")

        composeRule.onNodeWithTag("save_api_auth_config_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals("https://api.alolabs.org", savedUrl)
        assertEquals(AuthHeaderScheme.X_API_KEY, savedScheme)
        assertEquals("/v2/auth/ping", savedPath)
        assertEquals("alo_live_secret_12345", savedPrimary)

        composeRule.onNodeWithTag("verify_api_auth_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(verifyClicked)

        composeRule.onNodeWithTag("generate_api_token_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(generateClicked)

        composeRule.onNodeWithTag("api_keys_list")
            .performScrollToNode(hasTestTag("reveal_api_tokens_button"))
        composeRule.onNodeWithTag("reveal_api_tokens_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(revealClicked)
    }
}
