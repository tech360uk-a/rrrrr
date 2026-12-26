package com.example.gateway.security

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.SecureRandom
import java.util.UUID

private val Context.gatewayDataStore: DataStore<Preferences> by preferencesDataStore(name = "alo_gateway_secure_prefs")

enum class EnrollmentStatus(val label: String) {
    UNENROLLED("Unenrolled"),
    ACTIVE("Active"),
    PAUSED("Paused"),
    SUSPENDED("Suspended"),
    REVOKED("Revoked")
}

enum class AuthHeaderScheme(val label: String, val headerName: String) {
    BEARER("Authorization: Bearer", "Authorization"),
    X_API_KEY("X-API-Key Header", "X-API-Key"),
    X_ALO_AUTH("X-ALO-Auth-Token", "X-ALO-Auth-Token");

    fun formatHeaderValue(token: String): String = when (this) {
        BEARER -> "Bearer $token"
        X_API_KEY -> token
        X_ALO_AUTH -> token
    }

    companion object {
        fun fromStored(name: String?): AuthHeaderScheme {
            return entries.firstOrNull { it.name == name } ?: BEARER
        }
    }
}

enum class BackendPlatformMode(
    val label: String,
    val defaultHealthPath: String,
    val defaultPairingClaimPath: String,
    val defaultEnrollmentPath: String
) {
    INDEPENDENT_PLATFORM(
        label = "Standalone Platform (platform/)",
        defaultHealthPath = "/health",
        defaultPairingClaimPath = "/api/v1/pairing-sessions/claim",
        defaultEnrollmentPath = "/api/internal/communication/devices/enroll"
    ),
    ALO_CLUSTER(
        label = "ALO Communication API (/api/communication/v1)",
        defaultHealthPath = "/api/communication/v1/health",
        defaultPairingClaimPath = "/api/v1/pairing-sessions/claim",
        defaultEnrollmentPath = "/api/internal/communication/devices/enroll"
    );

    companion object {
        fun fromStored(name: String?): BackendPlatformMode {
            return entries.firstOrNull { it.name == name } ?: INDEPENDENT_PLATFORM
        }
    }
}

data class GatewayConfig(
    val serverBaseUrl: String = "",
    val deviceId: String = "",
    val deviceName: String = "${Build.MANUFACTURER} ${Build.MODEL}",
    val organizationId: String = "",
    val enrollmentStatus: EnrollmentStatus = EnrollmentStatus.UNENROLLED,
    val hasDeviceToken: Boolean = false,
    val maskedDeviceToken: String = "Not enrolled",
    val deviceTokenFingerprint: String = "none",
    val hasDeviceSecret: Boolean = false,
    val maskedDeviceSecret: String = "Not generated",
    val deviceSecretFingerprint: String = "none",
    val hasPublicApiKey: Boolean = false,
    val maskedPublicApiKey: String = "Not configured",
    val publicApiKeyFingerprint: String = "none",
    val publicApiKeyUpdatedAt: Long = 0L,
    val hasSecondaryApiKey: Boolean = false,
    val maskedSecondaryApiKey: String = "Not configured",
    val secondaryApiKeyFingerprint: String = "none",
    val authHeaderScheme: AuthHeaderScheme = AuthHeaderScheme.BEARER,
    val authEndpointPath: String = "/health",
    val lastAuthCheckAt: Long = 0L,
    val lastAuthCheckOk: Boolean? = null,
    val lastAuthCheckMessage: String? = null,
    val tokenExpiresAt: Long = 0L,
    val lastRotatedAt: Long = 0L,
    val lastHeartbeatAt: Long = 0L,
    val lastHeartbeatOk: Boolean? = null,
    val lastHeartbeatError: String? = null,
    val pollingIntervalSeconds: Int = 15,
    val heartbeatIntervalSeconds: Int = 30,
    val maxMessagesPerMinute: Int = 20,
    val maxMessagesPerHour: Int = 300,
    val forwardInboundSms: Boolean = true,
    val preferredSimSubscriptionId: Int = -1,
    val isGatewayRunning: Boolean = false,
    // Standalone free httpSMS-compatible local gateway + E2EE settings
    val localServerEnabled: Boolean = false,
    val localServerPort: Int = 8080,
    val hasLocalServerApiKey: Boolean = false,
    val maskedLocalServerApiKey: String = "Not generated",
    val e2eeEnabled: Boolean = false,
    val hasE2eePassphrase: Boolean = false,
    val mqttEnabled: Boolean = false,
    val mqttHost: String = "",
    val mqttPort: Int = 8883,
    val mqttUseTls: Boolean = true,
    val mqttClientId: String = "",
    val mqttUsername: String = "",
    val hasMqttPassword: Boolean = false,
    val mqttTopicPrefix: String = "alo/gateway",
    val mqttPublishSimTelemetry: Boolean = true,
    val mqttPublishDeliveryReports: Boolean = true,
    val mqttQos: Int = 1,
    val mqttLastPublishedAt: Long = 0L,
    val mqttLastPublishOk: Boolean? = null,
    val mqttLastError: String? = null,
    val manualSimNumbers: Map<Int, String> = emptyMap(),
    val backendPlatformMode: BackendPlatformMode = BackendPlatformMode.INDEPENDENT_PLATFORM,
    val healthEndpointPath: String = "/health",
    val pairingClaimPath: String = "/api/v1/pairing-sessions/claim",
    val enrollmentPath: String = "/api/internal/communication/devices/enroll",
    val lastEndpointCheckAt: Long = 0L,
    val lastEndpointCheckOk: Boolean? = null,
    val lastEndpointCheckMessage: String? = null,
    val lastEndpointLatencyMs: Long = 0L,
    val autoCheckUpdates: Boolean = true,
    val lastUpdateCheckAt: Long = 0L,
    val customUpdateUrl: String = ""
)

class GatewayPreferencesStore(
    private val context: Context,
    private val crypto: KeystoreCryptoManager
) {
    private object Keys {
        val SERVER_BASE_URL = stringPreferencesKey("server_base_url")
        val DEVICE_ID = stringPreferencesKey("device_id")
        val DEVICE_NAME = stringPreferencesKey("device_name")
        val ORGANIZATION_ID = stringPreferencesKey("organization_id")
        val ENROLLMENT_STATUS = stringPreferencesKey("enrollment_status")
        val ENC_DEVICE_TOKEN = stringPreferencesKey("enc_device_token")
        val ENC_DEVICE_SECRET = stringPreferencesKey("enc_device_secret")
        val ENC_PUBLIC_API_KEY = stringPreferencesKey("enc_public_api_key")
        val TOKEN_EXPIRES_AT = longPreferencesKey("token_expires_at")
        val LAST_ROTATED_AT = longPreferencesKey("last_rotated_at")
        val LAST_HEARTBEAT_AT = longPreferencesKey("last_heartbeat_at")
        val LAST_HEARTBEAT_OK = booleanPreferencesKey("last_heartbeat_ok")
        val LAST_HEARTBEAT_ERROR = stringPreferencesKey("last_heartbeat_error")
        val POLL_INTERVAL_SEC = intPreferencesKey("poll_interval_sec")
        val HEARTBEAT_INTERVAL_SEC = intPreferencesKey("heartbeat_interval_sec")
        val MAX_PER_MINUTE = intPreferencesKey("max_per_minute")
        val MAX_PER_HOUR = intPreferencesKey("max_per_hour")
        val FORWARD_INBOUND = booleanPreferencesKey("forward_inbound")
        val PREFERRED_SIM_SUB_ID = intPreferencesKey("preferred_sim_sub_id")
        val IS_GATEWAY_RUNNING = booleanPreferencesKey("is_gateway_running")

        val LOCAL_SERVER_ENABLED = booleanPreferencesKey("local_server_enabled")
        val LOCAL_SERVER_PORT = intPreferencesKey("local_server_port")
        val ENC_LOCAL_API_KEY = stringPreferencesKey("enc_local_api_key")
        val E2EE_ENABLED = booleanPreferencesKey("e2ee_enabled")
        val ENC_E2EE_PASSPHRASE = stringPreferencesKey("enc_e2ee_passphrase")

        val MQTT_ENABLED = booleanPreferencesKey("mqtt_enabled")
        val MQTT_HOST = stringPreferencesKey("mqtt_host")
        val MQTT_PORT = intPreferencesKey("mqtt_port")
        val MQTT_USE_TLS = booleanPreferencesKey("mqtt_use_tls")
        val MQTT_CLIENT_ID = stringPreferencesKey("mqtt_client_id")
        val MQTT_USERNAME = stringPreferencesKey("mqtt_username")
        val ENC_MQTT_PASSWORD = stringPreferencesKey("enc_mqtt_password")
        val MQTT_TOPIC_PREFIX = stringPreferencesKey("mqtt_topic_prefix")
        val MQTT_PUBLISH_SIM_TELEMETRY = booleanPreferencesKey("mqtt_publish_sim_telemetry")
        val MQTT_PUBLISH_DELIVERY_REPORTS = booleanPreferencesKey("mqtt_publish_delivery_reports")
        val MQTT_QOS = intPreferencesKey("mqtt_qos")
        val MQTT_LAST_PUBLISHED_AT = longPreferencesKey("mqtt_last_published_at")
        val MQTT_LAST_PUBLISH_OK = booleanPreferencesKey("mqtt_last_publish_ok")
        val MQTT_LAST_ERROR = stringPreferencesKey("mqtt_last_error")

        val PUBLIC_API_KEY_UPDATED_AT = longPreferencesKey("public_api_key_updated_at")
        val ENC_SECONDARY_API_KEY = stringPreferencesKey("enc_secondary_api_key")
        val AUTH_HEADER_SCHEME = stringPreferencesKey("auth_header_scheme")
        val AUTH_ENDPOINT_PATH = stringPreferencesKey("auth_endpoint_path")
        val LAST_AUTH_CHECK_AT = longPreferencesKey("last_auth_check_at")
        val LAST_AUTH_CHECK_OK = booleanPreferencesKey("last_auth_check_ok")
        val LAST_AUTH_CHECK_MSG = stringPreferencesKey("last_auth_check_msg")
        val ENC_MANUAL_SIM_NUMBERS = stringPreferencesKey("enc_manual_sim_numbers")
        val BACKEND_PLATFORM_MODE = stringPreferencesKey("backend_platform_mode")
        val HEALTH_ENDPOINT_PATH = stringPreferencesKey("health_endpoint_path")
        val PAIRING_CLAIM_PATH = stringPreferencesKey("pairing_claim_path")
        val ENROLLMENT_PATH = stringPreferencesKey("enrollment_path")
        val LAST_ENDPOINT_CHECK_AT = longPreferencesKey("last_endpoint_check_at")
        val LAST_ENDPOINT_CHECK_OK = booleanPreferencesKey("last_endpoint_check_ok")
        val LAST_ENDPOINT_CHECK_MSG = stringPreferencesKey("last_endpoint_check_msg")
        val LAST_ENDPOINT_LATENCY_MS = longPreferencesKey("last_endpoint_latency_ms")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val LAST_UPDATE_CHECK_AT = longPreferencesKey("last_update_check_at")
        val CUSTOM_UPDATE_URL = stringPreferencesKey("custom_update_url")
    }

    val configFlow: Flow<GatewayConfig> = context.gatewayDataStore.data.map { prefs ->
        val rawToken = crypto.decrypt(prefs[Keys.ENC_DEVICE_TOKEN].orEmpty())
        val rawSecret = crypto.decrypt(prefs[Keys.ENC_DEVICE_SECRET].orEmpty())
        val rawApiKey = crypto.decrypt(prefs[Keys.ENC_PUBLIC_API_KEY].orEmpty())
        val rawSecondaryKey = crypto.decrypt(prefs[Keys.ENC_SECONDARY_API_KEY].orEmpty())
        val rawLocalKey = crypto.decrypt(prefs[Keys.ENC_LOCAL_API_KEY].orEmpty())
        val rawE2ee = crypto.decrypt(prefs[Keys.ENC_E2EE_PASSPHRASE].orEmpty())
        val rawMqttPass = crypto.decrypt(prefs[Keys.ENC_MQTT_PASSWORD].orEmpty())
        val rawManualSims = crypto.decrypt(prefs[Keys.ENC_MANUAL_SIM_NUMBERS].orEmpty())
        val parsedManualSims = parseManualSimMap(rawManualSims)
        val authScheme = AuthHeaderScheme.fromStored(prefs[Keys.AUTH_HEADER_SCHEME])
        val statusName = prefs[Keys.ENROLLMENT_STATUS] ?: EnrollmentStatus.UNENROLLED.name
        val status = runCatching { EnrollmentStatus.valueOf(statusName) }
            .getOrDefault(EnrollmentStatus.UNENROLLED)

        GatewayConfig(
            serverBaseUrl = prefs[Keys.SERVER_BASE_URL].orEmpty(),
            deviceId = prefs[Keys.DEVICE_ID].orEmpty(),
            deviceName = prefs[Keys.DEVICE_NAME] ?: "${Build.MANUFACTURER} ${Build.MODEL}",
            organizationId = prefs[Keys.ORGANIZATION_ID].orEmpty(),
            enrollmentStatus = status,
            hasDeviceToken = rawToken.isNotBlank(),
            maskedDeviceToken = crypto.maskCredential(rawToken),
            deviceTokenFingerprint = crypto.sha256Prefix(rawToken),
            hasDeviceSecret = rawSecret.isNotBlank(),
            maskedDeviceSecret = crypto.maskCredential(rawSecret),
            deviceSecretFingerprint = crypto.sha256Prefix(rawSecret),
            hasPublicApiKey = rawApiKey.isNotBlank(),
            maskedPublicApiKey = crypto.maskCredential(rawApiKey),
            publicApiKeyFingerprint = crypto.sha256Prefix(rawApiKey),
            publicApiKeyUpdatedAt = prefs[Keys.PUBLIC_API_KEY_UPDATED_AT] ?: 0L,
            hasSecondaryApiKey = rawSecondaryKey.isNotBlank(),
            maskedSecondaryApiKey = crypto.maskCredential(rawSecondaryKey),
            secondaryApiKeyFingerprint = crypto.sha256Prefix(rawSecondaryKey),
            authHeaderScheme = authScheme,
            authEndpointPath = prefs[Keys.AUTH_ENDPOINT_PATH] ?: "/health",
            lastAuthCheckAt = prefs[Keys.LAST_AUTH_CHECK_AT] ?: 0L,
            lastAuthCheckOk = prefs[Keys.LAST_AUTH_CHECK_OK],
            lastAuthCheckMessage = prefs[Keys.LAST_AUTH_CHECK_MSG],
            tokenExpiresAt = prefs[Keys.TOKEN_EXPIRES_AT] ?: 0L,
            lastRotatedAt = prefs[Keys.LAST_ROTATED_AT] ?: 0L,
            lastHeartbeatAt = prefs[Keys.LAST_HEARTBEAT_AT] ?: 0L,
            lastHeartbeatOk = prefs[Keys.LAST_HEARTBEAT_OK],
            lastHeartbeatError = prefs[Keys.LAST_HEARTBEAT_ERROR],
            pollingIntervalSeconds = prefs[Keys.POLL_INTERVAL_SEC] ?: 15,
            heartbeatIntervalSeconds = prefs[Keys.HEARTBEAT_INTERVAL_SEC] ?: 30,
            maxMessagesPerMinute = prefs[Keys.MAX_PER_MINUTE] ?: 20,
            maxMessagesPerHour = prefs[Keys.MAX_PER_HOUR] ?: 300,
            forwardInboundSms = prefs[Keys.FORWARD_INBOUND] ?: true,
            preferredSimSubscriptionId = prefs[Keys.PREFERRED_SIM_SUB_ID] ?: -1,
            isGatewayRunning = prefs[Keys.IS_GATEWAY_RUNNING] ?: false,
            localServerEnabled = prefs[Keys.LOCAL_SERVER_ENABLED] ?: false,
            localServerPort = prefs[Keys.LOCAL_SERVER_PORT] ?: 8080,
            hasLocalServerApiKey = rawLocalKey.isNotBlank(),
            maskedLocalServerApiKey = crypto.maskCredential(rawLocalKey),
            e2eeEnabled = prefs[Keys.E2EE_ENABLED] ?: false,
            hasE2eePassphrase = rawE2ee.isNotBlank(),
            mqttEnabled = prefs[Keys.MQTT_ENABLED] ?: false,
            mqttHost = prefs[Keys.MQTT_HOST].orEmpty(),
            mqttPort = prefs[Keys.MQTT_PORT] ?: 8883,
            mqttUseTls = prefs[Keys.MQTT_USE_TLS] ?: true,
            mqttClientId = prefs[Keys.MQTT_CLIENT_ID].orEmpty(),
            mqttUsername = prefs[Keys.MQTT_USERNAME].orEmpty(),
            hasMqttPassword = rawMqttPass.isNotBlank(),
            mqttTopicPrefix = prefs[Keys.MQTT_TOPIC_PREFIX] ?: "alo/gateway",
            mqttPublishSimTelemetry = prefs[Keys.MQTT_PUBLISH_SIM_TELEMETRY] ?: true,
            mqttPublishDeliveryReports = prefs[Keys.MQTT_PUBLISH_DELIVERY_REPORTS] ?: true,
            mqttQos = (prefs[Keys.MQTT_QOS] ?: 1).coerceIn(0, 1),
            mqttLastPublishedAt = prefs[Keys.MQTT_LAST_PUBLISHED_AT] ?: 0L,
            mqttLastPublishOk = prefs[Keys.MQTT_LAST_PUBLISH_OK],
            mqttLastError = prefs[Keys.MQTT_LAST_ERROR],
            manualSimNumbers = parsedManualSims,
            backendPlatformMode = BackendPlatformMode.fromStored(prefs[Keys.BACKEND_PLATFORM_MODE]),
            healthEndpointPath = prefs[Keys.HEALTH_ENDPOINT_PATH] ?: "/health",
            pairingClaimPath = prefs[Keys.PAIRING_CLAIM_PATH] ?: "/api/v1/pairing-sessions/claim",
            enrollmentPath = prefs[Keys.ENROLLMENT_PATH] ?: "/api/internal/communication/devices/enroll",
            lastEndpointCheckAt = prefs[Keys.LAST_ENDPOINT_CHECK_AT] ?: 0L,
            lastEndpointCheckOk = prefs[Keys.LAST_ENDPOINT_CHECK_OK],
            lastEndpointCheckMessage = prefs[Keys.LAST_ENDPOINT_CHECK_MSG],
            lastEndpointLatencyMs = prefs[Keys.LAST_ENDPOINT_LATENCY_MS] ?: 0L,
            autoCheckUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: true,
            lastUpdateCheckAt = prefs[Keys.LAST_UPDATE_CHECK_AT] ?: 0L,
            customUpdateUrl = prefs[Keys.CUSTOM_UPDATE_URL].orEmpty()
        )
    }

    suspend fun ensureDeviceId(): String {
        val existing = context.gatewayDataStore.data.first()[Keys.DEVICE_ID]
        if (!existing.isNullOrBlank()) return existing
        val generated = "alo-and-${UUID.randomUUID().toString().take(12)}"
        context.gatewayDataStore.edit { it[Keys.DEVICE_ID] = generated }
        return generated
    }

    suspend fun ensureLocalServerApiKey(): String {
        val existing = getDecryptedLocalServerApiKey()
        if (existing.isNotBlank()) return existing
        return rotateLocalServerApiKey()
    }

    suspend fun rotateLocalServerApiKey(): String {
        val randomBytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val token = "alo_gw_" + randomBytes.joinToString("") { "%02x".format(it) }
        context.gatewayDataStore.edit { prefs ->
            prefs[Keys.ENC_LOCAL_API_KEY] = crypto.encrypt(token)
        }
        return token
    }

    suspend fun getDecryptedLocalServerApiKey(): String {
        val enc = context.gatewayDataStore.data.first()[Keys.ENC_LOCAL_API_KEY].orEmpty()
        return crypto.decrypt(enc)
    }

    suspend fun setLocalServerConfig(enabled: Boolean, port: Int) {
        context.gatewayDataStore.edit { prefs ->
            prefs[Keys.LOCAL_SERVER_ENABLED] = enabled
            prefs[Keys.LOCAL_SERVER_PORT] = port.coerceIn(1024, 65535)
        }
    }

    suspend fun saveE2eeSettings(enabled: Boolean, passphrase: String?) {
        context.gatewayDataStore.edit { prefs ->
            prefs[Keys.E2EE_ENABLED] = enabled
            if (passphrase != null) {
                if (passphrase.isBlank()) {
                    prefs.remove(Keys.ENC_E2EE_PASSPHRASE)
                } else {
                    prefs[Keys.ENC_E2EE_PASSPHRASE] = crypto.encrypt(passphrase)
                }
            }
        }
    }

    suspend fun getDecryptedE2eePassphrase(): String {
        val enc = context.gatewayDataStore.data.first()[Keys.ENC_E2EE_PASSPHRASE].orEmpty()
        return crypto.decrypt(enc)
    }

    /** Purge legacy plaintext fallback values; operators must re-enter these credentials. */
    suspend fun purgeLegacyPlaintextCredentials() {
        context.gatewayDataStore.edit { prefs ->
            listOf(Keys.ENC_DEVICE_TOKEN, Keys.ENC_DEVICE_SECRET, Keys.ENC_PUBLIC_API_KEY,
                Keys.ENC_LOCAL_API_KEY, Keys.ENC_E2EE_PASSPHRASE).forEach { key ->
                if (prefs[key]?.startsWith("RAW:") == true) prefs.remove(key)
            }
        }
    }

    suspend fun getDecryptedDeviceToken(): String {
        val enc = context.gatewayDataStore.data.first()[Keys.ENC_DEVICE_TOKEN].orEmpty()
        return crypto.decrypt(enc)
    }

    suspend fun getDecryptedDeviceSecret(): String {
        val enc = context.gatewayDataStore.data.first()[Keys.ENC_DEVICE_SECRET].orEmpty()
        return crypto.decrypt(enc)
    }

    suspend fun getDecryptedPublicApiKey(): String {
        val enc = context.gatewayDataStore.data.first()[Keys.ENC_PUBLIC_API_KEY].orEmpty()
        return crypto.decrypt(enc)
    }

    suspend fun saveEnrollmentCredentials(
        deviceId: String,
        organizationId: String,
        deviceToken: String,
        deviceSecret: String,
        expiresAt: Long,
        status: EnrollmentStatus = EnrollmentStatus.ACTIVE
    ) {
        val encryptedToken = crypto.encrypt(deviceToken)
        val encryptedSecret = crypto.encrypt(deviceSecret)
        context.gatewayDataStore.edit { prefs ->
            prefs[Keys.DEVICE_ID] = deviceId
            prefs[Keys.ORGANIZATION_ID] = organizationId
            prefs[Keys.ENC_DEVICE_TOKEN] = encryptedToken
            prefs[Keys.ENC_DEVICE_SECRET] = encryptedSecret
            prefs[Keys.TOKEN_EXPIRES_AT] = expiresAt
            prefs[Keys.LAST_ROTATED_AT] = System.currentTimeMillis()
            prefs[Keys.ENROLLMENT_STATUS] = status.name
        }
    }

    /**
     * Generates a cryptographically random Device ID (if unset or forced) and a 256-bit
     * API secret key encrypted in Android Keystore for authenticated ALO CRM communication.
     */
    suspend fun generateAndStoreNodeCredentials(
        serverBaseUrl: String,
        deviceName: String,
        organizationId: String = "ALO_CRM",
        regenerateDeviceId: Boolean = false
    ): Triple<String, String, String> {
        val existingId = context.gatewayDataStore.data.first()[Keys.DEVICE_ID].orEmpty()
        val resolvedDeviceId = if (regenerateDeviceId || existingId.isBlank()) {
            "alo-and-${UUID.randomUUID().toString().take(12)}"
        } else {
            existingId
        }
        val secretBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val tokenBytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val apiSecret = "alo_sec_" + secretBytes.joinToString("") { "%02x".format(it) }
        val nodeToken = "alo_dev_" + tokenBytes.joinToString("") { "%02x".format(it) }
        val now = System.currentTimeMillis()

        val encryptedToken = crypto.encrypt(nodeToken)
        val encryptedSecret = crypto.encrypt(apiSecret)
        context.gatewayDataStore.edit { prefs ->
            prefs[Keys.SERVER_BASE_URL] = serverBaseUrl.trim().trimEnd('/')
            prefs[Keys.DEVICE_ID] = resolvedDeviceId
            if (deviceName.isNotBlank()) {
                prefs[Keys.DEVICE_NAME] = deviceName.trim()
            }
            prefs[Keys.ORGANIZATION_ID] = organizationId.ifBlank { "ALO_CRM" }
            prefs[Keys.ENC_DEVICE_TOKEN] = encryptedToken
            prefs[Keys.ENC_DEVICE_SECRET] = encryptedSecret
            prefs[Keys.TOKEN_EXPIRES_AT] = 0L
            prefs[Keys.LAST_ROTATED_AT] = now
            prefs[Keys.ENROLLMENT_STATUS] = EnrollmentStatus.ACTIVE.name
        }
        return Triple(resolvedDeviceId, nodeToken, apiSecret)
    }

    suspend fun updateRotatedToken(deviceToken: String, deviceSecret: String, expiresAt: Long) {
        val encryptedToken = crypto.encrypt(deviceToken)
        val encryptedSecret = if (deviceSecret.isNotBlank()) crypto.encrypt(deviceSecret) else null
        context.gatewayDataStore.edit { prefs ->
            prefs[Keys.ENC_DEVICE_TOKEN] = encryptedToken
            if (encryptedSecret != null) {
                prefs[Keys.ENC_DEVICE_SECRET] = encryptedSecret
            }
            prefs[Keys.TOKEN_EXPIRES_AT] = expiresAt
            prefs[Keys.LAST_ROTATED_AT] = System.currentTimeMillis()
        }
    }

    suspend fun clearEnrollmentCredentials(newStatus: EnrollmentStatus = EnrollmentStatus.REVOKED) {
        context.gatewayDataStore.edit { prefs ->
            prefs.remove(Keys.ENC_DEVICE_TOKEN)
            prefs.remove(Keys.ENC_DEVICE_SECRET)
            prefs[Keys.TOKEN_EXPIRES_AT] = 0L
            prefs[Keys.ENROLLMENT_STATUS] = newStatus.name
            prefs[Keys.IS_GATEWAY_RUNNING] = false
        }
    }

    suspend fun savePublicApiKey(apiKey: String) {
        context.gatewayDataStore.edit { prefs ->
            if (apiKey.isBlank()) {
                prefs.remove(Keys.ENC_PUBLIC_API_KEY)
                prefs[Keys.PUBLIC_API_KEY_UPDATED_AT] = 0L
            } else {
                prefs[Keys.ENC_PUBLIC_API_KEY] = crypto.encrypt(apiKey.trim())
                prefs[Keys.PUBLIC_API_KEY_UPDATED_AT] = System.currentTimeMillis()
            }
        }
    }

    suspend fun saveBackendAuthConfig(
        serverBaseUrl: String,
        authHeaderScheme: AuthHeaderScheme,
        authEndpointPath: String,
        primaryApiKey: String?,
        secondaryApiKey: String?
    ) {
        val now = System.currentTimeMillis()
        context.gatewayDataStore.edit { prefs ->
            prefs[Keys.SERVER_BASE_URL] = serverBaseUrl.trim().trimEnd('/')
            prefs[Keys.AUTH_HEADER_SCHEME] = authHeaderScheme.name
            val normalizedPath = authEndpointPath.trim().let { if (it.isBlank()) "/api/v1/health" else if (it.startsWith("/")) it else "/$it" }
            prefs[Keys.AUTH_ENDPOINT_PATH] = normalizedPath
            if (primaryApiKey != null) {
                if (primaryApiKey.isBlank()) {
                    prefs.remove(Keys.ENC_PUBLIC_API_KEY)
                    prefs[Keys.PUBLIC_API_KEY_UPDATED_AT] = 0L
                } else {
                    prefs[Keys.ENC_PUBLIC_API_KEY] = crypto.encrypt(primaryApiKey.trim())
                    prefs[Keys.PUBLIC_API_KEY_UPDATED_AT] = now
                }
            }
            if (secondaryApiKey != null) {
                if (secondaryApiKey.isBlank()) {
                    prefs.remove(Keys.ENC_SECONDARY_API_KEY)
                } else {
                    prefs[Keys.ENC_SECONDARY_API_KEY] = crypto.encrypt(secondaryApiKey.trim())
                }
            }
        }
    }

    suspend fun getDecryptedSecondaryApiKey(): String {
        val enc = context.gatewayDataStore.data.first()[Keys.ENC_SECONDARY_API_KEY].orEmpty()
        return crypto.decrypt(enc)
    }

    suspend fun clearAllApiAuthTokens() {
        context.gatewayDataStore.edit { prefs ->
            prefs.remove(Keys.ENC_PUBLIC_API_KEY)
            prefs.remove(Keys.ENC_SECONDARY_API_KEY)
            prefs[Keys.PUBLIC_API_KEY_UPDATED_AT] = 0L
            prefs.remove(Keys.LAST_AUTH_CHECK_OK)
            prefs.remove(Keys.LAST_AUTH_CHECK_MSG)
            prefs[Keys.LAST_AUTH_CHECK_AT] = 0L
        }
    }

    suspend fun recordAuthCheckResult(ok: Boolean, message: String) {
        context.gatewayDataStore.edit { prefs ->
            prefs[Keys.LAST_AUTH_CHECK_AT] = System.currentTimeMillis()
            prefs[Keys.LAST_AUTH_CHECK_OK] = ok
            prefs[Keys.LAST_AUTH_CHECK_MSG] = message
        }
    }

    suspend fun saveBackendEndpointConfig(
        serverBaseUrl: String,
        platformMode: BackendPlatformMode,
        healthEndpointPath: String,
        pairingClaimPath: String,
        enrollmentPath: String,
        clearCredentialsOnOriginChange: Boolean
    ) {
        context.gatewayDataStore.edit { prefs ->
            val cleanUrl = serverBaseUrl.trim().trimEnd('/')
            val previousUrl = prefs[Keys.SERVER_BASE_URL].orEmpty().trim().trimEnd('/')
            prefs[Keys.SERVER_BASE_URL] = cleanUrl
            prefs[Keys.BACKEND_PLATFORM_MODE] = platformMode.name
            val normHealth = normalizePath(healthEndpointPath, platformMode.defaultHealthPath)
            val normClaim = normalizePath(pairingClaimPath, platformMode.defaultPairingClaimPath)
            val normEnroll = normalizePath(enrollmentPath, platformMode.defaultEnrollmentPath)
            prefs[Keys.HEALTH_ENDPOINT_PATH] = normHealth
            prefs[Keys.AUTH_ENDPOINT_PATH] = normHealth
            prefs[Keys.PAIRING_CLAIM_PATH] = normClaim
            prefs[Keys.ENROLLMENT_PATH] = normEnroll

            if (clearCredentialsOnOriginChange && !previousUrl.equals(cleanUrl, ignoreCase = true)) {
                prefs.remove(Keys.ENC_DEVICE_TOKEN)
                prefs.remove(Keys.ENC_DEVICE_SECRET)
                prefs.remove(Keys.ENC_PUBLIC_API_KEY)
                prefs.remove(Keys.ENC_SECONDARY_API_KEY)
                prefs[Keys.TOKEN_EXPIRES_AT] = 0L
                prefs[Keys.ENROLLMENT_STATUS] = EnrollmentStatus.UNENROLLED.name
                prefs.remove(Keys.LAST_AUTH_CHECK_OK)
                prefs.remove(Keys.LAST_AUTH_CHECK_MSG)
                prefs[Keys.LAST_AUTH_CHECK_AT] = 0L
                prefs.remove(Keys.LAST_ENDPOINT_CHECK_OK)
                prefs.remove(Keys.LAST_ENDPOINT_CHECK_MSG)
                prefs[Keys.LAST_ENDPOINT_CHECK_AT] = 0L
                prefs[Keys.LAST_ENDPOINT_LATENCY_MS] = 0L
            }
        }
    }

    suspend fun recordEndpointCheckResult(ok: Boolean, latencyMs: Long, message: String) {
        context.gatewayDataStore.edit { prefs ->
            prefs[Keys.LAST_ENDPOINT_CHECK_AT] = System.currentTimeMillis()
            prefs[Keys.LAST_ENDPOINT_CHECK_OK] = ok
            prefs[Keys.LAST_ENDPOINT_LATENCY_MS] = latencyMs.coerceAtLeast(0L)
            prefs[Keys.LAST_ENDPOINT_CHECK_MSG] = message
        }
    }

    suspend fun saveUpdateSettings(autoCheckUpdates: Boolean, customUpdateUrl: String) {
        context.gatewayDataStore.edit { prefs ->
            prefs[Keys.AUTO_CHECK_UPDATES] = autoCheckUpdates
            prefs[Keys.CUSTOM_UPDATE_URL] = customUpdateUrl.trim()
        }
    }

    suspend fun recordUpdateCheckTimestamp() {
        context.gatewayDataStore.edit { prefs ->
            prefs[Keys.LAST_UPDATE_CHECK_AT] = System.currentTimeMillis()
        }
    }

    private fun normalizePath(raw: String, fallback: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return fallback
        return if (trimmed.startsWith("/")) trimmed else "/$trimmed"
    }

    fun generateSecureToken(prefix: String = "alo_tok"): String {
        val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        return "${prefix}_" + bytes.joinToString("") { "%02x".format(it) }
    }

    suspend fun updateServerSettings(
        baseUrl: String,
        deviceName: String,
        pollIntervalSec: Int,
        heartbeatIntervalSec: Int,
        maxPerMinute: Int,
        maxPerHour: Int,
        forwardInbound: Boolean
    ) {
        context.gatewayDataStore.edit { prefs ->
            prefs[Keys.SERVER_BASE_URL] = baseUrl.trim().trimEnd('/')
            prefs[Keys.DEVICE_NAME] = deviceName.trim()
            prefs[Keys.POLL_INTERVAL_SEC] = pollIntervalSec.coerceIn(5, 300)
            prefs[Keys.HEARTBEAT_INTERVAL_SEC] = heartbeatIntervalSec.coerceIn(10, 600)
            prefs[Keys.MAX_PER_MINUTE] = maxPerMinute.coerceIn(1, 120)
            prefs[Keys.MAX_PER_HOUR] = maxPerHour.coerceIn(1, 3600)
            prefs[Keys.FORWARD_INBOUND] = forwardInbound
        }
    }

    suspend fun updatePreferredSim(subscriptionId: Int) {
        context.gatewayDataStore.edit { it[Keys.PREFERRED_SIM_SUB_ID] = subscriptionId }
    }

    suspend fun updateEnrollmentStatus(status: EnrollmentStatus) {
        context.gatewayDataStore.edit { it[Keys.ENROLLMENT_STATUS] = status.name }
    }

    suspend fun updateGatewayRunning(running: Boolean) {
        context.gatewayDataStore.edit { it[Keys.IS_GATEWAY_RUNNING] = running }
    }

    suspend fun recordHeartbeatResult(ok: Boolean, error: String?) {
        context.gatewayDataStore.edit { prefs ->
            prefs[Keys.LAST_HEARTBEAT_AT] = System.currentTimeMillis()
            prefs[Keys.LAST_HEARTBEAT_OK] = ok
            if (error == null) {
                prefs.remove(Keys.LAST_HEARTBEAT_ERROR)
            } else {
                prefs[Keys.LAST_HEARTBEAT_ERROR] = error
            }
        }
    }

    suspend fun saveMqttConfig(
        enabled: Boolean,
        host: String,
        port: Int,
        useTls: Boolean,
        clientId: String,
        username: String,
        password: String?,
        topicPrefix: String,
        publishSimTelemetry: Boolean,
        publishDeliveryReports: Boolean,
        qos: Int
    ) {
        context.gatewayDataStore.edit { prefs ->
            prefs[Keys.MQTT_ENABLED] = enabled
            prefs[Keys.MQTT_HOST] = host.trim()
            prefs[Keys.MQTT_PORT] = port.coerceIn(1, 65535)
            prefs[Keys.MQTT_USE_TLS] = useTls
            prefs[Keys.MQTT_CLIENT_ID] = clientId.trim()
            prefs[Keys.MQTT_USERNAME] = username.trim()
            if (password != null) {
                if (password.isBlank()) {
                    prefs.remove(Keys.ENC_MQTT_PASSWORD)
                } else {
                    prefs[Keys.ENC_MQTT_PASSWORD] = crypto.encrypt(password)
                }
            }
            prefs[Keys.MQTT_TOPIC_PREFIX] = topicPrefix.trim().trim('/').ifBlank { "alo/gateway" }
            prefs[Keys.MQTT_PUBLISH_SIM_TELEMETRY] = publishSimTelemetry
            prefs[Keys.MQTT_PUBLISH_DELIVERY_REPORTS] = publishDeliveryReports
            prefs[Keys.MQTT_QOS] = qos.coerceIn(0, 1)
        }
    }

    suspend fun getDecryptedMqttPassword(): String {
        val enc = context.gatewayDataStore.data.first()[Keys.ENC_MQTT_PASSWORD].orEmpty()
        return crypto.decrypt(enc)
    }

    suspend fun recordMqttPublishResult(ok: Boolean, error: String?) {
        context.gatewayDataStore.edit { prefs ->
            prefs[Keys.MQTT_LAST_PUBLISHED_AT] = System.currentTimeMillis()
            prefs[Keys.MQTT_LAST_PUBLISH_OK] = ok
            if (error == null) {
                prefs.remove(Keys.MQTT_LAST_ERROR)
            } else {
                prefs[Keys.MQTT_LAST_ERROR] = error
            }
        }
    }

    suspend fun saveManualSimNumber(subscriptionId: Int, normalizedE164OrBlank: String) {
        context.gatewayDataStore.edit { prefs ->
            val current = parseManualSimMap(crypto.decrypt(prefs[Keys.ENC_MANUAL_SIM_NUMBERS].orEmpty())).toMutableMap()
            if (normalizedE164OrBlank.isBlank()) {
                current.remove(subscriptionId)
            } else {
                current[subscriptionId] = normalizedE164OrBlank.trim()
            }
            if (current.isEmpty()) {
                prefs.remove(Keys.ENC_MANUAL_SIM_NUMBERS)
            } else {
                val encoded = current.entries.joinToString(";") { "${it.key}=${it.value}" }
                prefs[Keys.ENC_MANUAL_SIM_NUMBERS] = crypto.encrypt(encoded)
            }
        }
    }

    private fun parseManualSimMap(raw: String): Map<Int, String> {
        if (raw.isBlank()) return emptyMap()
        return raw.split(";")
            .mapNotNull { entry ->
                val idx = entry.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val subId = entry.substring(0, idx).toIntOrNull() ?: return@mapNotNull null
                val value = entry.substring(idx + 1).trim()
                if (value.isBlank()) null else subId to value
            }
            .toMap()
    }
}
