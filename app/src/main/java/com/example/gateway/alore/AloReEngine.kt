package com.example.gateway.alore

import com.example.BuildConfig
import com.example.gateway.calling.domain.AloCallingEngine
import com.example.gateway.data.local.BlueprintAnalysisEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.UUID

data class OpenSourceProtocolProfile(
    val keyword: String,
    val detectedProtocol: String,
    val rebrandedEndpointPath: String,
    val summary: String
)

/**
 * AloRE Engine — Rebranded Open-Source Protocol & API Architecture Blueprint Engine.
 * Inspects open-source HTTP/SMS gateway repositories & API specs (such as OpenSMS,
 * android-sms-gateway, https-portal, cpp-httplib, rea, httpsms) and maps them into
 * private internal ALO multi-company gateway contracts & TLS reverse-proxy configs.
 */
class AloReEngine(
    private val httpClient: OkHttpClient
) {
    companion object {
        const val ENGINE_BRAND = "AloRE Engine"

        private val CURATED_PROFILES = listOf(
            OpenSourceProtocolProfile(
                keyword = "android-sms-gateway",
                detectedProtocol = "Android SMS Gateway REST + Webhook Relay",
                rebrandedEndpointPath = "/v1/messages/send & /v1/otp/send",
                summary = "Adapted device polling, local LAN HTTP daemon, and carrier SIM delivery webhook contracts into private x-api-key scoped ALO routes."
            ),
            OpenSourceProtocolProfile(
                keyword = "opensms",
                detectedProtocol = "OpenSMS Multi-SIM Zero-Cost Gateway",
                rebrandedEndpointPath = "/v1/otp/send & /v1/numbers",
                summary = "Mapped multi-SIM queueing and zero-cost dispatch semantics into the ALO multi-company WhatsApp -> Android SIM -> Gmail/SMTP waterfall."
            ),
            OpenSourceProtocolProfile(
                keyword = "https-portal",
                detectedProtocol = "HTTPS-Portal Automated TLS Reverse Proxy",
                rebrandedEndpointPath = "Docker DOMAINS -> LAN Gateway :8080",
                summary = "Generated zero-config Nginx + Let's Encrypt TLS termination blueprint forwarding private company subdomains to the Android gateway."
            ),
            OpenSourceProtocolProfile(
                keyword = "cpp-httplib",
                detectedProtocol = "Embedded Lightweight HTTP/1.1 Server",
                rebrandedEndpointPath = "/v1/health & /control-center",
                summary = "Applied minimal socket worker request/header framing patterns to ALO's zero-dependency embedded ServerSocket web & API host."
            ),
            OpenSourceProtocolProfile(
                keyword = "domovina",
                detectedProtocol = "HTTP SMS Bridge & Number Pool Schema",
                rebrandedEndpointPath = "/v1/numbers & /v1/messages",
                summary = "Normalized number-pool metadata, E.164 sender binding, and status callbacks into ALO private company pools."
            ),
            OpenSourceProtocolProfile(
                keyword = "rea",
                detectedProtocol = "AloRE Engine — AI Architecture & Protocol Inspector",
                rebrandedEndpointPath = "/v1/alore/analyze & /v1/ai/prompt",
                summary = "Rebranded AI-assisted open-source architecture inspection pipeline connected to free AI model gateways & coding agents."
            )
        )

        fun matchCuratedProfile(sourceUrl: String): OpenSourceProtocolProfile {
            val lower = sourceUrl.trim().lowercase()
            return CURATED_PROFILES.firstOrNull { lower.contains(it.keyword) }
                ?: OpenSourceProtocolProfile(
                    keyword = "custom",
                    detectedProtocol = "Open-Source HTTP / Gateway Adapter",
                    rebrandedEndpointPath = "/v1/projects/verify & /v1/otp/send",
                    summary = "Normalized external open-source API contract into ALO private internal company routing ($0 fee)."
                )
        }

        fun extractGitHubSlug(url: String): String? {
            val regex = Regex("https?://github\\.com/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+?)(?:\\.git|/.*)?$")
            return regex.find(url.trim())?.groupValues?.getOrNull(1)
        }

        fun generateHttpsPortalCompose(
            companyDomain: String,
            gatewayLanIp: String,
            gatewayPort: Int
        ): String {
            val cleanDomain = companyDomain.trim().lowercase()
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore('/')
                .ifBlank { "gw.alolabs.net" }
            val upstreamIp = gatewayLanIp.ifBlank { "192.168.1.50" }
            return """
                # SteveLTN/https-portal config for $cleanDomain -> ALO Gateway
                services:
                  https-portal:
                    image: steveltn/https-portal:1
                    ports:
                      - '80:80'
                      - '443:443'
                    environment:
                      DOMAINS: '$cleanDomain -> http://$upstreamIp:$gatewayPort'
                      STAGE: 'production'
                      WEBSOCKET: 'true'
                    restart: always
            """.trimIndent()
        }
    }

    suspend fun inspectOpenSourceBlueprint(
        companyCode: String,
        sourceUrl: String
    ): Result<BlueprintAnalysisEntity> {
        val cleanUrl = sourceUrl.trim()
        if (!AloCallingEngine.isAllowedProjectUrl(cleanUrl, allowPrivateLanHttp = BuildConfig.DEBUG)) {
            return Result.failure(
                IllegalArgumentException("Enter a valid HTTPS repository/API URL or private LAN HTTP endpoint.")
            )
        }
        val cleanCompany = companyCode.trim().uppercase().ifBlank { "ALL" }
        val profile = matchCuratedProfile(cleanUrl)
        val githubSlug = extractGitHubSlug(cleanUrl)
        val liveRepoInfo = if (githubSlug != null) fetchGitHubMetadata(githubSlug) else null

        val contractSummary = buildString {
            append(profile.summary)
            if (liveRepoInfo != null) {
                append(" | Live GitHub Probe: $liveRepoInfo")
            }
        }

        return Result.success(
            BlueprintAnalysisEntity(
                id = "alore-${UUID.randomUUID().toString().take(8)}",
                companyCode = cleanCompany,
                sourceRepoUrl = cleanUrl,
                engineBrand = ENGINE_BRAND,
                detectedProtocol = profile.detectedProtocol,
                rebrandedEndpointPath = profile.rebrandedEndpointPath,
                generatedContractSummary = contractSummary
            )
        )
    }

    private suspend fun fetchGitHubMetadata(slug: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$slug")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "ALO-ControlCenter-AloRE/1.0")
                .build()
            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val json = JSONObject(res.body?.string().orEmpty())
                val lang = json.optString("language", "Mixed")
                val stars = json.optInt("stargazers_count", 0)
                val desc = json.optString("description", "").take(90)
                "$slug [$lang, ★$stars] $desc".trim()
            }
        }.getOrNull()
    }
}
