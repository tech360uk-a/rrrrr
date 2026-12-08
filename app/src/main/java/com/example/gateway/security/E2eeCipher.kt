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
 * Provides optional httpSMS-compatible client-side End-to-End Encryption (E2EE)
 * using PBKDF2-HMAC-SHA256 key derivation and AES-256-GCM.
 * Payload format: "e2ee:v1:<base64_salt>:<base64_iv>:<base64_ciphertext>"
 */
object E2eeCipher {

    private const val PREFIX = "e2ee:v1:"
    private const val ITERATIONS = 65_536
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    private val random = SecureRandom()

    fun isEncryptedPayload(value: String): Boolean = value.startsWith(PREFIX)

    fun encrypt(plaintext: String, passphrase: String): String {
        require(passphrase.isNotBlank()) { "E2EE passphrase cannot be blank." }
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val key = deriveKey(passphrase, salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))

        val b64Salt = salt.toByteString().base64()
        val b64Iv = iv.toByteString().base64()
        val b64Ct = ciphertext.toByteString().base64()
        return "$PREFIX$b64Salt:$b64Iv:$b64Ct"
    }

    fun decrypt(payload: String, passphrase: String): Result<String> = runCatching {
        require(isEncryptedPayload(payload)) { "Payload does not have $PREFIX header." }
        require(passphrase.isNotBlank()) { "E2EE passphrase is not configured." }
        val parts = payload.removePrefix(PREFIX).split(":")
        require(parts.size == 3) { "Malformed E2EE payload structure." }

        val salt = parts[0].decodeBase64()?.toByteArray() ?: error("Invalid base64 salt")
        val iv = parts[1].decodeBase64()?.toByteArray() ?: error("Invalid base64 IV")
        val ciphertext = parts[2].decodeBase64()?.toByteArray() ?: error("Invalid base64 ciphertext")
        val key = deriveKey(passphrase, salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ITERATIONS, KEY_BITS)
        val bytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }
}
