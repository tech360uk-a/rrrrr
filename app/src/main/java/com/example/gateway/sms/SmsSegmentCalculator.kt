package com.example.gateway.sms

import android.telephony.SmsMessage

data class SmsSegmentInfo(
    val segmentCount: Int,
    val isUnicode: Boolean,
    val charCount: Int,
    val remainingInCurrentSegment: Int
)

data class BatchRecipientParseResult(
    val validRecipients: List<String>,
    val invalidTokens: List<String>,
    val duplicateCount: Int
)

object SmsSegmentCalculator {

    private val E164_REGEX = Regex("^\\+?[1-9]\\d{6,14}$")

    fun parseRecipientBatch(rawInput: String): BatchRecipientParseResult {
        val tokens = rawInput.split('\n', ',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val seen = linkedSetOf<String>()
        val valid = mutableListOf<String>()
        val invalid = mutableListOf<String>()
        var duplicates = 0

        for (token in tokens) {
            val normalized = normalizePhoneNumber(token)
            if (E164_REGEX.matches(normalized)) {
                if (seen.add(normalized)) {
                    valid.add(normalized)
                } else {
                    duplicates++
                }
            } else {
                invalid.add(token)
            }
        }
        return BatchRecipientParseResult(
            validRecipients = valid,
            invalidTokens = invalid,
            duplicateCount = duplicates
        )
    }

    fun analyze(text: String): SmsSegmentInfo {
        if (text.isEmpty()) {
            return SmsSegmentInfo(
                segmentCount = 0,
                isUnicode = false,
                charCount = 0,
                remainingInCurrentSegment = 160
            )
        }
        val calculated = runCatching { SmsMessage.calculateLength(text, false) }.getOrNull()
        if (calculated != null && calculated.size >= 4) {
            val segments = calculated[0].coerceAtLeast(1)
            val codeUnits = calculated[1]
            val remaining = calculated[2]
            val isUnicode = calculated[3] == SmsMessage.ENCODING_16BIT
            return SmsSegmentInfo(
                segmentCount = segments,
                isUnicode = isUnicode,
                charCount = codeUnits,
                remainingInCurrentSegment = remaining
            )
        }
        // Fallback calculation for non-Android JVM unit tests
        val isUnicode = text.any { it.code > 127 }
        val singleLimit = if (isUnicode) 70 else 160
        val multiLimit = if (isUnicode) 67 else 153
        val len = text.length
        val segments = if (len <= singleLimit) 1 else ((len + multiLimit - 1) / multiLimit)
        val capacity = if (segments == 1) singleLimit else segments * multiLimit
        return SmsSegmentInfo(
            segmentCount = segments,
            isUnicode = isUnicode,
            charCount = len,
            remainingInCurrentSegment = (capacity - len).coerceAtLeast(0)
        )
    }

    fun normalizePhoneNumber(raw: String): String {
        val trimmed = raw.trim()
        val hasPlus = trimmed.startsWith("+")
        val digits = trimmed.filter { it.isDigit() }
        return if (hasPlus) "+$digits" else digits
    }

    fun isValidPhoneNumber(raw: String): Boolean {
        val normalized = normalizePhoneNumber(raw)
        return E164_REGEX.matches(normalized)
    }

    fun computeRetryBackoffMillis(retryCount: Int): Long {
        val exponent = retryCount.coerceIn(0, 6)
        // 15s, 30s, 60s, 120s, 240s, 480s, 960s
        return 15_000L * (1L shl exponent)
    }
}
