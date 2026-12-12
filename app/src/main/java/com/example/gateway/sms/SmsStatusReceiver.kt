package com.example.gateway.sms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import com.example.AloGatewayApp
import com.example.gateway.data.local.AuditLogEntity
import com.example.gateway.data.local.AuditSeverity
import com.example.gateway.data.local.SmsJobStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Handles Android SmsManager sent and carrier delivery report PendingIntents.
 * Strictly distinguishes SENT (radio ack) from DELIVERED (carrier receipt).
 */
class SmsStatusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val jobId = intent.getStringExtra(SmsDispatcher.EXTRA_JOB_ID) ?: return
        val simSubId = intent.getIntExtra(SmsDispatcher.EXTRA_SIM_SUB_ID, -1)
        val partIndex = intent.getIntExtra(SmsDispatcher.EXTRA_PART_INDEX, 0)
        val totalParts = intent.getIntExtra(SmsDispatcher.EXTRA_TOTAL_PARTS, 1)
        val resultCode = resultCode
        val action = intent.action ?: return

        val pendingResult = goAsync()
        val app = context.applicationContext as? AloGatewayApp
        if (app == null) {
            pendingResult.finish()
            return
        }

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val repo = app.container.repository
                val db = app.container.database
                val existing = db.smsJobDao().getById(jobId) ?: return@launch
                val now = System.currentTimeMillis()

                when (action) {
                    SmsDispatcher.ACTION_SMS_SENT -> {
                        if (resultCode == Activity.RESULT_OK) {
                            // Only advance to SENT if not already DELIVERED or FAILED
                            if (existing.status != SmsJobStatus.DELIVERED.name && existing.status != SmsJobStatus.FAILED.name) {
                                db.smsJobDao().updateLifecycleStatus(
                                    id = jobId,
                                    status = SmsJobStatus.SENT.name,
                                    sentAt = now,
                                    errorCode = null,
                                    errorMessage = null,
                                    retryCount = existing.retryCount,
                                    nextRetryAt = null,
                                    syncedToServer = false
                                )
                                db.smsLogDao().updateDeliveryStatus(
                                    id = jobId,
                                    deliveryStatus = SmsJobStatus.SENT.name,
                                    errorReason = null,
                                    updatedAt = now
                                )
                                if (simSubId > 0 && partIndex == totalParts - 1) {
                                    db.simConfigDao().incrementSent(simSubId, now)
                                }
                            }
                            db.auditLogDao().insert(
                                AuditLogEntity(
                                    category = "DELIVERY",
                                    severity = AuditSeverity.INFO.name,
                                    title = "Radio accepted SMS (SENT)",
                                    detail = "Job ${jobId.take(8)} part ${partIndex + 1}/$totalParts sent to carrier."
                                )
                            )
                            SmsDispatcher.broadcastStatusUpdate(
                                context,
                                jobId,
                                SmsJobStatus.SENT.name,
                                "Part ${partIndex + 1}/$totalParts sent to carrier"
                            )
                        } else {
                            val (errCode, errMsg) = mapSmsError(resultCode)
                            val nextRetry = if (existing.retryCount + 1 < existing.maxRetries) {
                                now + SmsSegmentCalculator.computeRetryBackoffMillis(existing.retryCount)
                            } else {
                                null
                            }
                            db.smsJobDao().updateLifecycleStatus(
                                id = jobId,
                                status = SmsJobStatus.FAILED.name,
                                errorCode = errCode,
                                errorMessage = errMsg,
                                retryCount = existing.retryCount + 1,
                                nextRetryAt = nextRetry,
                                syncedToServer = false
                            )
                            db.smsLogDao().updateDeliveryStatus(
                                id = jobId,
                                deliveryStatus = SmsJobStatus.FAILED.name,
                                errorReason = "$errCode: $errMsg",
                                updatedAt = now
                            )
                            if (simSubId > 0) {
                                db.simConfigDao().incrementFailed(simSubId, now)
                            }
                            db.auditLogDao().insert(
                                AuditLogEntity(
                                    category = "DELIVERY",
                                    severity = AuditSeverity.ERROR.name,
                                    title = "SMS send failed ($errCode)",
                                    detail = "Job ${jobId.take(8)}: $errMsg"
                                )
                            )
                            SmsDispatcher.broadcastStatusUpdate(
                                context,
                                jobId,
                                SmsJobStatus.FAILED.name,
                                "$errCode: $errMsg"
                            )
                        }
                        repo.syncJobStatusIfRemote(jobId)
                        repo.emitJobWebhookEvent(jobId)
                    }

                    SmsDispatcher.ACTION_SMS_DELIVERED -> {
                        if (resultCode == Activity.RESULT_OK) {
                            db.smsJobDao().updateLifecycleStatus(
                                id = jobId,
                                status = SmsJobStatus.DELIVERED.name,
                                deliveredAt = now,
                                errorCode = null,
                                errorMessage = null,
                                retryCount = existing.retryCount,
                                nextRetryAt = null,
                                syncedToServer = false
                            )
                            db.smsLogDao().updateDeliveryStatus(
                                id = jobId,
                                deliveryStatus = SmsJobStatus.DELIVERED.name,
                                errorReason = null,
                                updatedAt = now
                            )
                            db.auditLogDao().insert(
                                AuditLogEntity(
                                    category = "DELIVERY",
                                    severity = AuditSeverity.INFO.name,
                                    title = "Carrier confirmed delivery",
                                    detail = "Job ${jobId.take(8)} part ${partIndex + 1}/$totalParts DELIVERED."
                                )
                            )
                            SmsDispatcher.broadcastStatusUpdate(
                                context,
                                jobId,
                                SmsJobStatus.DELIVERED.name,
                                "Part ${partIndex + 1}/$totalParts delivered"
                            )
                        } else {
                            db.smsJobDao().updateLifecycleStatus(
                                id = jobId,
                                status = SmsJobStatus.UNKNOWN.name,
                                errorCode = "DELIVERY_UNCONFIRMED",
                                errorMessage = "Carrier delivery report returned result=$resultCode",
                                retryCount = existing.retryCount,
                                nextRetryAt = null,
                                syncedToServer = false
                            )
                            db.smsLogDao().updateDeliveryStatus(
                                id = jobId,
                                deliveryStatus = SmsJobStatus.UNKNOWN.name,
                                errorReason = "Delivery unconfirmed (result=$resultCode)",
                                updatedAt = now
                            )
                            SmsDispatcher.broadcastStatusUpdate(
                                context,
                                jobId,
                                SmsJobStatus.UNKNOWN.name,
                                "Delivery unconfirmed (result=$resultCode)"
                            )
                        }
                        repo.syncJobStatusIfRemote(jobId)
                        repo.emitJobWebhookEvent(jobId)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun mapSmsError(resultCode: Int): Pair<String, String> = when (resultCode) {
        SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "GENERIC_FAILURE" to "Carrier or radio rejected the SMS."
        SmsManager.RESULT_ERROR_RADIO_OFF -> "RADIO_OFF" to "Cellular radio is powered off or in Airplane mode."
        SmsManager.RESULT_ERROR_NULL_PDU -> "NULL_PDU" to "No PDU provided to SMS radio."
        SmsManager.RESULT_ERROR_NO_SERVICE -> "NO_SERVICE" to "SIM has no cellular signal/service."
        SmsManager.RESULT_ERROR_LIMIT_EXCEEDED -> "OS_LIMIT_EXCEEDED" to "Android SMS queue limit exceeded."
        SmsManager.RESULT_ERROR_SHORT_CODE_NOT_ALLOWED -> "SHORT_CODE_BLOCKED" to "Short code sending blocked by user/carrier."
        SmsManager.RESULT_ERROR_SHORT_CODE_NEVER_ALLOWED -> "SHORT_CODE_DENIED" to "Short code sending permanently denied."
        else -> "ERR_$resultCode" to "Unknown SmsManager failure code ($resultCode)."
    }
}
