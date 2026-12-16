package com.example.gateway.sms

import com.example.gateway.data.local.SmsJobStatus
import com.example.gateway.data.local.SmsSegmentEntity

/** Never infer a callback that did not arrive. */
object SmsSegmentAggregate {
    fun status(parts: List<SmsSegmentEntity>): SmsJobStatus {
        if (parts.isEmpty() || parts.size != parts.first().totalParts) return SmsJobStatus.SUBMITTED
        if (parts.any { it.sentResult == "FAILED" }) return SmsJobStatus.FAILED
        if (parts.any { it.deliveryResult == "UNKNOWN" }) return SmsJobStatus.UNKNOWN
        if (parts.all { it.deliveryResult == "DELIVERED" }) return SmsJobStatus.DELIVERED
        if (parts.all { it.sentResult == "SENT" || it.deliveryResult == "DELIVERED" }) return SmsJobStatus.SENT
        return SmsJobStatus.SUBMITTED
    }
}
