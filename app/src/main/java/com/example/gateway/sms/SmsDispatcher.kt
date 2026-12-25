package com.example.gateway.sms

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.net.Uri
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.example.gateway.data.local.AuditLogDao
import com.example.gateway.data.local.AuditLogEntity
import com.example.gateway.data.local.AuditSeverity
import com.example.gateway.data.local.SimConfigDao
import com.example.gateway.data.local.SmsJobDao
import com.example.gateway.data.local.SmsJobEntity
import com.example.gateway.data.local.SmsJobStatus
import com.example.gateway.data.local.SmsLogDao
import com.example.gateway.data.local.SmsLogEntity
import com.example.gateway.data.local.SmsSegmentEntity
import com.example.gateway.data.local.SmsSegmentDao
import com.example.gateway.security.GatewayPreferencesStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex

class SmsDispatcher(
    private val context: Context,
    private val smsJobDao: SmsJobDao,
    private val simConfigDao: SimConfigDao,
    private val auditLogDao: AuditLogDao,
    private val prefsStore: GatewayPreferencesStore,
    private val smsLogDao: SmsLogDao? = null,
    private val smsSegmentDao: SmsSegmentDao,
    private val permissionChecker: SmsPermissionChecker = PermissionManager(context),
    private val startupRecoveryGate: com.example.gateway.security.StartupRecoveryGate? = null
) {
    companion object {
        const val ACTION_SMS_SENT = "com.example.gateway.ACTION_SMS_SENT"
        const val ACTION_SMS_DELIVERED = "com.example.gateway.ACTION_SMS_DELIVERED"
        const val ACTION_SMS_STATUS_UPDATED = "com.example.gateway.ACTION_SMS_STATUS_UPDATED"
        const val EXTRA_JOB_ID = "extra_job_id"
        const val EXTRA_PART_INDEX = "extra_part_index"
        const val EXTRA_TOTAL_PARTS = "extra_total_parts"
        const val EXTRA_SIM_SUB_ID = "extra_sim_sub_id"
        const val EXTRA_STATUS = "extra_status"
        const val EXTRA_DETAIL = "extra_detail"

        fun broadcastStatusUpdate(context: Context, jobId: String, status: String, detail: String) {
            val intent = Intent(ACTION_SMS_STATUS_UPDATED).apply {
                setPackage(context.packageName)
                putExtra(EXTRA_JOB_ID, jobId)
                putExtra(EXTRA_STATUS, status)
                putExtra(EXTRA_DETAIL, detail)
            }
            context.sendBroadcast(intent)
        }
    }

    private val dispatchMutex = Mutex()

    suspend fun dispatchJob(job: SmsJobEntity): SmsJobStatus {
        // Startup recovery (purges / interrupted-submission marking) must finish
        // before the first radio submission; awaiting here keeps that guarantee
        // without any main-thread work in Application.onCreate.
        startupRecoveryGate?.await()
        dispatchMutex.lock()
        try {
            return dispatchLocked(job)
        } finally {
            dispatchMutex.unlock()
        }
    }

    private suspend fun dispatchLocked(requestedJob: SmsJobEntity): SmsJobStatus {
        val now = System.currentTimeMillis()
        // UI actions and remote callers may hold stale snapshots. Never overwrite an already
        // claimed or ambiguous outcome with a preflight failure (or manufacture a PENDING log).
        val job = smsJobDao.getById(requestedJob.id) ?: return SmsJobStatus.UNKNOWN
        val eligible = when (job.status) {
            SmsJobStatus.QUEUED.name, SmsJobStatus.ACCEPTED.name ->
                job.scheduledAt == null || job.scheduledAt <= now
            SmsJobStatus.RATE_LIMITED.name -> job.nextRetryAt != null && job.nextRetryAt <= now
            SmsJobStatus.FAILED.name -> job.submittedAt == null && job.retryCount < job.maxRetries &&
                (job.nextRetryAt == null || job.nextRetryAt <= now)
            else -> false
        }
        if (!eligible) return SmsJobStatus.UNKNOWN
        smsLogDao?.insertLog(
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
        val accessResult = permissionChecker.verifyAccessBeforeSend()
        if (accessResult is SmsAccessCheckResult.Denied) {
            smsJobDao.updateLifecycleStatus(
                id = job.id,
                status = SmsJobStatus.FAILED.name,
                errorCode = "PERMISSION_DENIED",
                errorMessage = accessResult.reason,
                retryCount = job.retryCount,
                nextRetryAt = null,
                syncedToServer = false
            )
            smsLogDao?.updateDeliveryStatus(
                id = job.id,
                deliveryStatus = "FAILED",
                errorReason = accessResult.reason,
                updatedAt = now
            )
            auditLogDao.insert(
                AuditLogEntity(
                    category = "DISPATCH",
                    severity = AuditSeverity.ERROR.name,
                    title = "SMS dispatch blocked",
                    detail = "Job ${job.id.take(8)} failed: ${accessResult.reason}"
                )
            )
            broadcastStatusUpdate(context, job.id, SmsJobStatus.FAILED.name, accessResult.reason)
            return SmsJobStatus.FAILED
        }

        if (!SmsSegmentCalculator.isValidPhoneNumber(job.recipient)) {
            smsJobDao.updateLifecycleStatus(
                id = job.id,
                status = SmsJobStatus.FAILED.name,
                errorCode = "INVALID_RECIPIENT",
                errorMessage = "Recipient number failed validation: ${job.recipient}",
                retryCount = job.maxRetries,
                nextRetryAt = null,
                syncedToServer = false
            )
            return SmsJobStatus.FAILED
        }

        val config = prefsStore.configFlow.first()
        val sentLastMinute = smsJobDao.countDispatchedSince(now - 60_000L)
        val sentLastHour = smsJobDao.countDispatchedSince(now - 3_600_000L)
        if (sentLastMinute >= config.maxMessagesPerMinute || sentLastHour >= config.maxMessagesPerHour) {
            smsJobDao.updateLifecycleStatus(
                id = job.id,
                status = SmsJobStatus.RATE_LIMITED.name,
                errorCode = "DEVICE_RATE_LIMIT",
                errorMessage = "Device rate limit reached ($sentLastMinute/min, $sentLastHour/hr).",
                retryCount = job.retryCount,
                nextRetryAt = now + 20_000L,
                syncedToServer = false
            )
            auditLogDao.insert(
                AuditLogEntity(
                    category = "RATE_LIMIT",
                    severity = AuditSeverity.WARN.name,
                    title = "Device rate limit enforced",
                    detail = "Deferred job ${job.id.take(8)} ($sentLastMinute/${config.maxMessagesPerMinute} per min)."
                )
            )
            return SmsJobStatus.RATE_LIMITED
        }

        val resolvedSubId = resolveSubscriptionId(job.simSubscriptionId, config.preferredSimSubscriptionId)
        if (job.simSubscriptionId != null && resolvedSubId != job.simSubscriptionId) {
            smsJobDao.updateLifecycleStatus(job.id, SmsJobStatus.FAILED.name,
                errorCode = "SIM_UNAVAILABLE", errorMessage = "Assigned SIM is disabled or unavailable",
                retryCount = job.maxRetries)
            return SmsJobStatus.FAILED
        }
        val simLimit = simConfigDao.getAllSync().firstOrNull { it.subscriptionId == resolvedSubId }?.perMinuteLimit
        if (resolvedSubId != null && simLimit != null &&
            smsJobDao.countSimSubmissionsSince(resolvedSubId, now - 60_000L) >= simLimit) {
            smsJobDao.updateLifecycleStatus(job.id, SmsJobStatus.RATE_LIMITED.name,
                errorCode = "SIM_RATE_LIMIT", errorMessage = "Assigned SIM rate limit reached",
                retryCount = job.retryCount, nextRetryAt = now + 60_000L)
            return SmsJobStatus.RATE_LIMITED
        }
        val smsManager = obtainSmsManager(resolvedSubId)
        if (smsManager == null) {
            smsJobDao.updateLifecycleStatus(
                id = job.id,
                status = SmsJobStatus.FAILED.name,
                errorCode = "NO_TELEPHONY_HARDWARE",
                errorMessage = "SmsManager service unavailable on this device.",
                retryCount = job.retryCount + 1,
                nextRetryAt = now + SmsSegmentCalculator.computeRetryBackoffMillis(job.retryCount),
                syncedToServer = false
            )
            return SmsJobStatus.FAILED
        }

        // Claim before any irreversible radio call. A crash leaves IN_FLIGHT for manual review,
        // rather than blindly resending an SMS whose radio outcome is unknown.
        if (smsJobDao.claimForDispatch(job.id, now, resolvedSubId) != 1) return SmsJobStatus.UNKNOWN
        return runCatching {
            val parts = smsManager.divideMessage(job.body)
            val totalParts = parts.size.coerceAtLeast(1)
            val sentIntents = ArrayList<PendingIntent>(totalParts)
            val deliveryIntents = ArrayList<PendingIntent>(totalParts)
            smsSegmentDao.insert((0 until totalParts).map { index ->
                SmsSegmentEntity(job.id, index, totalParts, resolvedSubId, now)
            })

            for (index in 0 until totalParts) {
                val requestBase = (job.id.hashCode() and 0x00FFFFFF) * 31 + index
                val sentIntent = Intent(context, SmsStatusReceiver::class.java).apply {
                    action = ACTION_SMS_SENT
                    data = Uri.parse("alo-sms://${job.id}/$index/sent")
                    putExtra(EXTRA_JOB_ID, job.id)
                    putExtra(EXTRA_PART_INDEX, index)
                    putExtra(EXTRA_TOTAL_PARTS, totalParts)
                    putExtra(EXTRA_SIM_SUB_ID, resolvedSubId ?: -1)
                }
                val deliveredIntent = Intent(context, SmsStatusReceiver::class.java).apply {
                    action = ACTION_SMS_DELIVERED
                    data = Uri.parse("alo-sms://${job.id}/$index/delivered")
                    putExtra(EXTRA_JOB_ID, job.id)
                    putExtra(EXTRA_PART_INDEX, index)
                    putExtra(EXTRA_TOTAL_PARTS, totalParts)
                    putExtra(EXTRA_SIM_SUB_ID, resolvedSubId ?: -1)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                sentIntents.add(PendingIntent.getBroadcast(context, requestBase, sentIntent, flags))
                deliveryIntents.add(PendingIntent.getBroadcast(context, requestBase + 100_000, deliveredIntent, flags))
            }

            if (parts.size <= 1) {
                smsManager.sendTextMessage(
                    SmsSegmentCalculator.normalizePhoneNumber(job.recipient),
                    null,
                    job.body,
                    sentIntents.first(),
                    deliveryIntents.first()
                )
            } else {
                smsManager.sendMultipartTextMessage(
                    SmsSegmentCalculator.normalizePhoneNumber(job.recipient),
                    null,
                    parts,
                    sentIntents,
                    deliveryIntents
                )
            }

            val markedSubmitted = smsJobDao.markSubmittedIfInFlight(job.id) == 1
            if (markedSubmitted) smsLogDao?.updateDeliveryStatus(
                id = job.id,
                deliveryStatus = "SUBMITTED",
                errorReason = null,
                updatedAt = now
            )
            auditLogDao.insert(
                AuditLogEntity(
                    category = "DISPATCH",
                    severity = AuditSeverity.INFO.name,
                    title = "Submitted to cellular modem",
                    detail = "Job ${job.id.take(8)} (${parts.size} seg) -> ${job.recipient} via subId=${resolvedSubId ?: "default"}"
                )
            )
            if (markedSubmitted) broadcastStatusUpdate(
                context,
                job.id,
                SmsJobStatus.SUBMITTED.name,
                "${parts.size} seg -> ${job.recipient}"
            )
            SmsJobStatus.SUBMITTED
        }.getOrElse { ex ->
            val errMsg = ex.message ?: "Submission failed; radio outcome unknown"
            if (smsJobDao.markSubmissionUncertainIfInFlight(job.id, errMsg) != 1) {
                return@getOrElse SmsJobStatus.UNKNOWN // A callback has already recorded a definitive result.
            }
            smsLogDao?.updateDeliveryStatus(
                id = job.id,
                deliveryStatus = "UNKNOWN",
                errorReason = errMsg,
                updatedAt = now
            )
            auditLogDao.insert(
                AuditLogEntity(
                    category = "DISPATCH",
                    severity = AuditSeverity.ERROR.name,
                    title = "Modem dispatch error",
                    detail = "Job ${job.id.take(8)}: ${ex.message}"
                )
            )
            broadcastStatusUpdate(context, job.id, SmsJobStatus.UNKNOWN.name, errMsg)
            SmsJobStatus.UNKNOWN
        }
    }

    private suspend fun resolveSubscriptionId(jobSubId: Int?, preferredSubId: Int): Int? {
        val sims = simConfigDao.getAllSync().filter { it.isEnabled }
        if (jobSubId != null && sims.any { it.subscriptionId == jobSubId }) return jobSubId
        if (preferredSubId != -1 && sims.any { it.subscriptionId == preferredSubId }) return preferredSubId
        // Round-robin by least recently used enabled SIM
        return sims.minByOrNull { it.lastUsedAt ?: 0L }?.subscriptionId
    }

    @Suppress("DEPRECATION")
    private fun obtainSmsManager(subscriptionId: Int?): SmsManager? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val base = context.getSystemService(SmsManager::class.java) ?: return null
            if (subscriptionId != null && subscriptionId > 0) {
                runCatching { base.createForSubscriptionId(subscriptionId) }.getOrDefault(base)
            } else {
                base
            }
        } else {
            if (subscriptionId != null && subscriptionId > 0) {
                runCatching { SmsManager.getSmsManagerForSubscriptionId(subscriptionId) }
                    .getOrDefault(SmsManager.getDefault())
            } else {
                SmsManager.getDefault()
            }
        }
    }
}
