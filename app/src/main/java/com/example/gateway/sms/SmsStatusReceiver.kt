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
                val db = app.container.database
                val parts = db.smsSegmentDao().getForJob(jobId)
                if (partIndex !in parts.indices || parts[partIndex].totalParts != totalParts) return@launch
                val delivered = action == SmsDispatcher.ACTION_SMS_DELIVERED
                if (!delivered && action != SmsDispatcher.ACTION_SMS_SENT) return@launch
                val success = resultCode == Activity.RESULT_OK
                val reason = if (success) null else if (delivered) "Carrier delivery unconfirmed ($resultCode)"
                    else mapSmsError(resultCode).let { "${it.first}: ${it.second}" }
                val now = System.currentTimeMillis()
                val aggregate = db.smsSegmentDao().recordResult(jobId, partIndex, delivered, success, reason, now)
                    ?: return@launch // Duplicate callback, or no change to aggregate status.
                val job = db.smsJobDao().getById(jobId) ?: return@launch
                db.smsLogDao().updateDeliveryStatus(jobId, aggregate, job.errorMessage, now)
                if (aggregate == SmsJobStatus.SENT.name && simSubId > 0) {
                    db.simConfigDao().incrementSent(simSubId, now)
                }
                if (aggregate == SmsJobStatus.FAILED.name && simSubId > 0) {
                    db.simConfigDao().incrementFailed(simSubId, now)
                }
                db.auditLogDao().insert(AuditLogEntity(
                    category = "DELIVERY",
                    severity = if (aggregate == SmsJobStatus.FAILED.name) AuditSeverity.ERROR.name else AuditSeverity.INFO.name,
                    title = "Aggregate SMS outcome: $aggregate",
                    detail = "Job ${jobId.take(8)}: $totalParts parts; ${reason ?: "callback recorded"}"
                ))
                SmsDispatcher.broadcastStatusUpdate(context, jobId, aggregate, reason ?: "All required parts confirmed")
                app.container.repository.syncJobStatusIfRemote(jobId)
                app.container.repository.emitJobWebhookEvent(jobId)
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
