package com.example.gateway.security

import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Optional httpSMS-compatible client-side End-to-End Encryption (E2EE) using
 * PBKDF2-HMAC-SHA256 key derivation and AES-256-GCM.
 *
 * Payload formats:
 *  - v2 (current): "e2ee:v2:<iterations>:<base64_salt>:<base64_iv>:<base64_ciphertext>"
 *    — KDF parameters travel with the payload, so the iteration count can be
 *    raised safely in future versions. [CURRENT_ITERATIONS] follows current OWASP
 *    guidance for PBKDF2-HMAC-SHA256.
 *  - v1 (legacy): "e2ee:v1:<base64_salt>:<base64_iv>:<base64_ciphertext>" with a
 *    fixed 65,536 iterations. Still decryptable so in-flight/queued legacy
 *    payloads remain readable; new encryptions always emit v2.
 */
object E2eeCipher {

    private const val PREFIX_V1 = "e2ee:v1:"
    private const val PREFIX_V2 = "e2ee:v2:"
    private const val LEGACY_ITERATIONS = 65_536
    private const val CURRENT_ITERATIONS = 600_000
    private const val MAX_ACCEPTED_ITERATIONS = 2_000_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    private val random = SecureRandom()

    fun isEncryptedPayload(value: String): Boolean =
        value.startsWith(PREFIX_V1) || value.startsWith(PREFIX_V2)

    fun encrypt(plaintext: String, passphrase: String): String {
        require(passphrase.isNotBlank()) { "E2EE passphrase cannot be blank." }
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val key = deriveKey(passphrase, salt, CURRENT_ITERATIONS)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))

        val b64Salt = salt.toByteString().base64()
        val b64Iv = iv.toByteString().base64()
        val b64Ct = ciphertext.toByteString().base64()
        return "$PREFIX_V2$CURRENT_ITERATIONS:$b64Salt:$b64Iv:$b64Ct"
    }

    fun decrypt(payload: String, passphrase: String): Result<String> = runCatching {
        require(passphrase.isNotBlank()) { "E2EE passphrase is not configured." }
        val (iterations, salt, iv, ciphertext) = when {
            payload.startsWith(PREFIX_V2) -> {
                val parts = payload.removePrefix(PREFIX_V2).split(":")
                require(parts.size == 4) { "Malformed E2EE v2 payload structure." }
                val iterations = parts[0].toIntOrNull()
                    ?: error("Invalid E2EE iteration count")
                require(iterations in 1..MAX_ACCEPTED_ITERATIONS) {
                    "E2EE iteration count out of accepted range."
                }
                ParsedPayload(
                    iterations = iterations,
                    salt = parts[1].decodeBase64()?.toByteArray() ?: error("Invalid base64 salt"),
                    iv = parts[2].decodeBase64()?.toByteArray() ?: error("Invalid base64 IV"),
                    ciphertext = parts[3].decodeBase64()?.toByteArray()
                        ?: error("Invalid base64 ciphertext")
                )
            }
            payload.startsWith(PREFIX_V1) -> {
                val parts = payload.removePrefix(PREFIX_V1).split(":")
                require(parts.size == 3) { "Malformed E2EE payload structure." }
                ParsedPayload(
                    iterations = LEGACY_ITERATIONS,
                    salt = parts[0].decodeBase64()?.toByteArray() ?: error("Invalid base64 salt"),
                    iv = parts[1].decodeBase64()?.toByteArray() ?: error("Invalid base64 IV"),
                    ciphertext = parts[2].decodeBase64()?.toByteArray()
                        ?: error("Invalid base64 ciphertext")
                )
            }
            else -> error("Payload does not have a supported E2EE version header.")
        }

        val key = deriveKey(passphrase, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
    }

    private data class ParsedPayload(
        val iterations: Int,
        val salt: ByteArray,
        val iv: ByteArray,
        val ciphertext: ByteArray
    )

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_BITS)
        val bytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }
}
