package com.example

import com.example.gateway.alore.AloReEngine
import com.example.gateway.alore.FreeAiGatewayClient
import com.example.gateway.calling.domain.AloCallingEngine
import com.example.gateway.calling.domain.CallGovernancePolicy
import com.example.gateway.calling.domain.CallType
import com.example.gateway.calling.domain.CallingRole
import com.example.gateway.calling.domain.CounselorDirectoryItem
import com.example.gateway.calling.domain.CounselorPresence
import com.example.gateway.calling.domain.NetworkQuality
import com.example.gateway.calling.domain.PoolNumberRole
import com.example.gateway.calling.domain.RoutingDecision
import com.example.gateway.calling.domain.SlaStage
import com.example.gateway.calling.domain.StudentCallContext
import com.example.gateway.calling.domain.TurnIceServerConfig
import com.example.gateway.calling.domain.WhatsAppPoolNumber
import java.io.File
import java.security.MessageDigest
import com.example.gateway.data.local.SenderChannelEntity
import com.example.gateway.data.local.SmsJobEntity
import com.example.gateway.data.local.SmsJobStatus
import com.example.gateway.data.local.SmsLogEntity
import com.example.gateway.otp.EmailSyntaxVerifier
import com.example.gateway.otp.FreeSmtpClient
import com.example.gateway.otp.ZeroCostOtpRouter
import com.example.gateway.security.AuthHeaderScheme
import com.example.gateway.security.E2eeCipher
import com.example.gateway.security.GatewayConfig
import com.example.gateway.security.KeystoreCryptoManager
import com.example.gateway.security.PairingProtocolMode
import com.example.gateway.security.SlidingWindowRateLimiter
import com.example.gateway.security.runStartupRecoverySteps
import com.example.gateway.security.QrCodeEncoder
import com.example.gateway.security.QrParseResult
import com.example.gateway.security.QrProvisioningManager
import com.example.gateway.server.ControlCenterWebHtml
import com.example.gateway.sms.InboundSmsClassification
import com.example.gateway.sms.PermissionManager
import com.example.gateway.sms.SMSBroadcastReceiver
import com.example.gateway.sms.SmsAccessCheckResult
import com.example.gateway.sms.SmsSegmentCalculator
import com.example.gateway.telemetry.SimInfoManager
import com.example.gateway.telemetry.SystemHealthMonitor
import com.example.gateway.telemetry.WatchdogStatus
import com.example.gateway.ui.screens.buildDeliveryReportItems
import com.example.gateway.webhook.MqttTelemetryClient
import com.example.gateway.webhook.MqttTopicBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import java.nio.charset.StandardCharsets
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Base64 as JavaBase64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class GatewayCoreUnitTest {

    @Test
    fun `segment calculator counts gsm7 and unicode segments accurately`() {
        val gsmSingle = SmsSegmentCalculator.analyze("Hello ALO Labs")
        assertEquals(1, gsmSingle.segmentCount)
        assertFalse(gsmSingle.isUnicode)

        val gsmMulti = SmsSegmentCalculator.analyze("A".repeat(161))
        assertEquals(2, gsmMulti.segmentCount)
        assertFalse(gsmMulti.isUnicode)

        val unicodeMsg = SmsSegmentCalculator.analyze("ALO OTP: \u0986\u09B2\u09CB")
        assertTrue(unicodeMsg.isUnicode)
        assertEquals(1, unicodeMsg.segmentCount)
    }

    @Test
    fun `phone validator enforces E164 format and normalizes whitespace`() {
        assertTrue(SmsSegmentCalculator.isValidPhoneNumber(" +880 1711-000000 "))
        assertEquals("+8801711000000", SmsSegmentCalculator.normalizePhoneNumber(" +880 1711-000000 "))
        assertFalse(SmsSegmentCalculator.isValidPhoneNumber("123"))
        assertFalse(SmsSegmentCalculator.isValidPhoneNumber("abc"))
    }

    @Test
    fun `crypto manager produces deterministic hmac and masks secrets`() {
        val crypto = KeystoreCryptoManager()
        val sig1 = crypto.computeHmacSha256("secret-key", "dev-1:1000:heartbeat")
        val sig2 = crypto.computeHmacSha256("secret-key", "dev-1:1000:heartbeat")
        assertEquals(64, sig1.length)
        assertEquals(sig1, sig2)
        assertEquals("alo_••••9999", crypto.maskCredential("alo_live_123456_9999"))
    }

    @Test
    fun `sms lifecycle separates sent and delivered statuses`() {
        assertNotEquals(SmsJobStatus.ACCEPTED, SmsJobStatus.SUBMITTED)
        assertNotEquals(SmsJobStatus.SUBMITTED, SmsJobStatus.SENT)
        assertNotEquals(SmsJobStatus.SENT, SmsJobStatus.DELIVERED)
        assertEquals(SmsJobStatus.RATE_LIMITED, SmsJobStatus.fromString("rate_limited"))
    }

    @Test
    fun `sms broadcast receiver prepares multipart body, opt-out classification, and deterministic id`() {
        val prepared = SMSBroadcastReceiver.prepareMessage(
            rawSender = "+1 (555) 123-4567",
            bodyParts = listOf("ST", "OP"),
            simSubscriptionId = 2,
            simSlotIndex = 0,
            serviceCenterAddress = "+15550000000",
            receivedAt = 1700000000000L
        )
        assertEquals("+15551234567", prepared.normalizedSender)
        assertEquals("STOP", prepared.body)
        assertEquals(InboundSmsClassification.OPT_OUT, prepared.classification)
        assertEquals(1, prepared.segmentCount)
        assertTrue(prepared.messageId.startsWith("in-"))

        val duplicate = SMSBroadcastReceiver.prepareMessage(
            rawSender = "+15551234567",
            bodyParts = listOf("STOP"),
            simSubscriptionId = 2,
            simSlotIndex = 0,
            serviceCenterAddress = "+15550000000",
            receivedAt = 1700000000000L
        )
        assertEquals(prepared.messageId, duplicate.messageId)
    }

    @Test
    fun `e2ee cipher encrypts and decrypts payloads and rejects wrong passphrase`() {
        val secret = "Your ALO verification code is 482910"
        val encrypted = E2eeCipher.encrypt(secret, "super-strong-passphrase")
        assertTrue(E2eeCipher.isEncryptedPayload(encrypted))
        assertNotEquals(secret, encrypted)

        val decrypted = E2eeCipher.decrypt(encrypted, "super-strong-passphrase")
        assertTrue(decrypted.isSuccess)
        assertEquals(secret, decrypted.getOrNull())

        val wrong = E2eeCipher.decrypt(encrypted, "wrong-passphrase")
        assertTrue(wrong.isFailure)
    }

    @Test
    fun `student id validation and server-driven whatsapp pool routing match ALO rules`() {
        assertTrue(AloCallingEngine.isValidStudentId("AE-20230000"))
        assertFalse(AloCallingEngine.isValidStudentId("AE-1234"))
        assertFalse(AloCallingEngine.isValidStudentId("STU-20230000"))

        // Default client pool must stay empty (server-delivered configuration only).
        assertTrue(AloCallingEngine.defaultWhatsAppPool().isEmpty())

        val syntheticPool = listOf(
            WhatsAppPoolNumber("+8801900000001", "01900000001", PoolNumberRole.MAIN_BRAND, "Main Brand Test", "HQ"),
            WhatsAppPoolNumber("+8801900000002", "01900000002", PoolNumberRole.COO_URGENT_24_7, "Urgent Test Line", "HQ"),
            WhatsAppPoolNumber("+8801900000003", "01900000003", PoolNumberRole.EMPLOYEE_POOL, "Branch Test Line", "DHK-MAIN")
        )
        val urgent = AloCallingEngine.selectOutboundPoolNumber(syntheticPool, "DHK-MAIN", isUrgentAfterHours = true)
        assertEquals("01900000002", urgent?.localNumber)

        val branchLine = AloCallingEngine.selectOutboundPoolNumber(syntheticPool, "DHK-MAIN", isUrgentAfterHours = false)
        assertEquals("01900000003", branchLine?.localNumber)
    }

    @Test
    fun `dhaka working hours and SLA escalation enforce friday closure and human resolution`() {
        val dhakaZone = ZoneId.of("Asia/Dhaka")
        val sundayOpen = ZonedDateTime.of(2026, 12, 6, 11, 30, 0, 0, dhakaZone).toInstant().toEpochMilli()
        val fridayClosed = ZonedDateTime.of(2026, 12, 4, 11, 30, 0, 0, dhakaZone).toInstant().toEpochMilli()

        assertTrue(AloCallingEngine.isWithinDhakaWorkingHours(sundayOpen))
        assertFalse(AloCallingEngine.isWithinDhakaWorkingHours(fridayClosed))

        assertEquals(
            SlaStage.NORMAL,
            AloCallingEngine.evaluateHumanSlaStage(sundayOpen, sundayOpen + 29 * 60_000L, humanResponded = false, isWithinWorkingHours = true)
        )
        assertEquals(
            SlaStage.MANAGER_ESCALATED,
            AloCallingEngine.evaluateHumanSlaStage(sundayOpen, sundayOpen + 30 * 60_000L, humanResponded = false, isWithinWorkingHours = true)
        )
        assertEquals(
            SlaStage.CEO_ESCALATED,
            AloCallingEngine.evaluateHumanSlaStage(sundayOpen, sundayOpen + 50 * 60_000L, humanResponded = false, isWithinWorkingHours = true)
        )
        assertEquals(
            SlaStage.GLOBAL_ALARM,
            AloCallingEngine.evaluateHumanSlaStage(sundayOpen, sundayOpen + 60 * 60_000L, humanResponded = false, isWithinWorkingHours = true)
        )
        assertEquals(
            SlaStage.NORMAL,
            AloCallingEngine.evaluateHumanSlaStage(sundayOpen, sundayOpen + 65 * 60_000L, humanResponded = true, isWithinWorkingHours = true)
        )
    }

    @Test
    fun `call routing prioritizes assigned counselor then branch then central overflow`() {
        val dhakaZone = ZoneId.of("Asia/Dhaka")
        val openMs = ZonedDateTime.of(2026, 12, 6, 14, 0, 0, 0, dhakaZone).toInstant().toEpochMilli()
        val student = StudentCallContext(
            studentId = "AE-20230000",
            studentName = "Rahim",
            branchId = "DHK-MAIN",
            assignedCounselorId = "c1",
            leadStatus = "INQUIRY",
            targetCountry = "UK",
            previousCommsSummary = "New inquiry"
        )
        val assigned = CounselorDirectoryItem("c1", "Ayesha", "DHK-MAIN", "Dhaka", CallingRole.COUNSELOR, CounselorPresence.AVAILABLE)
        val sameBranch = CounselorDirectoryItem("c2", "Karim", "DHK-MAIN", "Dhaka", CallingRole.COUNSELOR, CounselorPresence.AVAILABLE)
        val central = CounselorDirectoryItem("c3", "HQ Desk", "HQ", "HQ", CallingRole.COUNSELOR, CounselorPresence.AVAILABLE, isCentralOverflow = true)

        val d1 = AloCallingEngine.routeStudentCall(student, CallType.VIDEO, listOf(central, sameBranch, assigned), CallGovernancePolicy(), openMs)
        assertTrue(d1 is RoutingDecision.Routed && d1.counselor.counselorId == "c1")

        val busyAssigned = assigned.copy(presence = CounselorPresence.IN_CALL)
        val d2 = AloCallingEngine.routeStudentCall(student, CallType.VOICE, listOf(central, sameBranch, busyAssigned), CallGovernancePolicy(), openMs)
        assertTrue(d2 is RoutingDecision.Routed && d2.counselor.counselorId == "c2")

        val blockedVideo = AloCallingEngine.routeStudentCall(student, CallType.VIDEO, listOf(assigned), CallGovernancePolicy(allowVideoCalls = false), openMs)
        assertTrue(blockedVideo is RoutingDecision.Blocked)
    }

    @Test
    fun `branch isolation, OWNER governance, invite expiry, TURN TTL, and private project URL rules hold`() {
        assertTrue(AloCallingEngine.canAccessStudentRecord(CallingRole.COUNSELOR, "DHK-MAIN", "DHK-MAIN"))
        assertFalse(AloCallingEngine.canAccessStudentRecord(CallingRole.COUNSELOR, "DHK-MAIN", "CTG-BR"))
        assertTrue(AloCallingEngine.canAccessStudentRecord(CallingRole.SUPER_ADMIN, "HQ", "CTG-BR"))

        assertFalse(AloCallingEngine.canModifySensitiveGovernance(CallingRole.SUPER_ADMIN))
        assertTrue(AloCallingEngine.canModifySensitiveGovernance(CallingRole.OWNER))

        assertTrue(AloCallingEngine.isInviteValid("call-1", 10_000L, 50_000L, 20_000L, 45, emptySet()))
        assertFalse(AloCallingEngine.isInviteValid("call-1", 10_000L, 50_000L, 20_000L, 45, setOf("call-1")))
        assertFalse(AloCallingEngine.isInviteValid("call-2", 10_000L, 15_000L, 20_000L, 45, emptySet()))

        val validTurn = TurnIceServerConfig(listOf("turns:turn.alolabs.net:5349"), "u1", "temp-cred", expiresAtEpochSec = 2000L)
        val expiredTurn = TurnIceServerConfig(listOf("turns:turn.alolabs.net:5349"), "u1", "temp-cred", expiresAtEpochSec = 1000L)
        assertTrue(AloCallingEngine.hasValidTurnCredentials(validTurn, 1500L))
        assertFalse(AloCallingEngine.hasValidTurnCredentials(expiredTurn, 1500L))

        assertEquals(NetworkQuality.EXCELLENT, AloCallingEngine.classifyNetworkQuality(85, 0.2))
        assertEquals(NetworkQuality.POOR, AloCallingEngine.classifyNetworkQuality(600, 9.0))

        assertTrue(AloCallingEngine.isAllowedProjectUrl("https://alolabs.net", allowPrivateLanHttp = false))
        assertTrue(AloCallingEngine.isAllowedProjectUrl("http://192.168.1.40:8080", allowPrivateLanHttp = true))
        assertFalse(AloCallingEngine.isAllowedProjectUrl("http://public-site.com/api", allowPrivateLanHttp = true))
    }

    @Test
    fun `node registration credentials and status reporting produce distinct hmac signatures`() {
        val crypto = KeystoreCryptoManager()
        val deviceId = "alo-and-9f2c1b0a3e11"
        val apiSecret = "alo_sec_" + "ab".repeat(32)
        val ts = 1765000000000L

        assertTrue(deviceId.startsWith("alo-and-"))
        assertEquals(72, apiSecret.length)
        assertEquals("alo_••••abab", crypto.maskCredential(apiSecret))
        assertEquals(12, crypto.sha256Prefix(apiSecret).length)

        val heartbeatSig = crypto.computeHmacSha256(apiSecret, "$deviceId:$ts:heartbeat")
        val sentStatusSig = crypto.computeHmacSha256(apiSecret, "$deviceId:task-101:SENT:$ts")
        val deliveredStatusSig = crypto.computeHmacSha256(apiSecret, "$deviceId:task-101:DELIVERED:$ts")

        assertEquals(64, heartbeatSig.length)
        assertNotEquals(heartbeatSig, sentStatusSig)
        assertNotEquals(sentStatusSig, deliveredStatusSig)
        assertEquals(
            sentStatusSig,
            crypto.computeHmacSha256(apiSecret, "$deviceId:task-101:SENT:$ts")
        )
    }

    @Test
    fun `zero cost otp router orders private multi-company phone lines by company match and least sent`() {
        val channels = listOf(
            SenderChannelEntity(
                id = "wa-shared-1",
                companyCode = "ALL",
                label = "Shared WA",
                channelType = ZeroCostOtpRouter.TYPE_WHATSAPP,
                addressOrPhone = "+8801805020100",
                priorityOrder = 1,
                isActive = true,
                isPrivateLocked = true,
                sentCount = 10L
            ),
            SenderChannelEntity(
                id = "wa-eng-2",
                companyCode = "ALO_ENGLISH",
                label = "English WA #2",
                channelType = ZeroCostOtpRouter.TYPE_WHATSAPP,
                addressOrPhone = "+8801805020102",
                priorityOrder = 1,
                isActive = true,
                isPrivateLocked = true,
                sentCount = 5L
            ),
            SenderChannelEntity(
                id = "wa-eng-1",
                companyCode = "ALO_ENGLISH",
                label = "English WA #1",
                channelType = ZeroCostOtpRouter.TYPE_WHATSAPP,
                addressOrPhone = "+8801805020103",
                priorityOrder = 1,
                isActive = true,
                isPrivateLocked = true,
                sentCount = 2L
            ),
            SenderChannelEntity(
                id = "wa-public-blocked",
                companyCode = "ALO_ENGLISH",
                label = "Unlocked Should Exclude",
                channelType = ZeroCostOtpRouter.TYPE_WHATSAPP,
                addressOrPhone = "+8801805020199",
                priorityOrder = 1,
                isActive = true,
                isPrivateLocked = false,
                sentCount = 0L
            )
        )

        val ordered = ZeroCostOtpRouter.orderChannelsForCompany(
            channels = channels,
            companyCode = "alo_english",
            channelType = ZeroCostOtpRouter.TYPE_WHATSAPP
        )
        assertEquals(listOf("wa-eng-1", "wa-eng-2", "wa-shared-1"), ordered.map { it.id })

        val otp = ZeroCostOtpRouter.generateNumericOtp(6)
        assertEquals(6, otp.length)
        assertTrue(otp.all { it.isDigit() })
    }

    @Test
    fun `email syntax verifier detects typos and disposable domains, and smtp formats rfc822`() {
        val valid = EmailSyntaxVerifier.inspect("  Student@ALO.edu ")
        assertTrue(valid.isValidSyntax)
        assertFalse(valid.isDisposable)
        assertEquals("student@alo.edu", valid.normalizedEmail)

        val typo = EmailSyntaxVerifier.inspect("rahim@gmial.com")
        assertTrue(typo.isValidSyntax)
        assertEquals("rahim@gmail.com", typo.suggestedCorrection)

        val disposable = EmailSyntaxVerifier.inspect("test@mailinator.com")
        assertTrue(disposable.isDisposable)

        val msg = FreeSmtpClient.buildRfc822Message(
            fromName = "ALO English",
            fromEmail = "otp@alolabs.net",
            toEmail = "student@alo.edu",
            subject = "Code 482910\r\nInjected: bad",
            body = "Your OTP is 482910\n.hiddenline"
        )
        assertTrue(msg.contains("Subject: Code 482910  Injected: bad"))
        assertTrue(msg.contains("\r\n..hiddenline"))
    }

    @Test
    fun `free ai gateway client normalizes OpenAI-compatible completions and models urls`() {
        assertEquals(
            "http://192.168.1.50:11434/v1/chat/completions",
            FreeAiGatewayClient.resolveChatCompletionsUrl("http://192.168.1.50:11434/")
        )
        assertEquals(
            "https://api.groq.com/openai/v1/chat/completions",
            FreeAiGatewayClient.resolveChatCompletionsUrl("https://api.groq.com/openai/v1")
        )
        assertEquals(
            "https://openrouter.ai/api/v1/chat/completions",
            FreeAiGatewayClient.resolveChatCompletionsUrl("https://openrouter.ai/api/v1/chat/completions")
        )
        assertEquals(
            "http://192.168.1.50:11434/v1/models",
            FreeAiGatewayClient.resolveModelsUrl("http://192.168.1.50:11434")
        )
    }

    @Test
    fun `AloRE Engine maps open-source repos, extracts github slugs, and generates https-portal yaml`() {
        val openSms = AloReEngine.matchCuratedProfile("https://github.com/amjiddader/opensms.git")
        assertTrue(openSms.detectedProtocol.contains("OpenSMS"))
        assertTrue(openSms.rebrandedEndpointPath.contains("/v1/otp/send"))

        val rea = AloReEngine.matchCuratedProfile("https://github.com/morluto/rea.git")
        assertTrue(rea.detectedProtocol.contains("AloRE Engine"))

        assertEquals(
            "capcom6/android-sms-gateway",
            AloReEngine.extractGitHubSlug("https://github.com/capcom6/android-sms-gateway.git")
        )
        assertEquals(
            "SteveLTN/https-portal",
            AloReEngine.extractGitHubSlug("https://github.com/SteveLTN/https-portal.git")
        )

        val yaml = AloReEngine.generateHttpsPortalCompose(
            companyDomain = "https://edu.alolabs.net/path",
            gatewayLanIp = "10.0.0.15",
            gatewayPort = 8080
        )
        assertTrue(yaml.contains("steveltn/https-portal:1"))
        assertTrue(yaml.contains("DOMAINS: 'edu.alolabs.net -> http://10.0.0.15:8080'"))
    }

    @Test
    fun `embedded web control center html enforces user-supplied x-api-key with zero embedded secrets`() {
        val html = ControlCenterWebHtml.buildPage()
        assertTrue(html.contains("ALO Control Center"))
        assertTrue(html.contains("AloRE Engine"))
        assertTrue(html.contains("sessionStorage"))
        assertTrue(html.contains("/v1/control-center/summary"))
        assertTrue(html.contains("/v1/alore/analyze"))
        assertTrue(html.contains("/v1/ai/prompt"))
        assertFalse(html.contains("alo_sec_"))
        assertFalse(html.contains("sk-"))
    }

    @Test
    fun `sms log entity captures offline delivery fields and permissions manager evaluates cellular sms stack`() {
        val log = SmsLogEntity(
            id = "log-1001",
            messageBody = "Your ALO verification code is 918273",
            timestamp = 1765123456000L,
            recipient = "+8801711000000",
            deliveryStatus = "DELIVERED",
            direction = "OUTBOUND"
        )
        assertEquals("+8801711000000", log.recipient)
        assertEquals("DELIVERED", log.deliveryStatus)
        assertEquals(1765123456000L, log.timestamp)
        assertTrue(log.messageBody.contains("918273"))

        val corePerms = PermissionManager.requiredSmsSendReceivePermissions()
        assertEquals(2, corePerms.size)
        assertTrue(corePerms.contains("android.permission.SEND_SMS"))
        assertTrue(corePerms.contains("android.permission.RECEIVE_SMS"))

        val preTiramisuPerms = PermissionManager.requiredGatewayPermissions(sdkInt = 31)
        assertEquals(3, preTiramisuPerms.size)
        assertFalse(preTiramisuPerms.contains("android.permission.POST_NOTIFICATIONS"))

        val tiramisuPerms = PermissionManager.requiredGatewayPermissions(sdkInt = 33)
        assertEquals(4, tiramisuPerms.size)
        assertTrue(tiramisuPerms.contains("android.permission.POST_NOTIFICATIONS"))

        val partial = PermissionManager.evaluatePermissionState(
            sendSmsGranted = true,
            receiveSmsGranted = false,
            readPhoneStateGranted = true,
            notificationsGranted = false,
            sdkInt = 33
        )
        assertTrue(partial.canSendSms)
        assertFalse(partial.canReceiveSms)
        assertFalse(partial.canSendAndReceiveSms)
        assertFalse(partial.canAccessCellularMessagingStack)
        assertTrue(PermissionManager.formatMissingSummary(partial).contains("RECEIVE_SMS"))
        assertTrue(PermissionManager.verifyBeforeSendFromState(partial) is SmsAccessCheckResult.Granted)
        val fullCheckDenied = PermissionManager.verifyFullSmsFromState(partial)
        assertTrue(fullCheckDenied is SmsAccessCheckResult.Denied)

        val blockedSend = PermissionManager.evaluatePermissionState(
            sendSmsGranted = false,
            receiveSmsGranted = true,
            readPhoneStateGranted = true,
            notificationsGranted = true,
            sdkInt = 33
        )
        val sendCheck = PermissionManager.verifyBeforeSendFromState(blockedSend)
        assertTrue(sendCheck is SmsAccessCheckResult.Denied)
        assertTrue((sendCheck as SmsAccessCheckResult.Denied).missingPermissions.contains("android.permission.SEND_SMS"))

        val full = PermissionManager.evaluatePermissionState(
            sendSmsGranted = true,
            receiveSmsGranted = true,
            readPhoneStateGranted = true,
            notificationsGranted = true,
            sdkInt = 33
        )
        assertTrue(full.canSendAndReceiveSms)
        assertTrue(full.canAccessCellularMessagingStack)
        assertTrue(full.allGatewayPermissionsGranted)
        assertTrue(full.missingPermissions.isEmpty())
        assertTrue(PermissionManager.verifyFullSmsFromState(full) is SmsAccessCheckResult.Granted)
    }

    @Test
    fun `sim info manager classifies signal quality, operator fallback, mcc mnc, and network types`() {
        assertEquals("EXCELLENT", SimInfoManager.classifySignalQuality(4, -75))
        assertEquals("GOOD", SimInfoManager.classifySignalQuality(3, -95))
        assertEquals("FAIR", SimInfoManager.classifySignalQuality(2, -108))
        assertEquals("POOR", SimInfoManager.classifySignalQuality(1, -118))
        assertEquals("NO_SIGNAL", SimInfoManager.classifySignalQuality(0, null))
        assertEquals("WEAK", SimInfoManager.classifySignalQuality(1, null))

        assertEquals("Grameenphone", SimInfoManager.resolveOperatorName(" Grameenphone ", "GP", "GP SIM"))
        assertEquals("Robi", SimInfoManager.resolveOperatorName(" ", "Robi", "Axiata"))
        assertEquals("Banglalink", SimInfoManager.resolveOperatorName(null, "", "Banglalink"))
        assertEquals("Unknown Operator", SimInfoManager.resolveOperatorName(null, null, " "))

        assertEquals("47001", SimInfoManager.formatMccMnc("470", "01"))
        assertEquals("5G NR", SimInfoManager.mapDataNetworkType(android.telephony.TelephonyManager.NETWORK_TYPE_NR))
        assertEquals("4G LTE", SimInfoManager.mapDataNetworkType(android.telephony.TelephonyManager.NETWORK_TYPE_LTE))
        assertEquals("READY", SimInfoManager.mapSimStateLabel(android.telephony.TelephonyManager.SIM_STATE_READY))
        assertEquals("ABSENT", SimInfoManager.mapSimStateLabel(android.telephony.TelephonyManager.SIM_STATE_ABSENT))
    }

    @Test
    fun `qr provisioning manager parses alo uri and json, rejects http urls, and encodes valid qr matrix`() {
        val uriResult = QrProvisioningManager.parseClusterProvisioningPayload(
            "alo://enroll?cluster=https%3A%2F%2Falolabs.net&token=alo_enroll_98765432&org=ALO_ENGLISH&name=Dhaka-Node-01"
        )
        assertTrue(uriResult is QrParseResult.Success)
        val payload = (uriResult as QrParseResult.Success).payload
        assertEquals("https://alolabs.net", payload.clusterUrl)
        assertEquals("alo_enroll_98765432", payload.enrollmentToken)
        assertEquals("ALO_ENGLISH", payload.organizationId)
        assertEquals("Dhaka-Node-01", payload.deviceName)

        val jsonResult = QrProvisioningManager.parseClusterProvisioningPayload(
            """{"clusterUrl":"https://hub.alolabs.net/","enrollmentToken":"alo_tok_12345678","organizationId":"CTG"}"""
        )
        assertTrue(jsonResult is QrParseResult.Success)
        assertEquals("https://hub.alolabs.net", (jsonResult as QrParseResult.Success).payload.clusterUrl)

        val insecure = QrProvisioningManager.parseClusterProvisioningPayload(
            "alo://enroll?cluster=http%3A%2F%2Falolabs.net&token=alo_enroll_98765432"
        )
        assertTrue(insecure is QrParseResult.Error)

        val pairingUri = QrProvisioningManager.buildNodePairingUri(
            deviceId = "alo-and-1234567890ab",
            clusterUrl = "https://alolabs.net/",
            organizationId = "ALO_CRM",
            deviceName = "Pixel Node",
            secretFingerprint = "deadbeef1234"
        )
        assertTrue(pairingUri.startsWith("alo://node?"))
        assertTrue(pairingUri.contains("id=alo-and-1234567890ab"))
        assertFalse(pairingUri.contains("secret="))

        val qr = QrCodeEncoder.encode(pairingUri)
        assertTrue(qr.size >= 21)
        // Top-left 7x7 finder pattern outer ring corners must be dark, center (3,3) must be dark, ring (1,1) light
        assertTrue(qr.get(0, 0))
        assertTrue(qr.get(6, 6))
        assertTrue(qr.get(3, 3))
        assertFalse(qr.get(1, 1))
        // Bottom-left and top-right finder corners
        assertTrue(qr.get(qr.size - 1, 0))
        assertTrue(qr.get(0, qr.size - 1))
    }

    @Test
    fun `batch recipient parser deduplicates numbers and delivery report builder merges job and log lifecycles`() {
        val batch = SmsSegmentCalculator.parseRecipientBatch(
            "+880 1711-000101, +8801811000202\n+8801711000101; bad_number"
        )
        assertEquals(listOf("+8801711000101", "+8801811000202"), batch.validRecipients)
        assertEquals(listOf("bad_number"), batch.invalidTokens)
        assertEquals(1, batch.duplicateCount)

        val jobs = listOf(
            SmsJobEntity(
                id = "job-delivered",
                remoteJobId = null,
                idempotencyKey = "k1",
                recipient = "+8801711000101",
                body = "OTP 112233",
                simSubscriptionId = 2,
                simSlotIndex = 0,
                segmentCount = 1,
                isUnicode = false,
                status = SmsJobStatus.DELIVERED.name,
                acceptedAt = 1_000L,
                submittedAt = 1_100L,
                sentAt = 1_200L,
                deliveredAt = 2_000L
            ),
            SmsJobEntity(
                id = "job-failed",
                remoteJobId = null,
                idempotencyKey = "k2",
                recipient = "+8801811000202",
                body = "Callback notice",
                simSubscriptionId = 3,
                simSlotIndex = 1,
                segmentCount = 1,
                isUnicode = false,
                status = SmsJobStatus.FAILED.name,
                errorCode = "NO_SERVICE",
                errorMessage = "SIM offline",
                acceptedAt = 3_000L
            )
        )
        val logs = listOf(
            SmsLogEntity(
                id = "log-sent-only",
                messageBody = "Sent via offline log",
                timestamp = 4_000L,
                recipient = "+8801911000303",
                deliveryStatus = "SENT",
                direction = "OUTBOUND",
                updatedAt = 4_500L
            ),
            SmsLogEntity(
                id = "inbound-ignored",
                messageBody = "Incoming reply",
                timestamp = 5_000L,
                recipient = "+8801711000999",
                deliveryStatus = "RECEIVED",
                direction = "INBOUND",
                updatedAt = 5_000L
            )
        )

        val reports = buildDeliveryReportItems(jobs, logs)
        assertEquals(3, reports.size)
        assertEquals("log-sent-only", reports[0].id)
        assertEquals(SmsJobStatus.SENT, reports[0].status)
        assertEquals("job-failed", reports[1].id)
        assertTrue(reports[1].canRetry)
        assertEquals("job-delivered", reports[2].id)
        assertFalse(reports[2].canRetry)
        assertEquals(2_000L, reports[2].deliveredAt)
    }

    @Test
    fun `mqtt v311 packet encoder and topic builder generate valid wire frames`() {
        assertEquals("alo/gateway/node-1/telemetry", MqttTopicBuilder.simTelemetryTopic("/alo/gateway/", "node-1"))
        assertEquals("alo/gateway/node-1/delivery", MqttTopicBuilder.deliveryReportTopic("  ", "node-1"))
        assertEquals("corp/sms/node-1/heartbeat", MqttTopicBuilder.heartbeatTopic("corp/sms", "node-1"))

        val connect = MqttTelemetryClient.encodeConnect(
            clientId = "alo-test",
            username = "gw",
            password = "pw",
            keepAliveSeconds = 30
        )
        assertEquals(0x10, connect[0].toInt() and 0xFF) // CONNECT packet type
        // Remaining length byte followed by 0x00, 0x04, 'M','Q','T','T', 0x04 (v3.1.1)
        assertEquals(0x00, connect[2].toInt() and 0xFF)
        assertEquals(0x04, connect[3].toInt() and 0xFF)
        assertEquals('M'.code, connect[4].toInt() and 0xFF)
        assertEquals('Q'.code, connect[5].toInt() and 0xFF)
        assertEquals('T'.code, connect[6].toInt() and 0xFF)
        assertEquals('T'.code, connect[7].toInt() and 0xFF)
        assertEquals(0x04, connect[8].toInt() and 0xFF)
        assertEquals(0xC2, connect[9].toInt() and 0xFF) // username + password + clean session

        val publishQos1 = MqttTelemetryClient.encodePublish(
            topic = "alo/test",
            payload = "{\"ok\":true}".toByteArray(),
            qos = 1,
            retain = false,
            packetId = 7
        )
        assertEquals(0x32, publishQos1[0].toInt() and 0xFF) // PUBLISH with QoS 1
        assertEquals(0xE0, MqttTelemetryClient.encodeDisconnect()[0].toInt() and 0xFF)
        assertEquals(listOf(0x80, 0x01), MqttTelemetryClient.encodeRemainingLength(128).map { it.toInt() and 0xFF })
    }

    @Test
    fun `system health monitor computes cpu delta, memory percent, watchdog status, and uptime`() {
        assertEquals(25, SystemHealthMonitor.computeCpuPercent(idle1 = 700, total1 = 1000, idle2 = 1000, total2 = 1400))
        assertEquals(63, SystemHealthMonitor.computeMemoryPercent(usedMb = 2500, totalMb = 4000))
        assertEquals(0, SystemHealthMonitor.computeMemoryPercent(usedMb = 100, totalMb = 0))

        val healthy = SystemHealthMonitor.classifyWatchdogStatus(
            isGatewayRunning = true,
            lastHeartbeatAt = 95_000L,
            nowMillis = 100_000L,
            heartbeatIntervalSeconds = 30,
            batteryPercent = 82,
            isCharging = true,
            memoryPercent = 54,
            isLowMemory = false,
            isOnline = true
        )
        assertEquals(WatchdogStatus.HEALTHY, healthy.first)

        val warning = SystemHealthMonitor.classifyWatchdogStatus(
            isGatewayRunning = true,
            lastHeartbeatAt = 1_000L,
            nowMillis = 200_000L,
            heartbeatIntervalSeconds = 30,
            batteryPercent = 70,
            isCharging = false,
            memoryPercent = 50,
            isLowMemory = false,
            isOnline = true
        )
        assertEquals(WatchdogStatus.WARNING, warning.first)

        val critical = SystemHealthMonitor.classifyWatchdogStatus(
            isGatewayRunning = true,
            lastHeartbeatAt = 95_000L,
            nowMillis = 100_000L,
            heartbeatIntervalSeconds = 30,
            batteryPercent = 8,
            isCharging = false,
            memoryPercent = 60,
            isLowMemory = false,
            isOnline = true
        )
        assertEquals(WatchdogStatus.CRITICAL, critical.first)

        assertEquals("1d 2h 3m", SystemHealthMonitor.formatUptime((86_400L + 7_200L + 180L) * 1000L))
        assertEquals("4m 15s", SystemHealthMonitor.formatUptime(255_000L))
    }

    @Test
    fun `auth header scheme formats tokens and falls back cleanly for unknown stored values`() {
        assertEquals("Authorization", AuthHeaderScheme.BEARER.headerName)
        assertEquals("Bearer tok_abc123", AuthHeaderScheme.BEARER.formatHeaderValue("tok_abc123"))

        assertEquals("X-API-Key", AuthHeaderScheme.X_API_KEY.headerName)
        assertEquals("tok_abc123", AuthHeaderScheme.X_API_KEY.formatHeaderValue("tok_abc123"))

        assertEquals("X-ALO-Auth-Token", AuthHeaderScheme.X_ALO_AUTH.headerName)
        assertEquals("tok_abc123", AuthHeaderScheme.X_ALO_AUTH.formatHeaderValue("tok_abc123"))

        assertEquals(AuthHeaderScheme.X_API_KEY, AuthHeaderScheme.fromStored("X_API_KEY"))
        assertEquals(AuthHeaderScheme.X_ALO_AUTH, AuthHeaderScheme.fromStored("X_ALO_AUTH"))
        assertEquals(AuthHeaderScheme.BEARER, AuthHeaderScheme.fromStored("UNKNOWN_SCHEME"))
        assertEquals(AuthHeaderScheme.BEARER, AuthHeaderScheme.fromStored(null))
    }

    @Test
    fun `structured url validation rejects lookalike hosts userinfo and public http`() {
        // HTTPS on real hosts is allowed in both modes.
        assertTrue(AloCallingEngine.isAllowedProjectUrl("https://api.example.com/v1", false))
        assertTrue(AloCallingEngine.isAllowedProjectUrl("https://alolabs.net:8443/api", true))
        // Embedded credentials are always rejected.
        assertFalse(AloCallingEngine.isAllowedProjectUrl("https://user:pass@api.example.com/", false))
        assertFalse(AloCallingEngine.isAllowedProjectUrl("http://user@192.168.1.10/", true))
        // Lookalike hostnames that begin with private-looking prefixes are rejected:
        // HTTP-LAN acceptance requires an IP *literal*.
        assertFalse(AloCallingEngine.isAllowedProjectUrl("http://192.168.evil.example/", true))
        assertFalse(AloCallingEngine.isAllowedProjectUrl("http://10.evil.example/", true))
        assertFalse(AloCallingEngine.isAllowedProjectUrl("http://172.16.evil.example/", true))
        assertFalse(AloCallingEngine.isAllowedProjectUrl("http://localhost.evil.example/", true))
        // Genuine private literals and localhost pass only when LAN HTTP is allowed.
        assertTrue(AloCallingEngine.isAllowedProjectUrl("http://192.168.1.40:8080/api", true))
        assertTrue(AloCallingEngine.isAllowedProjectUrl("http://10.0.0.5/", true))
        assertTrue(AloCallingEngine.isAllowedProjectUrl("http://172.20.1.5/", true))
        assertTrue(AloCallingEngine.isAllowedProjectUrl("http://localhost:11434/", true))
        assertFalse(AloCallingEngine.isAllowedProjectUrl("http://192.168.1.40/", false))
        // Public IPs, malformed octets, leading zeros, odd schemes, whitespace.
        assertFalse(AloCallingEngine.isAllowedProjectUrl("http://8.8.8.8/", true))
        assertFalse(AloCallingEngine.isAllowedProjectUrl("http://192.168.1.999/", true))
        assertFalse(AloCallingEngine.isAllowedProjectUrl("http://192.168.001.1/", true))
        assertFalse(AloCallingEngine.isAllowedProjectUrl("ftp://192.168.1.40/", true))
        assertFalse(AloCallingEngine.isAllowedProjectUrl("https://exa mple.com/", false))
        assertFalse(AloCallingEngine.isAllowedProjectUrl("https://", false))
        assertFalse(AloCallingEngine.isAllowedProjectUrl("", true))
    }

    @Test
    fun `sliding window limiter enforces window lockout and reset`() {
        var now = 1_000_000L
        val limiter = SlidingWindowRateLimiter(clock = { now })
        val key = "cred-hash"
        repeat(3) { assertTrue(limiter.tryAcquire(key, 3, 60_000L)) }
        assertFalse(limiter.tryAcquire(key, 3, 60_000L)) // 4th exceeds
        assertTrue(limiter.isBlocked(key, 3, 60_000L))
        // Window expiry frees the key.
        now += 60_001L
        assertFalse(limiter.isBlocked(key, 3, 60_000L))
        assertTrue(limiter.tryAcquire(key, 3, 60_000L))
        // Lockout: crossing the limit locks for the lockout duration.
        val locked = "locked-key"
        repeat(2) { assertTrue(limiter.tryAcquire(locked, 2, 60_000L, 30_000L)) }
        assertFalse(limiter.tryAcquire(locked, 2, 60_000L, 30_000L)) // engages lockout
        now += 10_000L
        assertTrue(limiter.isBlocked(locked, 2, 60_000L))
        assertTrue(limiter.retryAfterMs(locked, 2, 60_000L) in 1..30_000L)
        now += 21_000L // past lockout (window may also have rolled)
        limiter.reset(locked)
        assertFalse(limiter.isBlocked(locked, 2, 60_000L))
        assertTrue(limiter.tryAcquire(locked, 2, 60_000L, 30_000L))
    }

    @Test
    fun `e2ee v2 format carries kdf params and legacy v1 payloads still decrypt`() {
        val encrypted = E2eeCipher.encrypt("otp-body-123456", "correct horse battery")
        assertTrue(encrypted.startsWith("e2ee:v2:600000:"))
        assertEquals("otp-body-123456", E2eeCipher.decrypt(encrypted, "correct horse battery").getOrNull())

        // Build a legacy v1 payload exactly as pre-v2 code produced it (65,536 iters).
        val salt = ByteArray(16) { it.toByte() }
        val iv = ByteArray(12) { (it * 7).toByte() }
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val keyBytes = factory.generateSecret(
            PBEKeySpec("correct horse battery".toCharArray(), salt, 65_536, 256)
        ).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        val ct = cipher.doFinal("legacy-body".toByteArray(StandardCharsets.UTF_8))
        fun b64(b: ByteArray) = JavaBase64.getEncoder().encodeToString(b)
        val legacy = "e2ee:v1:${b64(salt)}:${b64(iv)}:${b64(ct)}"
        assertTrue(E2eeCipher.isEncryptedPayload(legacy))
        assertEquals("legacy-body", E2eeCipher.decrypt(legacy, "correct horse battery").getOrNull())
        assertTrue(E2eeCipher.decrypt(legacy, "wrong passphrase").isFailure)

        // Malformed / tampered / out-of-range iteration counts fail closed.
        assertTrue(E2eeCipher.decrypt("e2ee:v2:notanumber:a:b:c", "pw").isFailure)
        assertTrue(E2eeCipher.decrypt("e2ee:v2:999999999:a:b:c", "pw").isFailure)
        assertTrue(E2eeCipher.decrypt("e2ee:v9:whatever", "pw").isFailure)
        val tampered = encrypted.dropLast(4) + "AAAA"
        assertTrue(E2eeCipher.decrypt(tampered, "correct horse battery").isFailure)
    }

    @Test
    fun `decrypt result distinguishes empty malformed and legacy plaintext`() {
        val crypto = KeystoreCryptoManager()
        assertEquals("", crypto.decryptResult("").getOrNull())
        assertTrue(crypto.decryptResult("RAW:plaintext-secret").isFailure)
        assertTrue(crypto.decryptResult("no-separator-here").isFailure)
        // Legacy wrapper keeps historic behaviour for existing callers.
        assertEquals("", crypto.decrypt("RAW:plaintext-secret"))
        assertEquals("", crypto.decrypt("no-separator-here"))
    }

    @Test
    fun `otp recipient mask never exposes full phone or email`() {
        val maskedPhone = ZeroCostOtpRouter.maskRecipientForLog("+8801711000101", "")
        assertFalse(maskedPhone.contains("1711000101"))
        assertEquals("+•••01", maskedPhone)
        val maskedEmail = ZeroCostOtpRouter.maskRecipientForLog("", "student@aloeducation.com")
        assertFalse(maskedEmail.contains("student"))
        assertEquals("s***@aloeducation.com", maskedEmail)
    }

    @Test
    fun `startup recovery steps fail soft retry and time out per step`() = runTest {
        val ran = mutableListOf<String>()
        var flakyAttempts = 0
        val failed = runStartupRecoverySteps(
            steps = listOf(
                "ok" to { ran += "ok" },
                "alwaysFails" to { ran += "alwaysFails"; throw IllegalStateException("boom") },
                "flaky" to {
                    ran += "flaky"
                    flakyAttempts++
                    if (flakyAttempts == 1) throw IllegalStateException("first attempt")
                },
                "slow" to { delay(60_000L) }
            ),
            perStepTimeoutMs = 100L,
            maxAttempts = 2,
            retryDelayMs = 1L
        )
        assertEquals(listOf("alwaysFails", "slow"), failed)
        assertEquals(2, flakyAttempts)
        assertTrue(ran.contains("ok"))
        // A later step still runs after an earlier permanent failure.
        assertTrue(ran.contains("flaky"))
    }

    @Test
    fun `qr encoder handles large payloads at boundary versions`() {
        val large = "alo://node?" + "k=v&".repeat(60)
        val qr = QrCodeEncoder.encode(large)
        assertEquals(qr.modules.size, qr.size * qr.size)
        assertTrue(qr.get(0, 0))
        assertTrue(qr.get(qr.size - 1, 0))
        assertTrue(qr.get(0, qr.size - 1))
    }

    @Test
    fun `calling urgent hotline config validates server values and rejects missing or malformed numbers`() {
        assertEquals("+8801900000009", AloCallingEngine.validateUrgentHotlineE164("01900000009"))
        assertEquals("+8801900000009", AloCallingEngine.validateUrgentHotlineE164("8801900000009"))
        assertEquals("+8801900000009", AloCallingEngine.validateUrgentHotlineE164("+8801900000009"))
        assertEquals(null, AloCallingEngine.validateUrgentHotlineE164(null))
        assertEquals(null, AloCallingEngine.validateUrgentHotlineE164("not-a-phone"))

        assertFalse(AloCallingEngine.isCallingConfigValid(CallGovernancePolicy(callingEnabled = true, urgentHotlineE164 = null)))
        assertTrue(AloCallingEngine.isCallingConfigValid(CallGovernancePolicy(callingEnabled = true, urgentHotlineE164 = "+8801900000009")))

        val queuedNoConfig = AloCallingEngine.routeStudentCall(
            student = StudentCallContext("AE-20260001", "Test", "DHK-MAIN", null, "NEW", "UK", "EN", ""),
            callType = CallType.VOICE,
            counselors = emptyList(),
            policy = CallGovernancePolicy(urgentHotlineE164 = null),
            nowMillis = ZonedDateTime.of(2026, 12, 4, 11, 0, 0, 0, ZoneId.of("Asia/Dhaka")).toInstant().toEpochMilli()
        )
        assertTrue(queuedNoConfig is RoutingDecision.Queued)
        assertEquals(null, (queuedNoConfig as RoutingDecision.Queued).urgentHotlineNumber)
    }

    @Test
    fun `android client sources and resources do not embed protected owner phone numbers`() {
        // SHA-256 digests of normalized Bangladesh local owner numbers (never stored in plaintext).
        val forbiddenDigests = setOf(
            "9d4355d120d6b2c17fceffaa8324449793768376b4c3ea5c4da1a278dc217dca",
            "401bde29a4056c3444036f66c275bfc85715759341662fdfe5cf7b5d49584e4e"
        )
        val phonePattern = Regex("(?:\\+?88)?(0?1[3-9]\\d{8})")
        val sha256 = MessageDigest.getInstance("SHA-256")
        val mainDir = listOf(File("src/main"), File("app/src/main")).firstOrNull { it.isDirectory }
        assertTrue("Expected app/src/main directory to exist", mainDir != null)

        val violations = mutableListOf<String>()
        mainDir!!.walkTopDown()
            .filter { it.isFile && (it.extension in setOf("kt", "java", "xml", "json", "properties", "txt", "html")) }
            .forEach { file ->
                val content = file.readText()
                phonePattern.findAll(content).forEach { match ->
                    val raw = match.groupValues[1]
                    val normalizedLocal = if (raw.startsWith("0")) raw else "0$raw"
                    val digest = sha256.digest(normalizedLocal.toByteArray()).joinToString("") { "%02x".format(it) }
                    if (digest in forbiddenDigests) {
                        violations += file.path
                    }
                }
            }
        assertTrue("Protected owner phone number found in client source/resources: $violations", violations.isEmpty())

    }

    @Test
    fun `standalone platform config has no hardcoded alolabs fallback and routes qr to devices enroll`() {
        val defaultConfig = GatewayConfig()
        assertEquals("", defaultConfig.serverBaseUrl)
        assertEquals("/health", defaultConfig.healthEndpointPath)
        assertEquals("/api/internal/communication/devices/enroll", defaultConfig.enrollmentPath)

        val platformQrJson = """{"clusterUrl":"https://gateway.example.com","enrollmentToken":"alo_pair_9876543210","organizationId":"org_1","deviceName":"Desk Phone"}"""
        val parsed = QrProvisioningManager.parseClusterProvisioningPayload(platformQrJson)
        assertTrue(parsed is QrParseResult.Success)
        val payload = (parsed as QrParseResult.Success).payload
        assertEquals("https://gateway.example.com", payload.clusterUrl)
        assertEquals(PairingProtocolMode.CLUSTER_ENROLL, payload.pairingMode)
    }
}
