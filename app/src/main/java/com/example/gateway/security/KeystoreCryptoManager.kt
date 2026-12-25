package com.example.gateway.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts device bearer tokens, signing secrets, and customer API keys at rest
 * using hardware-backed Android Keystore AES-256-GCM keys when available.
 */
class KeystoreCryptoManager internal constructor(private val testKeyProvider: (() -> SecretKey)?) {
    constructor() : this(null)

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "alo_gateway_aes_master_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val IV_SEPARATOR = ":"
    }

    private fun getOrCreateKey(): SecretKey {
        testKeyProvider?.let { return it() }
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) {
            return existing.secretKey
        }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    fun encrypt(plaintext: String): String {
        if (plaintext.isEmpty()) return ""
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            val ciphertext = Base64.encodeToString(
                cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8)),
                Base64.NO_WRAP
            )
            return "$iv$IV_SEPARATOR$ciphertext"
        } catch (ex: Exception) {
            throw IllegalStateException("Secure credential storage unavailable; re-enter credentials after Keystore recovery", ex)
        }
    }

    // Single-entry memo: DataStore re-emits the same ciphertext on unrelated
    // preference changes, and configFlow mapping previously paid a Keystore IPC
    // decrypt per credential per emission. Ciphertext equality is the cache key,
    // so a rotated/replaced credential can never hit a stale entry.
    private val cacheLock = Any()
    @Volatile private var cachedCiphertext: String? = null
    @Volatile private var cachedPlaintext: String = ""

    /**
     * Decrypts distinguishing three states callers must not conflate:
     *  - success with "" (nothing stored),
     *  - success with the plaintext (stored and readable), and
     *  - failure (legacy RAW: value, malformed ciphertext, corrupted data, or an
     *    invalidated/unavailable Keystore key) — surfaced via [Result.isFailure]
     *    so UI/audit can say "stored credential unreadable" instead of the
     *    misleading "not configured".
     * Failure messages are fixed strings and never contain credential material.
     */
    fun decryptResult(stored: String): Result<String> {
        if (stored.isEmpty()) return Result.success("")
        // Old test fallback values are never accepted as credentials in production.
        if (stored.startsWith("RAW:")) {
            return Result.failure(IllegalArgumentException("Legacy plaintext credential rejected"))
        }
        val parts = stored.split(IV_SEPARATOR, limit = 2)
        if (parts.size != 2) {
            return Result.failure(IllegalArgumentException("Malformed stored credential"))
        }
        synchronized(cacheLock) {
            if (stored == cachedCiphertext) return Result.success(cachedPlaintext)
        }
        return try {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val encryptedBytes = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            val plaintext = String(cipher.doFinal(encryptedBytes), StandardCharsets.UTF_8)
            synchronized(cacheLock) {
                cachedCiphertext = stored
                cachedPlaintext = plaintext
            }
            Result.success(plaintext)
        } catch (ex: Exception) {
            Result.failure(IllegalStateException("Stored credential could not be decrypted", ex))
        }
    }

    /** Legacy-compatible wrapper: failure collapses to "" (see [decryptResult]). */
    fun decrypt(stored: String): String = decryptResult(stored).getOrDefault("")

    fun computeHmacSha256(secret: String, payload: String): String {
        if (secret.isBlank()) return ""
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(payload.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun sha256Prefix(value: String, length: Int = 12): String {
        if (value.isBlank()) return "none"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(length)
    }

    fun maskCredential(secret: String): String {
        if (secret.isBlank()) return "Not configured"
        if (secret.length <= 8) return "••••••••"
        return "${secret.take(4)}••••${secret.takeLast(4)}"
    }
}
