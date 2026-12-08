package com.example.gateway.otp

data class EmailVerificationResult(
    val normalizedEmail: String,
    val isValidSyntax: Boolean,
    val isDisposable: Boolean,
    val suggestedCorrection: String? = null,
    val reason: String? = null
)

/**
 * Lightweight pre-send email hygiene & syntax verifier inspired by open-source email checks
 * (prevents wasted SMTP retries on mistyped or disposable student email addresses).
 */
object EmailSyntaxVerifier {

    private val EMAIL_REGEX = Regex(
        "^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,24}$"
    )

    private val DISPOSABLE_DOMAINS = setOf(
        "mailinator.com", "guerrillamail.com", "10minutemail.com", "tempmail.com",
        "yopmail.com", "trashmail.com", "throwawaymail.com", "sharklasers.com"
    )

    private val COMMON_DOMAIN_TYPOS = mapOf(
        "gmial.com" to "gmail.com",
        "gmal.com" to "gmail.com",
        "gamil.com" to "gmail.com",
        "gmail.con" to "gmail.com",
        "yaho.com" to "yahoo.com",
        "yahooo.com" to "yahoo.com",
        "outlok.com" to "outlook.com",
        "hotmal.com" to "hotmail.com"
    )

    fun inspect(rawEmail: String): EmailVerificationResult {
        val normalized = rawEmail.trim().lowercase()
        if (normalized.isBlank() || !EMAIL_REGEX.matches(normalized)) {
            return EmailVerificationResult(
                normalizedEmail = normalized,
                isValidSyntax = false,
                isDisposable = false,
                reason = "Invalid email format"
            )
        }
        val local = normalized.substringBefore('@')
        val domain = normalized.substringAfter('@')
        if (local.startsWith('.') || local.endsWith('.') || local.contains("..")) {
            return EmailVerificationResult(
                normalizedEmail = normalized,
                isValidSyntax = false,
                isDisposable = false,
                reason = "Malformed local address"
            )
        }
        val typoFix = COMMON_DOMAIN_TYPOS[domain]?.let { "$local@$it" }
        val disposable = domain in DISPOSABLE_DOMAINS
        val reason = when {
            disposable -> "Disposable email domain blocked"
            typoFix != null -> "Possible domain typo (did you mean $typoFix?)"
            else -> null
        }
        return EmailVerificationResult(
            normalizedEmail = normalized,
            isValidSyntax = true,
            isDisposable = disposable,
            suggestedCorrection = typoFix,
            reason = reason
        )
    }
}
