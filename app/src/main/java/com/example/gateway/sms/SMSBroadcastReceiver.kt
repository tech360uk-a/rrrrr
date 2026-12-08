package com.example.gateway.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Telephony
import android.telephony.SubscriptionManager
import com.example.AloGatewayApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.security.MessageDigest

enum class InboundSmsClassification {
    STANDARD,
    OPT_OUT,
    OPT_IN,
    HELP
}

data class PreparedIncomingSms(
    val messageId: String,
    val rawSender: String,
    val normalizedSender: String,
    val body: String,
    val simSubscriptionId: Int?,
    val simSlotIndex: Int?,
    val serviceCenterAddress: String?,
    val segmentCount: Int,
    val isUnicode: Boolean,
    val classification: InboundSmsClassification,
    val receivedAt: Long
)

/**
 * Listens for incoming SMS broadcasts (SMS_RECEIVED), normalizes multipart PDUs
 * and SIM metadata into a [PreparedIncomingSms], and hands it off to the gateway engine
 * for persistence, audit logging, and webhook forwarding.
 */
class SMSBroadcastReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val smsMessages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (smsMessages.isNullOrEmpty()) return

        val rawSender = smsMessages.firstOrNull()?.displayOriginatingAddress
            ?: smsMessages.firstOrNull()?.originatingAddress
            ?: return
        val bodyParts = smsMessages.map { it.displayMessageBody ?: it.messageBody.orEmpty() }
        val timestamp = smsMessages.firstOrNull()?.timestampMillis
            ?.takeIf { it > 0L }
            ?: System.currentTimeMillis()
        val serviceCenter = smsMessages.firstOrNull()?.serviceCenterAddress

        val subId = extractSubscriptionId(intent)
        val slotIndex = extractSlotIndex(intent)

        val prepared = prepareMessage(
            rawSender = rawSender,
            bodyParts = bodyParts,
            simSubscriptionId = subId,
            simSlotIndex = slotIndex,
            serviceCenterAddress = serviceCenter,
            receivedAt = timestamp
        )

        val pendingResult = goAsync()
        val app = context.applicationContext as? AloGatewayApp
        if (app == null) {
            pendingResult.finish()
            return
        }

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                app.container.repository.processIncomingSms(prepared)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun extractSubscriptionId(intent: Intent): Int? {
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                add(intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, -1))
            }
            add(intent.getIntExtra("subscription", -1))
            add(intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1))
        }
        return candidates.firstOrNull { it > 0 }
    }

    private fun extractSlotIndex(intent: Intent): Int? {
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(intent.getIntExtra(SubscriptionManager.EXTRA_SLOT_INDEX, -1))
            }
            add(intent.getIntExtra("slot", -1))
            add(intent.getIntExtra("phone", -1))
        }
        return candidates.firstOrNull { it >= 0 }
    }

    companion object {
        private val OPT_OUT_KEYWORDS = setOf("STOP", "STOPALL", "UNSUBSCRIBE", "CANCEL", "END", "QUIT")
        private val OPT_IN_KEYWORDS = setOf("START", "YES", "UNSTOP", "SUBSCRIBE")
        private val HELP_KEYWORDS = setOf("HELP", "INFO")

        /**
         * Normalizes raw SMS PDU fragments, classifies compliance keywords, calculates
         * segments, and generates a deterministic ID so OS redeliveries stay idempotent.
         */
        fun prepareMessage(
            rawSender: String,
            bodyParts: List<String>,
            simSubscriptionId: Int?,
            simSlotIndex: Int?,
            serviceCenterAddress: String?,
            receivedAt: Long
        ): PreparedIncomingSms {
            val trimmedSender = rawSender.trim().ifEmpty { "Unknown" }
            val normalized = SmsSegmentCalculator.normalizePhoneNumber(trimmedSender)
                .ifEmpty { trimmedSender }
            val fullBody = bodyParts.joinToString(separator = "").trim()
            val segmentInfo = SmsSegmentCalculator.analyze(fullBody)

            val upperToken = fullBody.trim().uppercase()
            val classification = when {
                upperToken in OPT_OUT_KEYWORDS -> InboundSmsClassification.OPT_OUT
                upperToken in OPT_IN_KEYWORDS -> InboundSmsClassification.OPT_IN
                upperToken in HELP_KEYWORDS -> InboundSmsClassification.HELP
                else -> InboundSmsClassification.STANDARD
            }

            val dedupKey = buildDeterministicId(
                sender = normalized,
                body = fullBody,
                subId = simSubscriptionId,
                receivedAt = receivedAt
            )

            return PreparedIncomingSms(
                messageId = dedupKey,
                rawSender = trimmedSender,
                normalizedSender = normalized,
                body = fullBody,
                simSubscriptionId = simSubscriptionId,
                simSlotIndex = simSlotIndex,
                serviceCenterAddress = serviceCenterAddress,
                segmentCount = segmentInfo.segmentCount.coerceAtLeast(1),
                isUnicode = segmentInfo.isUnicode,
                classification = classification,
                receivedAt = receivedAt
            )
        }

        private fun buildDeterministicId(
            sender: String,
            body: String,
            subId: Int?,
            receivedAt: Long
        ): String {
            val seed = "$sender|${subId ?: -1}|$receivedAt|$body"
            val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
            val hex = digest.joinToString("") { "%02x".format(it) }.take(24)
            return "in-$hex"
        }
    }
}
