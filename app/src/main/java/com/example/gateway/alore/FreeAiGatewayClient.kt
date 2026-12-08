package com.example.gateway.alore

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class AiCompletionResult(
    val content: String,
    val modelUsed: String,
    val latencyMs: Long
)

/**
 * Connects to any user-configured free or self-hosted OpenAI-compatible AI model gateway
 * or coding agent endpoint (e.g. Ollama on LAN, Groq free tier, OpenRouter :free, local coding agents).
 */
class FreeAiGatewayClient(
    private val httpClient: OkHttpClient
) {
    companion object {
        fun resolveChatCompletionsUrl(rawBaseOrFullUrl: String): String {
            val clean = rawBaseOrFullUrl.trim().trimEnd('/')
            return when {
                clean.endsWith("/chat/completions", ignoreCase = true) -> clean
                clean.endsWith("/v1", ignoreCase = true) ||
                    clean.endsWith("/openai/v1", ignoreCase = true) -> "$clean/chat/completions"
                else -> "$clean/v1/chat/completions"
            }
        }

        fun resolveModelsUrl(rawBaseOrFullUrl: String): String {
            val chatUrl = resolveChatCompletionsUrl(rawBaseOrFullUrl)
            return chatUrl.removeSuffix("/chat/completions") + "/models"
        }
    }

    suspend fun sendPrompt(
        endpointUrl: String,
        modelId: String,
        apiKey: String,
        systemPrompt: String,
        userPrompt: String
    ): Result<AiCompletionResult> = withContext(Dispatchers.IO) {
        val targetUrl = resolveChatCompletionsUrl(endpointUrl)
        val started = System.currentTimeMillis()
        runCatching {
            val messages = JSONArray().apply {
                if (systemPrompt.isNotBlank()) {
                    put(JSONObject().put("role", "system").put("content", systemPrompt))
                }
                put(JSONObject().put("role", "user").put("content", userPrompt))
            }
            val bodyJson = JSONObject().apply {
                put("model", modelId.trim())
                put("messages", messages)
                put("temperature", 0.2)
                put("max_tokens", 1024)
            }.toString()

            val builder = Request.Builder()
                .url(targetUrl)
                .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("Content-Type", "application/json")
                .header("User-Agent", "ALO-ControlCenter-AloRE/1.0")

            if (apiKey.isNotBlank()) {
                builder.header("Authorization", "Bearer ${apiKey.trim()}")
            }

            httpClient.newCall(builder.build()).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                if (!response.isSuccessful) {
                    val errMsg = runCatching {
                        JSONObject(raw).optJSONObject("error")?.optString("message")
                    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP ${response.code}"
                    throw IllegalStateException("$errMsg ($targetUrl)")
                }
                val json = JSONObject(raw)
                val content = json.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
                    .orEmpty()
                    .trim()
                if (content.isBlank()) {
                    throw IllegalStateException("Empty completion response from ${modelId}")
                }
                AiCompletionResult(
                    content = content,
                    modelUsed = json.optString("model", modelId).ifBlank { modelId },
                    latencyMs = latency
                )
            }
        }
    }

    suspend fun probeGateway(endpointUrl: String, apiKey: String): Result<Pair<Long, String>> =
        withContext(Dispatchers.IO) {
            val modelsUrl = resolveModelsUrl(endpointUrl)
            val started = System.currentTimeMillis()
            runCatching {
                val builder = Request.Builder()
                    .url(modelsUrl)
                    .get()
                    .header("User-Agent", "ALO-ControlCenter-AloRE/1.0")
                if (apiKey.isNotBlank()) {
                    builder.header("Authorization", "Bearer ${apiKey.trim()}")
                }
                httpClient.newCall(builder.build()).execute().use { res ->
                    val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                    if (!res.isSuccessful) {
                        throw IllegalStateException("HTTP ${res.code} at $modelsUrl")
                    }
                    latency to "Reachable (${latency}ms, HTTP ${res.code})"
                }
            }
        }
}
