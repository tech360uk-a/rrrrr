package com.example.gateway.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class AppReleaseInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256Hex: String,
    val releaseNotes: String = "",
    val mandatory: Boolean = false
)

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data class UpToDate(val currentVersionName: String, val currentVersionCode: Int) : AppUpdateState
    data class Unavailable(val reason: String) : AppUpdateState
    data class UpdateAvailable(val release: AppReleaseInfo) : AppUpdateState
    data class Downloading(val release: AppReleaseInfo, val progressPercent: Int) : AppUpdateState
    data class Verifying(val release: AppReleaseInfo) : AppUpdateState
    data class PermissionRequired(val release: AppReleaseInfo, val apkPath: String) : AppUpdateState
    data class ReadyToInstall(val release: AppReleaseInfo, val apkPath: String) : AppUpdateState
    data class Installing(val release: AppReleaseInfo) : AppUpdateState
    data object Installed : AppUpdateState
    data class Error(val message: String, val release: AppReleaseInfo? = null) : AppUpdateState
}

/**
 * Pure, testable helpers for validating release manifests, URLs, SHA-256 checksums,
 * and signing certificates before triggering an in-place Android upgrade.
 */
object AppUpdateVerifier {
    private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")
    private val jsonMapAdapter = Moshi.Builder().build().adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    )

    fun resolveUpdateEndpointUrl(serverBaseUrl: String, customUpdateUrl: String): String? {
        val override = customUpdateUrl.trim()
        if (override.isNotBlank()) {
            return override.takeIf { isValidHttpsUrl(it) }
        }
        val base = serverBaseUrl.trim().trimEnd('/')
        if (base.isBlank()) return null
        val candidate = "$base/api/v1/releases/latest"
        return candidate.takeIf { isValidHttpsUrl(it) }
    }

    fun isValidHttpsUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() &&
            uri.userInfo.isNullOrBlank()
    }

    fun isNewerUpdate(latestVersionCode: Int, currentVersionCode: Int): Boolean {
        return latestVersionCode > currentVersionCode
    }

    sealed interface ParseResult {
        data class Available(val release: AppReleaseInfo) : ParseResult
        data class UpToDate(val latestVersionCode: Int) : ParseResult
        data class Unavailable(val reason: String) : ParseResult
    }

    fun parseReleaseJson(rawBody: String, currentVersionCode: Int): ParseResult {
        val map = runCatching { jsonMapAdapter.fromJson(rawBody) }.getOrNull()
            ?: return ParseResult.Unavailable("Invalid update manifest JSON.")

        val available = (map["available"] as? Boolean) == true
        if (!available) {
            val reason = (map["reason"] as? String)?.trim().orEmpty()
                .ifBlank { "No verified signed release published yet." }
            return ParseResult.Unavailable(reason)
        }

        val versionCode = (map["versionCode"] as? Number)?.toInt() ?: -1
        val versionName = (map["versionName"] as? String)?.trim().orEmpty()
        val apkUrl = (map["apkUrl"] as? String)?.trim().orEmpty()
        val sha256 = (map["sha256"] as? String)?.trim()?.lowercase().orEmpty()
        val releaseNotes = (map["releaseNotes"] as? String)?.trim().orEmpty()
        val mandatory = (map["mandatory"] as? Boolean) == true

        if (versionCode <= 0 || versionName.isBlank()) {
            return ParseResult.Unavailable("Release manifest missing version metadata.")
        }
        if (!isValidHttpsUrl(apkUrl)) {
            return ParseResult.Unavailable("Rejected insecure or invalid APK URL (HTTPS required).")
        }
        if (!SHA256_HEX_REGEX.matches(sha256)) {
            return ParseResult.Unavailable("Rejected release without a valid 64-char SHA-256 checksum.")
        }
        if (!isNewerUpdate(versionCode, currentVersionCode)) {
            return ParseResult.UpToDate(versionCode)
        }

        return ParseResult.Available(
            AppReleaseInfo(
                versionCode = versionCode,
                versionName = versionName,
                apkUrl = apkUrl,
                sha256Hex = sha256,
                releaseNotes = releaseNotes,
                mandatory = mandatory
            )
        )
    }

    fun sha256HexOfBytes(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun sha256HexOfFile(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buffer)
                if (read <= 0) break
                md.update(buffer, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun hasMatchingSigningCert(installedCertSha256s: Set<String>, candidateCertSha256s: Set<String>): Boolean {
        if (installedCertSha256s.isEmpty() || candidateCertSha256s.isEmpty()) return false
        return installedCertSha256s.any { it in candidateCertSha256s }
    }
}

/**
 * Manages secure in-place self-updates for direct/sideloaded deployments:
 * 1. Fetches release metadata over HTTPS (`/api/v1/releases/latest`).
 * 2. Downloads APK strictly over HTTPS into `cacheDir/updates/`.
 * 3. Verifies SHA-256 digest, package name, strictly higher versionCode, and matching signing key.
 * 4. Installs in-place via [PackageInstaller] session API (with `USER_ACTION_NOT_REQUIRED` on
 *    Android 12+ where supported) so existing app data and Keystore tokens stay intact.
 *
 * Note: Google Play builds must NOT ship self-update APKs; this targets direct/enterprise installs.
 */
class AppUpdateManager(
    private val context: Context
) {
    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    private val updatesDir: File
        get() = File(context.cacheDir, "updates").apply { if (!exists()) mkdirs() }

    private val manifestClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    // APK downloads may redirect on GitHub Releases; enforce HTTPS-only on every hop.
    private val downloadClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(false)
        .addNetworkInterceptor { chain ->
            val req = chain.request()
            if (!req.url.isHttps || req.url.username.isNotEmpty() || req.url.password.isNotEmpty()) {
                throw SecurityException("Blocked non-HTTPS or credentialed redirect during APK download.")
            }
            chain.proceed(req)
        }
        .build()

    suspend fun checkForUpdates(
        serverBaseUrl: String,
        customUpdateUrl: String = "",
        silentIfUnconfigured: Boolean = false
    ): AppUpdateState = withContext(Dispatchers.IO) {
        val endpointUrl = AppUpdateVerifier.resolveUpdateEndpointUrl(serverBaseUrl, customUpdateUrl)
        if (endpointUrl == null) {
            val next = if (silentIfUnconfigured) {
                AppUpdateState.Idle
            } else {
                AppUpdateState.Unavailable("Configure your HTTPS backend URL or custom update manifest URL first.")
            }
            _state.value = next
            return@withContext next
        }

        _state.value = AppUpdateState.Checking
        val req = Request.Builder()
            .url(endpointUrl)
            .get()
            .header("Accept", "application/json")
            .build()

        val result = runCatching {
            manifestClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    return@use if (silentIfUnconfigured) {
                        AppUpdateState.Idle
                    } else {
                        AppUpdateState.Unavailable("Update server returned HTTP ${res.code}.")
                    }
                }
                val body = res.body?.string().orEmpty()
                when (val parsed = AppUpdateVerifier.parseReleaseJson(body, BuildConfig.VERSION_CODE)) {
                    is AppUpdateVerifier.ParseResult.Available -> {
                        AppUpdateState.UpdateAvailable(parsed.release)
                    }
                    is AppUpdateVerifier.ParseResult.UpToDate -> {
                        clearCachedApks()
                        AppUpdateState.UpToDate(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
                    }
                    is AppUpdateVerifier.ParseResult.Unavailable -> {
                        if (silentIfUnconfigured) AppUpdateState.Idle
                        else AppUpdateState.Unavailable(parsed.reason)
                    }
                }
            }
        }.getOrElse { ex ->
            if (silentIfUnconfigured) {
                AppUpdateState.Idle
            } else {
                AppUpdateState.Error("Update check failed: ${ex.message ?: "network error"}")
            }
        }
        _state.value = result
        result
    }

    suspend fun downloadAndVerifyUpdate(release: AppReleaseInfo): AppUpdateState = withContext(Dispatchers.IO) {
        if (!AppUpdateVerifier.isValidHttpsUrl(release.apkUrl)) {
            return@withContext setError("Blocked non-HTTPS APK URL.", release)
        }
        if (!AppUpdateVerifier.isNewerUpdate(release.versionCode, BuildConfig.VERSION_CODE)) {
            return@withContext AppUpdateState.UpToDate(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
                .also { _state.value = it }
        }

        clearCachedApks()
        val partFile = File(updatesDir, "alo-gateway-update.apk.part")
        val finalFile = File(updatesDir, "alo-gateway-update.apk")

        _state.value = AppUpdateState.Downloading(release, 0)
        val req = Request.Builder()
            .url(release.apkUrl)
            .get()
            .build()

        val downloadOutcome = runCatching {
            downloadClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    throw IllegalStateException("APK download failed with HTTP ${res.code}.")
                }
                val body = res.body ?: throw IllegalStateException("Empty APK response body.")
                val totalBytes = body.contentLength()
                var downloadedBytes = 0L
                var lastPct = -1
                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read
                            if (totalBytes > 0L) {
                                val pct = ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    _state.value = AppUpdateState.Downloading(release, pct)
                                }
                            }
                        }
                        output.flush()
                    }
                }
            }
        }

        if (downloadOutcome.isFailure) {
            partFile.delete()
            return@withContext setError(
                "Download failed: ${downloadOutcome.exceptionOrNull()?.message ?: "unknown error"}",
                release
            )
        }

        _state.value = AppUpdateState.Verifying(release)
        val actualSha = runCatching { AppUpdateVerifier.sha256HexOfFile(partFile) }.getOrNull()
        if (actualSha == null || !actualSha.equals(release.sha256Hex, ignoreCase = true)) {
            partFile.delete()
            return@withContext setError(
                "Security check failed: APK SHA-256 mismatch. Download discarded.",
                release
            )
        }

        val archiveError = verifyApkArchiveMatchesInstalledApp(partFile)
        if (archiveError != null) {
            partFile.delete()
            return@withContext setError(archiveError, release)
        }

        if (finalFile.exists()) finalFile.delete()
        if (!partFile.renameTo(finalFile)) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }

        val next = if (canRequestPackageInstalls()) {
            AppUpdateState.ReadyToInstall(release, finalFile.absolutePath)
        } else {
            AppUpdateState.PermissionRequired(release, finalFile.absolutePath)
        }
        _state.value = next
        next
    }

    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallUnknownAppsSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    /**
     * Commits the verified APK via [PackageInstaller] session API for in-place upgrade
     * (preserves Room DB, Keystore credentials, and paired device state).
     */
    suspend fun installVerifiedUpdate(release: AppReleaseInfo, apkPath: String): AppUpdateState =
        withContext(Dispatchers.IO) {
            val apkFile = File(apkPath)
            if (!apkFile.exists() || apkFile.length() == 0L) {
                return@withContext setError("Verified APK file is missing. Download again.", release)
            }
            if (!canRequestPackageInstalls()) {
                return@withContext AppUpdateState.PermissionRequired(release, apkPath)
                    .also { _state.value = it }
            }

            _state.value = AppUpdateState.Installing(release)
            runCatching {
                val installer = context.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(context.packageName)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                    }
                }
                val sessionId = installer.createSession(params)
                installer.openSession(sessionId).use { session ->
                    session.openWrite("alo_gateway_update.apk", 0, apkFile.length()).use { out ->
                        FileInputStream(apkFile).use { input ->
                            input.copyTo(out)
                        }
                        session.fsync(out)
                    }
                    val callbackIntent = Intent(context, UpdateInstallResultReceiver::class.java)
                    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                    } else {
                        PendingIntent.FLAG_UPDATE_CURRENT
                    }
                    val pendingIntent = PendingIntent.getBroadcast(context, sessionId, callbackIntent, flags)
                    session.commit(pendingIntent.intentSender)
                }
                _state.value
            }.getOrElse { ex ->
                // Fallback to FileProvider ACTION_VIEW installer intent if session API fails.
                val launched = tryLaunchLegacyFileProviderInstaller(apkFile)
                if (launched) {
                    AppUpdateState.ReadyToInstall(release, apkPath).also { _state.value = it }
                } else {
                    setError("Could not start installer: ${ex.message ?: "unknown error"}", release)
                }
            }
        }

    fun onInstallSuccess() {
        clearCachedApks()
        _state.value = AppUpdateState.Installed
    }

    fun onInstallFailure(message: String) {
        val currentRelease = when (val s = _state.value) {
            is AppUpdateState.Installing -> s.release
            is AppUpdateState.ReadyToInstall -> s.release
            else -> null
        }
        _state.value = AppUpdateState.Error(message, currentRelease)
    }

    fun recheckInstallPermission() {
        val current = _state.value
        if (current is AppUpdateState.PermissionRequired && canRequestPackageInstalls()) {
            _state.value = AppUpdateState.ReadyToInstall(current.release, current.apkPath)
        }
    }

    private fun tryLaunchLegacyFileProviderInstaller(apkFile: File): Boolean = runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    private fun verifyApkArchiveMatchesInstalledApp(apkFile: File): String? {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: return "Downloaded file is not a valid Android APK package."

        if (archiveInfo.packageName != context.packageName) {
            return "Package ID mismatch (${archiveInfo.packageName} != ${context.packageName})."
        }

        val archiveVersionCode = versionCodeOf(archiveInfo)
        if (!AppUpdateVerifier.isNewerUpdate(archiveVersionCode.toInt(), BuildConfig.VERSION_CODE)) {
            return "Downloaded APK version ($archiveVersionCode) is not newer than installed (${BuildConfig.VERSION_CODE})."
        }

        val installedInfo = pm.getPackageInfo(context.packageName, flags)
        val installedCerts = extractCertSha256s(installedInfo)
        val candidateCerts = extractCertSha256s(archiveInfo)
        if (!AppUpdateVerifier.hasMatchingSigningCert(installedCerts, candidateCerts)) {
            return "Signing certificate mismatch. Update APK must be signed with the exact same release keystore to upgrade in-place."
        }
        return null
    }

    private fun versionCodeOf(info: PackageInfo): Long {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
    }

    private fun extractCertSha256s(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        } ?: return emptySet()

        return signatures.map { AppUpdateVerifier.sha256HexOfBytes(it.toByteArray()) }.toSet()
    }

    private fun clearCachedApks() {
        runCatching {
            updatesDir.listFiles()?.forEach { file ->
                if (file.isFile && (file.name.endsWith(".apk") || file.name.endsWith(".part"))) {
                    file.delete()
                }
            }
        }
    }

    private fun setError(message: String, release: AppReleaseInfo?): AppUpdateState {
        return AppUpdateState.Error(message, release).also { _state.value = it }
    }
}
