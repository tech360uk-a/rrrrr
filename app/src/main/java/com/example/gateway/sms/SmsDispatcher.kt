package com.example.gateway.sms

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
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
import com.example.gateway.security.GatewayPreferencesStore
import kotlinx.coroutines.flow.first

class SmsDispatcher(
    private val context: Context,
    private val smsJobDao: SmsJobDao,
    private val simConfigDao: SimConfigDao,
    private val auditLogDao: AuditLogDao,
    private val prefsStore: GatewayPreferencesStore,
    private val smsLogDao: SmsLogDao? = null,
    private val permissionChecker: SmsPermissionChecker = PermissionManager(context)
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

    suspend fun dispatchJob(job: SmsJobEntity): SmsJobStatus {
        val now = System.currentTimeMillis()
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

        return runCatching {
            val parts = smsManager.divideMessage(job.body)
            val totalParts = parts.size.coerceAtLeast(1)
            val sentIntents = ArrayList<PendingIntent>(totalParts)
            val deliveryIntents = ArrayList<PendingIntent>(totalParts)

            for (index in 0 until totalParts) {
                val requestBase = (job.id.hashCode() and 0x00FFFFFF) * 31 + index
                val sentIntent = Intent(context, SmsStatusReceiver::class.java).apply {
                    action = ACTION_SMS_SENT
                    putExtra(EXTRA_JOB_ID, job.id)
                    putExtra(EXTRA_PART_INDEX, index)
                    putExtra(EXTRA_TOTAL_PARTS, totalParts)
                    putExtra(EXTRA_SIM_SUB_ID, resolvedSubId ?: -1)
                }
                val deliveredIntent = Intent(context, SmsStatusReceiver::class.java).apply {
                    action = ACTION_SMS_DELIVERED
                    putExtra(EXTRA_JOB_ID, job.id)
                    putExtra(EXTRA_PART_INDEX, index)
                    putExtra(EXTRA_TOTAL_PARTS, totalParts)
                    putExtra(EXTRA_SIM_SUB_ID, resolvedSubId ?: -1)
                }
                val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                } else {
                    PendingIntent.FLAG_UPDATE_CURRENT
                }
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

            smsJobDao.updateLifecycleStatus(
                id = job.id,
                status = SmsJobStatus.SUBMITTED.name,
                submittedAt = now,
                errorCode = null,
                errorMessage = null,
                retryCount = job.retryCount,
                nextRetryAt = null,
                syncedToServer = false
            )
            smsLogDao?.updateDeliveryStatus(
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
            broadcastStatusUpdate(
                context,
                job.id,
                SmsJobStatus.SUBMITTED.name,
                "${parts.size} seg -> ${job.recipient}"
            )
            SmsJobStatus.SUBMITTED
        }.getOrElse { ex ->
            val nextRetry = now + SmsSegmentCalculator.computeRetryBackoffMillis(job.retryCount)
            val errMsg = ex.message ?: "SmsManager threw an exception"
            smsJobDao.updateLifecycleStatus(
                id = job.id,
                status = SmsJobStatus.FAILED.name,
                errorCode = "MODEM_EXCEPTION",
                errorMessage = errMsg,
                retryCount = job.retryCount + 1,
                nextRetryAt = nextRetry,
                syncedToServer = false
            )
            smsLogDao?.updateDeliveryStatus(
                id = job.id,
                deliveryStatus = "FAILED",
                errorReason = errMsg,
                updatedAt = now
            )
            if (resolvedSubId != null) {
                simConfigDao.incrementFailed(resolvedSubId, now)
            }
            auditLogDao.insert(
                AuditLogEntity(
                    category = "DISPATCH",
                    severity = AuditSeverity.ERROR.name,
                    title = "Modem dispatch error",
                    detail = "Job ${job.id.take(8)}: ${ex.message}"
                )
            )
            broadcastStatusUpdate(context, job.id, SmsJobStatus.FAILED.name, errMsg)
            SmsJobStatus.FAILED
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
