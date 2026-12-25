package com.example.gateway.data.local

/**
 * Strictly separates message lifecycle states per ALO Labs architecture:
 * ACCEPTED (local queue) != SUBMITTED (handed to modem) != SENT (carrier radio ack)
 * != DELIVERED (carrier delivery report PDU).
 */
enum class SmsJobStatus(val apiValue: String, val displayLabel: String) {
    QUEUED("queued", "Queued"),
    ACCEPTED("accepted", "Accepted"),
    SUBMITTED("submitted", "Submitted"),
    IN_FLIGHT("in_flight", "Submitting"),
    SENT("sent", "Sent"),
    DELIVERED("delivered", "Delivered"),
    FAILED("failed", "Failed"),
    UNKNOWN("unknown", "Unknown"),
    RATE_LIMITED("rate_limited", "Rate Limited");

    companion object {
        fun fromString(value: String): SmsJobStatus =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) || it.apiValue.equals(value, ignoreCase = true) }
                ?: UNKNOWN
    }
}

enum class AuditSeverity {
    INFO,
    WARN,
    ERROR
}
