package com.example.gateway.otp

import com.example.BuildConfig
import com.example.gateway.calling.domain.AloCallingEngine
import com.example.gateway.data.local.AloGatewayDatabase
import com.example.gateway.data.local.AuditLogEntity
import com.example.gateway.data.local.AuditSeverity
import com.example.gateway.data.local.OtpRecordEntity
import com.example.gateway.data.local.SenderChannelEntity
import com.example.gateway.data.local.SmsJobEntity
import com.example.gateway.data.local.SmsJobStatus
import com.example.gateway.security.KeystoreCryptoManager
import com.example.gateway.security.rateLimitKeyFor
import com.example.gateway.sms.SmsDispatcher
import com.example.gateway.sms.SmsSegmentCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.SecureRandom
import java.security.MessageDigest
import java.nio.charset.StandardCharsets
import java.util.UUID

data class ZeroCostOtpDispatchResult(
    val challengeId: String,
    val companyCode: String,
    val channelUsed: String, // WHATSAPP, ANDROID_SIM, GMAIL_SMTP
    val senderAddress: String,
    val deliveryNote: String,
    val fallbackTrail: List<String>,
    val expiresAt: Long
)

data class OtpVerifyResult(
    val verified: Boolean,
    val challengeId: String?,
    val companyCode: String?,
    val message: String
)

/**
 * Zero-cost multi-company OTP & notification waterfall router:
 * 1) Free WhatsApp (via self-hosted WhatsApp Bridge URL tied to our multi-number WhatsApp lines)
 * 2) Automatic fallback -> Free Android SIM Gateway (via SmsManager across multiple SIMs / phones)
 * 3) Automatic fallback -> Free Gmail / Own Domain SMTP (via FreeSmtpClient)
 *
 * Strictly private for internal ALO companies/projects ($0 third-party gateway fees).
 */
class ZeroCostOtpRouter(
    private val database: AloGatewayDatabase,
    private val crypto: KeystoreCryptoManager,
    private val smsDispatcher: SmsDispatcher,
    private val httpClient: OkHttpClient
) {
    companion object {
        const val TYPE_WHATSAPP = "WHATSAPP"
        const val TYPE_ANDROID_SIM = "ANDROID_SIM"
        const val TYPE_GMAIL_SMTP = "GMAIL_SMTP"
        private const val DEFAULT_EXPIRY_MS = 5 * 60_000L
        // Issuance abuse limits (see dispatchFreeOtp): 30s per-recipient cooldown,
        // 5/hour per recipient, 100/hour per company — across all channels.
        private const val OTP_RECIPIENT_COOLDOWN_MS = 30_000L
        private const val OTP_RECIPIENT_HOURLY_MAX = 5
        private const val OTP_COMPANY_HOURLY_MAX = 100

        /**
         * Pure selection helper ordering active channels for a company/project (or "ALL" shared pool)
         * by waterfall stage and least-sent count so multiple numbers balance load evenly.
         */
        fun orderChannelsForCompany(
            channels: List<SenderChannelEntity>,
            companyCode: String,
            channelType: String
        ): List<SenderChannelEntity> {
            val cleanCompany = companyCode.trim().uppercase()
            val matching = channels.filter { ch ->
                ch.isActive && ch.supportsOtp && ch.isPrivateLocked &&
                    ch.channelType.equals(channelType, ignoreCase = true) &&
                    (ch.companyCode.equals(cleanCompany, ignoreCase = true) ||
                        ch.companyCode.equals("ALL", ignoreCase = true))
            }
            return matching.sortedWith(
                compareBy<SenderChannelEntity> { !it.companyCode.equals(cleanCompany, ignoreCase = true) }
                    .thenBy { it.priorityOrder }
                    .thenBy { it.sentCount }
            )
        }

        /** Redacted recipient label for audit logs — never a full phone/email. */
        fun maskRecipientForLog(phone: String, email: String): String {
            if (phone.isNotBlank()) {
                val digits = phone.filter { it.isDigit() }
                return "+•••${digits.takeLast(2)}"
            }
            val at = email.indexOf('@')
            return if (at > 0) "${email.first()}***${email.substring(at)}" else "***"
        }

        fun generateNumericOtp(length: Int = 6): String {
            val safeLen = length.coerceIn(4, 8)
            val random = SecureRandom()
            return buildString(safeLen) {
                repeat(safeLen) {
                    append(random.nextInt(10))
                }
            }
        }
    }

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
    ): Result<SenderChannelEntity> {
        val cleanCompany = companyCode.trim().uppercase().ifBlank { "ALO_EDUCATION" }
        val cleanType = channelType.trim().uppercase()
        val cleanAddr = addressOrPhone.trim()

        when (cleanType) {
            TYPE_WHATSAPP -> {
                if (!SmsSegmentCalculator.isValidPhoneNumber(cleanAddr)) {
                    return Result.failure(IllegalArgumentException("Enter a valid WhatsApp sender number (e.g., +8801805020100)."))
                }
                // The bridge payload contains the OTP code itself: HTTPS is required
                // in production; private-LAN HTTP is a debug-build-only allowance.
                if (whatsappBridgeUrl.isNotBlank() && !AloCallingEngine.isAllowedProjectUrl(whatsappBridgeUrl, allowPrivateLanHttp = BuildConfig.DEBUG)) {
                    return Result.failure(IllegalArgumentException("WhatsApp bridge URL must use HTTPS (private LAN HTTP is allowed only in debug builds)."))
                }
            }
            TYPE_ANDROID_SIM -> {
                if (cleanAddr.isNotBlank() && !SmsSegmentCalculator.isValidPhoneNumber(cleanAddr)) {
                    return Result.failure(IllegalArgumentException("Enter a valid SIM phone number in E.164 format."))
                }
            }
            TYPE_GMAIL_SMTP -> {
                val emailCheck = EmailSyntaxVerifier.inspect(cleanAddr)
                if (!emailCheck.isValidSyntax) {
                    return Result.failure(IllegalArgumentException(emailCheck.reason ?: "Invalid sender email address."))
                }
                if (smtpHost.isBlank()) {
                    return Result.failure(IllegalArgumentException("SMTP host is required (e.g. smtp.gmail.com)."))
                }
            }
            else -> return Result.failure(IllegalArgumentException("Unsupported channel type: $cleanType"))
        }

        val defaultPriority = when (cleanType) {
            TYPE_WHATSAPP -> 1
            TYPE_ANDROID_SIM -> 2
            else -> 3
        }
        val entity = SenderChannelEntity(
            id = "ch-${cleanType.lowercase()}-${UUID.randomUUID().toString().take(8)}",
            companyCode = cleanCompany,
            label = label.trim().ifBlank { "$cleanCompany $cleanType" },
            channelType = cleanType,
            addressOrPhone = cleanAddr.ifBlank { "Device SIM Slot" },
            simSubscriptionId = simSubscriptionId,
            whatsappBridgeUrl = whatsappBridgeUrl.trim().trimEnd('/'),
            smtpHost = smtpHost.trim(),
            smtpPort = smtpPort.coerceIn(25, 65535),
            smtpUsername = smtpUsername.trim().ifBlank { cleanAddr },
            encryptedSmtpSecret = if (smtpPassword.isNotBlank()) crypto.encrypt(smtpPassword.trim()) else "",
            priorityOrder = defaultPriority,
            isActive = true,
            supportsOtp = true,
            isPrivateLocked = true
        )
        database.senderChannelDao().upsert(entity)
        database.auditLogDao().insert(
            AuditLogEntity(
                category = "SENDER_CHANNEL",
                severity = AuditSeverity.INFO.name,
                title = "Added ${entity.channelType} sender for ${entity.companyCode}",
                detail = "${entity.label} (${entity.addressOrPhone}) saved with private lock."
            )
        )
        return Result.success(entity)
    }

    suspend fun dispatchFreeOtp(
        companyCode: String,
        recipientPhone: String,
        recipientEmail: String,
        preferWhatsApp: Boolean = true,
        otpLength: Int = 6,
        customBrandName: String = "",
        projectId: String = "",
        organizationId: String = ""
    ): Result<ZeroCostOtpDispatchResult> {
        val cleanCompany = companyCode.trim().uppercase().ifBlank { "ALO_EDUCATION" }
        val normPhone = if (SmsSegmentCalculator.isValidPhoneNumber(recipientPhone)) {
            SmsSegmentCalculator.normalizePhoneNumber(recipientPhone)
        } else {
            ""
        }
        val emailCheck = EmailSyntaxVerifier.inspect(recipientEmail)
        val normEmail = if (emailCheck.isValidSyntax && !emailCheck.isDisposable) emailCheck.normalizedEmail else ""

        if (normPhone.isBlank() && normEmail.isBlank()) {
            return Result.failure(IllegalArgumentException("Provide a valid E.164 phone number or non-disposable email address."))
        }

        // Centralized issuance abuse limits (all channels funnel through here):
        // per-recipient cooldown + per-recipient hourly cap + per-company hourly cap.
        // Backed by otp_records, so limits survive process restarts. Recipients are
        // never written to audit logs in full (hash prefix only).
        val issuanceNow = System.currentTimeMillis()
        val recipientKey = normPhone.ifBlank { normEmail }
        val lastIssued = database.otpRecordDao().lastIssuedAt(recipientKey, cleanCompany)
        if (lastIssued != null && issuanceNow - lastIssued < OTP_RECIPIENT_COOLDOWN_MS) {
            database.auditLogDao().insert(com.example.gateway.data.local.AuditLogEntity(
                category = "ZERO_COST_OTP",
                severity = com.example.gateway.data.local.AuditSeverity.WARN.name,
                title = "OTP issuance cooled down",
                detail = "Recipient-hash ${rateLimitKeyFor(recipientKey).take(8)} company=$cleanCompany cooldown active."
            ))
            return Result.failure(IllegalStateException(
                "Please wait before requesting another OTP for this recipient."
            ))
        }
        val recipientHourly = database.otpRecordDao().countIssuedSince(
            recipientKey, cleanCompany, issuanceNow - 3_600_000L
        )
        if (recipientHourly >= OTP_RECIPIENT_HOURLY_MAX) {
            return Result.failure(IllegalStateException(
                "OTP hourly limit reached for this recipient; try again later."
            ))
        }
        val companyHourly = database.otpRecordDao().countIssuedForCompanySince(
            cleanCompany, issuanceNow - 3_600_000L
        )
        if (companyHourly >= OTP_COMPANY_HOURLY_MAX) {
            return Result.failure(IllegalStateException(
                "OTP hourly limit reached for this company; try again later."
            ))
        }

        val challengeId = "otp-${UUID.randomUUID().toString().take(12)}"
        val otpCode = generateNumericOtp(otpLength)
        val codeHash = crypto.sha256Prefix("$challengeId:$otpCode", 64)
        val brand = customBrandName.ifBlank { cleanCompany.replace('_', ' ') }
        val otpMessage = "$brand verification code: $otpCode. Valid for 5 minutes. Do not share."
        val now = System.currentTimeMillis()
        val expiresAt = now + DEFAULT_EXPIRY_MS

        val activeChannels = database.senderChannelDao().getActiveOrdered()
        val trail = mutableListOf<String>()

        // Stage 1: Free WhatsApp (multi-number pool / self-hosted bridge)
        if (preferWhatsApp && normPhone.isNotBlank()) {
            val waChannels = orderChannelsForCompany(activeChannels, cleanCompany, TYPE_WHATSAPP)
            if (waChannels.isEmpty()) {
                trail += "WhatsApp skipped: no active WhatsApp sender line configured for $cleanCompany"
            } else {
                for (wa in waChannels) {
                    if (wa.whatsappBridgeUrl.isBlank()) {
                        trail += "WhatsApp ${wa.addressOrPhone}: no self-hosted bridge URL set -> falling back to Android SIM"
                        continue
                    }
                    val bridgeAttempt = sendViaSelfHostedWhatsAppBridge(wa, normPhone, otpMessage, cleanCompany, challengeId)
                    if (bridgeAttempt.isSuccess) {
                        database.senderChannelDao().markUsed(wa.id, now)
                        val note = bridgeAttempt.getOrThrow()
                        persistOtpRecord(
                            challengeId, cleanCompany, normPhone, normEmail, codeHash, projectId, organizationId,
                            TYPE_WHATSAPP, wa.id, wa.addressOrPhone, note, expiresAt
                        )
                        return Result.success(
                            ZeroCostOtpDispatchResult(
                                challengeId = challengeId,
                                companyCode = cleanCompany,
                                channelUsed = TYPE_WHATSAPP,
                                senderAddress = wa.addressOrPhone,
                                deliveryNote = note,
                                fallbackTrail = trail + "WhatsApp delivered via ${wa.addressOrPhone} ($0 fee)",
                                expiresAt = expiresAt
                            )
                        )
                    } else {
                        trail += "WhatsApp ${wa.addressOrPhone} unavailable (${bridgeAttempt.exceptionOrNull()?.message}) -> fallback"
                    }
                }
            }
        } else if (normPhone.isNotBlank()) {
            trail += "WhatsApp bypassed by caller preference"
        }

        // Stage 2: Free Android SIM Gateway (SmsManager across multiple phone lines/SIMs)
        if (normPhone.isNotBlank()) {
            val simChannels = orderChannelsForCompany(activeChannels, cleanCompany, TYPE_ANDROID_SIM)
            val candidateSubIds: List<Pair<SenderChannelEntity?, Int?>> = if (simChannels.isNotEmpty()) {
                simChannels.map { it to it.simSubscriptionId }
            } else {
                listOf(null to null) // Default device SIM routing
            }

            for ((simChannel, subId) in candidateSubIds) {
                val segInfo = SmsSegmentCalculator.analyze(otpMessage)
                val jobId = "otp-sms-${UUID.randomUUID().toString().take(10)}"
                val job = SmsJobEntity(
                    id = jobId,
                    remoteJobId = null,
                    idempotencyKey = "otp:$challengeId:${simChannel?.id ?: "default"}",
                    recipient = normPhone,
                    body = otpMessage,
                    simSubscriptionId = subId,
                    simSlotIndex = null,
                    segmentCount = segInfo.segmentCount.coerceAtLeast(1),
                    isUnicode = segInfo.isUnicode,
                    priority = 1,
                    status = SmsJobStatus.ACCEPTED.name,
                    direction = "OTP:$cleanCompany",
                    campaignId = cleanCompany
                )
                database.smsJobDao().upsert(job)
                val dispatchStatus = smsDispatcher.dispatchJob(job)
                if (dispatchStatus == SmsJobStatus.SUBMITTED) {
                    simChannel?.let { database.senderChannelDao().markUsed(it.id, now) }
                    val senderLabel = simChannel?.addressOrPhone ?: "Android Device SIM"
                    val note = "Dispatched via Android SIM ($senderLabel, job=${job.id})"
                    persistOtpRecord(
                        challengeId, cleanCompany, normPhone, normEmail, codeHash, projectId, organizationId,
                        TYPE_ANDROID_SIM, simChannel?.id, senderLabel, note, expiresAt
                    )
                    return Result.success(
                        ZeroCostOtpDispatchResult(
                            challengeId = challengeId,
                            companyCode = cleanCompany,
                            channelUsed = TYPE_ANDROID_SIM,
                            senderAddress = senderLabel,
                            deliveryNote = note,
                            fallbackTrail = trail + "Android SIM submitted ($senderLabel, $0 gateway fee)",
                            expiresAt = expiresAt
                        )
                    )
                } else {
                    val updated = database.smsJobDao().getById(jobId)
                    trail += "Android SIM (${simChannel?.addressOrPhone ?: "Default"}) failed: ${updated?.errorMessage ?: dispatchStatus.name}"
                }
            }
        }

        // Stage 3: Free Gmail / Own Domain SMTP Fallback
        if (normEmail.isNotBlank()) {
            val smtpChannels = orderChannelsForCompany(activeChannels, cleanCompany, TYPE_GMAIL_SMTP)
            if (smtpChannels.isEmpty()) {
                trail += "Gmail/SMTP skipped: no active email sender configured for $cleanCompany"
            } else {
                for (smtp in smtpChannels) {
                    val secret = crypto.decrypt(smtp.encryptedSmtpSecret)
                    val smtpRes = FreeSmtpClient.sendEmail(
                        config = FreeSmtpClient.SmtpConfig(
                            host = smtp.smtpHost,
                            port = smtp.smtpPort,
                            username = smtp.smtpUsername.ifBlank { smtp.addressOrPhone },
                            password = secret,
                            fromEmail = smtp.addressOrPhone,
                            fromName = brand
                        ),
                        toEmail = normEmail,
                        subject = "$brand Verification Code: $otpCode",
                        plainBody = "$otpMessage\n\nCompany: $cleanCompany\nCost: Free Self-Hosted OTP Gateway"
                    )
                    if (smtpRes.isSuccess) {
                        database.senderChannelDao().markUsed(smtp.id, now)
                        val note = smtpRes.getOrThrow()
                        persistOtpRecord(
                            challengeId, cleanCompany, normPhone, normEmail, codeHash, projectId, organizationId,
                            TYPE_GMAIL_SMTP, smtp.id, smtp.addressOrPhone, note, expiresAt
                        )
                        return Result.success(
                            ZeroCostOtpDispatchResult(
                                challengeId = challengeId,
                                companyCode = cleanCompany,
                                channelUsed = TYPE_GMAIL_SMTP,
                                senderAddress = smtp.addressOrPhone,
                                deliveryNote = note,
                                fallbackTrail = trail + "Email delivered via ${smtp.addressOrPhone} ($0 fee)",
                                expiresAt = expiresAt
                            )
                        )
                    } else {
                        trail += "SMTP ${smtp.addressOrPhone} failed: ${smtpRes.exceptionOrNull()?.message}"
                    }
                }
            }
        } else if (recipientEmail.isNotBlank()) {
            trail += "Email skipped: ${emailCheck.reason ?: "invalid email"}"
        }

        val summary = trail.joinToString(" | ").ifBlank {
            "No active WhatsApp bridge, Android SIM, or Gmail/SMTP sender succeeded."
        }
        database.auditLogDao().insert(
            AuditLogEntity(
                category = "ZERO_COST_OTP",
                severity = AuditSeverity.WARN.name,
                title = "OTP waterfall exhausted ($cleanCompany)",
                detail = summary
            )
        )
        return Result.failure(IllegalStateException(summary))
    }

    suspend fun verifyOtp(
        recipient: String, code: String, companyCode: String = "ALO_EDUCATION",
        projectId: String = "", organizationId: String = ""
    ): OtpVerifyResult {
        val trimmed = recipient.trim()
        val normalizedRecipient = if (SmsSegmentCalculator.isValidPhoneNumber(trimmed)) {
            SmsSegmentCalculator.normalizePhoneNumber(trimmed)
        } else {
            trimmed.lowercase()
        }
        val cleanCode = code.trim()
        if (normalizedRecipient.isBlank() || cleanCode.isBlank()) {
            return OtpVerifyResult(false, null, null, "Recipient and OTP code are required.")
        }

        val record = database.otpRecordDao().findScopedActive(normalizedRecipient, companyCode.trim().uppercase(), projectId, organizationId)
            ?: return OtpVerifyResult(false, null, null, "No active OTP challenge found for $normalizedRecipient.")

        val now = System.currentTimeMillis()
        if (now > record.expiresAt) {
            database.otpRecordDao().updateVerificationIfActive(record.id, record.attempts,
                "EXPIRED", record.attempts, null)
            database.auditLogDao().insert(AuditLogEntity(category = "ZERO_COST_OTP",
                severity = AuditSeverity.WARN.name, title = "OTP expired", detail = "Challenge ${record.id}"))
            return OtpVerifyResult(false, record.id, record.companyCode, "OTP expired. Request a new free OTP.")
        }
        if (record.attempts >= record.maxAttempts) {
            database.otpRecordDao().updateVerificationIfActive(record.id, record.attempts,
                "FAILED", record.attempts, null)
            return OtpVerifyResult(false, record.id, record.companyCode, "Maximum verification attempts exceeded.")
        }

        val expectedHash = crypto.sha256Prefix("${record.id}:$cleanCode", 64)
        return if (MessageDigest.isEqual(expectedHash.toByteArray(StandardCharsets.UTF_8),
                record.codeHash.toByteArray(StandardCharsets.UTF_8))) {
            if (database.otpRecordDao().updateVerificationIfActive(record.id, record.attempts,
                    "VERIFIED", record.attempts + 1, now) != 1) {
                return OtpVerifyResult(false, null, null, "Challenge already consumed.")
            }
            database.auditLogDao().insert(
                AuditLogEntity(
                    category = "ZERO_COST_OTP",
                    severity = AuditSeverity.INFO.name,
                    title = "Student OTP verified (${record.companyCode})",
                    detail = "Challenge ${record.id} verified via ${record.channelUsed} ($0 cost)."
                )
            )
            OtpVerifyResult(true, record.id, record.companyCode, "Verified via ${record.channelUsed} ($0 cost).")
        } else {
            val nextAttempts = record.attempts + 1
            val nextStatus = if (nextAttempts >= record.maxAttempts) "FAILED" else "DISPATCHED"
            if (database.otpRecordDao().updateVerificationIfActive(record.id, record.attempts,
                    nextStatus, nextAttempts, null) != 1) {
                return OtpVerifyResult(false, null, null, "Challenge already consumed.")
            }
            database.auditLogDao().insert(AuditLogEntity(category = "ZERO_COST_OTP",
                severity = AuditSeverity.WARN.name, title = "OTP verification failed",
                detail = "Challenge ${record.id}: $nextAttempts attempts"))
            OtpVerifyResult(false, record.id, record.companyCode, "Incorrect OTP code (${record.maxAttempts - nextAttempts} attempts left).")
        }
    }

    private suspend fun sendViaSelfHostedWhatsAppBridge(
        channel: SenderChannelEntity,
        toPhone: String,
        message: String,
        companyCode: String,
        challengeId: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().apply {
                put("to", toPhone)
                put("from", channel.addressOrPhone)
                put("message", message)
                put("companyCode", companyCode)
                put("challengeId", challengeId)
                put("checkWhatsAppFirst", true)
            }.toString()

            val request = Request.Builder()
                .url(channel.whatsappBridgeUrl)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("User-Agent", "ALO-ZeroCost-Gateway/1.0")
                .build()

            httpClient.newCall(request).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    throw IllegalStateException("HTTP ${res.code}")
                }
                val json = runCatching { JSONObject(raw) }.getOrNull()
                if (json != null && json.has("hasWhatsApp") && !json.optBoolean("hasWhatsApp", true)) {
                    throw IllegalStateException("Number not registered on WhatsApp")
                }
                "WhatsApp bridge delivered via ${channel.addressOrPhone}"
            }
        }
    }

    private suspend fun persistOtpRecord(
        challengeId: String,
        companyCode: String,
        recipientPhone: String,
        recipientEmail: String,
        codeHash: String,
        projectId: String,
        organizationId: String,
        channelUsed: String,
        senderChannelId: String?,
        senderAddress: String,
        deliveryNote: String,
        expiresAt: Long
    ) {
        database.otpRecordDao().upsert(
            OtpRecordEntity(
                id = challengeId,
                companyCode = companyCode,
                projectId = projectId,
                organizationId = organizationId,
                recipientPhone = recipientPhone,
                recipientEmail = recipientEmail,
                codeHash = codeHash,
                channelUsed = channelUsed,
                senderChannelId = senderChannelId,
                senderAddress = senderAddress,
                deliveryNote = deliveryNote,
                status = "DISPATCHED",
                expiresAt = expiresAt
            )
        )
        database.auditLogDao().insert(
            AuditLogEntity(
                category = "ZERO_COST_OTP",
                severity = AuditSeverity.INFO.name,
                title = "Free OTP sent via $channelUsed ($companyCode)",
                detail = "$deliveryNote • To ${maskRecipientForLog(recipientPhone, recipientEmail)}"
            )
        )
    }
}
