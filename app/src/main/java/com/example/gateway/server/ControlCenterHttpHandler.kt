package com.example.gateway.server

import com.example.gateway.alore.AloReEngine
import com.example.gateway.alore.FreeAiGatewayClient
import com.example.gateway.calling.data.BoundProjectEntity
import com.example.gateway.data.local.AiGatewayEntity
import com.example.gateway.data.local.AloGatewayDatabase
import com.example.gateway.security.GatewayPreferencesStore
import com.example.gateway.security.KeystoreCryptoManager
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

/**
 * Handles embedded Multi-Company Control Center, AloRE Engine, and Free AI Gateway
 * HTTP REST endpoints exposed on LocalHttpGatewayServer.
 */
class ControlCenterHttpHandler(
    private val database: AloGatewayDatabase,
    private val prefsStore: GatewayPreferencesStore,
    private val crypto: KeystoreCryptoManager,
    private val aloReEngine: AloReEngine,
    private val freeAiClient: FreeAiGatewayClient
) {
    suspend fun tryHandle(
        method: String,
        path: String,
        queryCompanyCode: String?,
        body: String,
        project: BoundProjectEntity?
    ): Pair<Int, JSONObject>? {
        return when {
            method == "GET" && path == "/v1/control-center/summary" -> {
                handleSummary(queryCompanyCode, project)
            }

            method == "POST" && path == "/v1/alore/analyze" -> {
                handleAloReAnalyze(body, project)
            }

            method == "GET" && path == "/v1/ai/gateways" -> {
                handleListAiGateways(queryCompanyCode, project)
            }

            method == "POST" && path == "/v1/ai/prompt" -> {
                handleAiPrompt(body, project)
            }

            else -> null
        }
    }

    private suspend fun handleSummary(
        queryCompanyCode: String?,
        project: BoundProjectEntity?
    ): Pair<Int, JSONObject> {
        val scopedCompany = resolveCompanyScope(queryCompanyCode, project)
        val config = prefsStore.configFlow.first()
        val projects = database.boundProjectDao().getActiveProjects()
            .filter { scopedCompany == "ALL" || it.productCode.equals(scopedCompany, ignoreCase = true) }
        val channels = database.senderChannelDao().getActiveOrdered()
            .filter {
                scopedCompany == "ALL" ||
                    it.companyCode.equals("ALL", ignoreCase = true) ||
                    it.companyCode.equals(scopedCompany, ignoreCase = true)
            }
        val gateways = database.aiGatewayDao().getActive()
            .filter {
                it.isPrivateLocked && (
                    scopedCompany == "ALL" ||
                        it.companyCode.equals("ALL", ignoreCase = true) ||
                        it.companyCode.equals(scopedCompany, ignoreCase = true)
                    )
            }
        val blueprints = database.blueprintAnalysisDao().observeAll().first()
            .filter { scopedCompany == "ALL" || it.companyCode.equals(scopedCompany, ignoreCase = true) }
        val queueDepth = database.smsJobDao().observeQueueDepth().first()

        val gatewaysJson = JSONArray()
        gateways.forEach { gw -> gatewaysJson.put(aiGatewayToSafeJson(gw)) }

        val countsJson = JSONObject().apply {
            put("projects", projects.size)
            put("senderChannels", channels.size)
            put("aiGateways", gateways.size)
            put("blueprints", blueprints.size)
            put("queueDepth", queueDepth)
        }

        val summary = JSONObject().apply {
            put("ok", true)
            put("privateInternalOnly", true)
            put("engineBrand", AloReEngine.ENGINE_BRAND)
            put("scope", if (project == null) "MASTER_GATEWAY ($scopedCompany)" else "PROJECT:${project.productCode}")
            put("deviceId", config.deviceId)
            put("counts", countsJson)
            put("aiGateways", gatewaysJson)
        }
        return 200 to summary
    }

    private suspend fun handleAloReAnalyze(
        body: String,
        project: BoundProjectEntity?
    ): Pair<Int, JSONObject> {
        val json = runCatching { JSONObject(body) }.getOrNull()
            ?: return 400 to errorJson("Invalid JSON payload")
        val sourceUrl = json.optString("sourceUrl", "").trim()
        if (sourceUrl.isBlank()) {
            return 400 to errorJson("Field 'sourceUrl' is required")
        }
        val requestedCompany = json.optString("companyCode", project?.productCode ?: "ALL")
        val companyCode = resolveCompanyScope(requestedCompany, project)

        val inspected = aloReEngine.inspectOpenSourceBlueprint(
            companyCode = companyCode,
            sourceUrl = sourceUrl
        )
        if (inspected.isFailure) {
            return 400 to errorJson(inspected.exceptionOrNull()?.message ?: "AloRE analysis failed")
        }

        var entity = inspected.getOrThrow()
        val useAi = json.optBoolean("useAi", true)
        if (useAi) {
            val activeGateway = findBestGateway(gatewayId = "", companyCode = companyCode)
            if (activeGateway != null) {
                val decryptedKey = crypto.decrypt(activeGateway.encryptedApiKey)
                val aiRes = freeAiClient.sendPrompt(
                    endpointUrl = activeGateway.endpointUrl,
                    modelId = activeGateway.modelId,
                    apiKey = decryptedKey,
                    systemPrompt = "You are ${AloReEngine.ENGINE_BRAND} API Architect. Summarize how to adapt an open-source communication protocol into private ALO multi-company routes cleanly in 3 bullet points.",
                    userPrompt = "Repository: ${entity.sourceRepoUrl}\nDetected protocol: ${entity.detectedProtocol}\nMapped endpoint: ${entity.rebrandedEndpointPath}\nCompany scope: ${entity.companyCode}"
                )
                aiRes.getOrNull()?.let { completion ->
                    entity = entity.copy(
                        aiAnalysisNote = "[${activeGateway.name} • ${completion.modelUsed}]: ${completion.content}"
                    )
                }
            }
        }

        database.blueprintAnalysisDao().upsert(entity)
        val lanIp = LocalHttpGatewayServer.discoverLocalIpv4Addresses().firstOrNull() ?: "192.168.1.50"
        val port = prefsStore.configFlow.first().localServerPort
        val httpsPortalYaml = AloReEngine.generateHttpsPortalCompose(
            companyDomain = "${companyCode.lowercase().replace('_', '-')}.alolabs.net",
            gatewayLanIp = lanIp,
            gatewayPort = port
        )

        return 200 to JSONObject().apply {
            put("ok", true)
            put("engineBrand", entity.engineBrand)
            put("blueprintId", entity.id)
            put("companyCode", entity.companyCode)
            put("detectedProtocol", entity.detectedProtocol)
            put("rebrandedEndpointPath", entity.rebrandedEndpointPath)
            put("summary", entity.generatedContractSummary)
            put("aiAnalysisNote", entity.aiAnalysisNote)
            put("httpsPortalYaml", httpsPortalYaml)
        }
    }

    private suspend fun handleListAiGateways(
        queryCompanyCode: String?,
        project: BoundProjectEntity?
    ): Pair<Int, JSONObject> {
        val companyCode = resolveCompanyScope(queryCompanyCode, project)
        val arr = JSONArray()
        database.aiGatewayDao().getActive()
            .filter {
                it.isPrivateLocked && (
                    companyCode == "ALL" ||
                        it.companyCode.equals("ALL", ignoreCase = true) ||
                        it.companyCode.equals(companyCode, ignoreCase = true)
                    )
            }
            .forEach { arr.put(aiGatewayToSafeJson(it)) }
        return 200 to JSONObject().put("ok", true).put("aiGateways", arr)
    }

    private suspend fun handleAiPrompt(
        body: String,
        project: BoundProjectEntity?
    ): Pair<Int, JSONObject> {
        val json = runCatching { JSONObject(body) }.getOrNull()
            ?: return 400 to errorJson("Invalid JSON payload")
        val prompt = json.optString("prompt", "").trim()
        if (prompt.isBlank()) {
            return 400 to errorJson("Field 'prompt' is required")
        }
        val gatewayId = json.optString("gatewayId", "").trim()
        val companyCode = resolveCompanyScope(json.optString("companyCode", "ALL"), project)

        val gateway = findBestGateway(gatewayId = gatewayId, companyCode = companyCode)
            ?: return 422 to errorJson("No active free AI model gateway or coding agent registered for $companyCode.")

        val apiKey = crypto.decrypt(gateway.encryptedApiKey)
        val sysPrompt = if (gateway.gatewayType == "CODING_AGENT") {
            "You are a private ALO Multi-Company Coding Agent running via ${AloReEngine.ENGINE_BRAND}. Provide concise, production-ready code integrated with ALO endpoints (/v1/otp/send, /v1/messages/send, x-api-key)."
        } else {
            "You are an internal ALO Multi-Company AI assistant operating inside the private Control Center ($0 external SaaS mode)."
        }

        val res = freeAiClient.sendPrompt(
            endpointUrl = gateway.endpointUrl,
            modelId = gateway.modelId,
            apiKey = apiKey,
            systemPrompt = sysPrompt,
            userPrompt = prompt
        )
        return res.fold(
            onSuccess = { out ->
                database.aiGatewayDao().updateProbeResult(gateway.id, out.latencyMs, "Active (${out.latencyMs}ms)")
                200 to JSONObject().apply {
                    put("ok", true)
                    put("gatewayId", gateway.id)
                    put("gatewayName", gateway.name)
                    put("modelUsed", out.modelUsed)
                    put("latencyMs", out.latencyMs)
                    put("reply", out.content)
                }
            },
            onFailure = { ex ->
                database.aiGatewayDao().updateProbeResult(gateway.id, null, ex.message ?: "Upstream error")
                502 to errorJson("Upstream AI gateway error: ${ex.message ?: "unreachable"}")
            }
        )
    }

    private suspend fun findBestGateway(gatewayId: String, companyCode: String): AiGatewayEntity? {
        if (gatewayId.isNotBlank()) {
            val exact = database.aiGatewayDao().getById(gatewayId)
            if (exact != null && exact.isActive && exact.isPrivateLocked &&
                (companyCode == "ALL" || exact.companyCode.equals("ALL", ignoreCase = true) ||
                    exact.companyCode.equals(companyCode, ignoreCase = true))
            ) {
                return exact
            }
        }
        val active = database.aiGatewayDao().getActive().filter { it.isPrivateLocked }
        return active.firstOrNull { it.companyCode.equals(companyCode, ignoreCase = true) }
            ?: active.firstOrNull { it.companyCode.equals("ALL", ignoreCase = true) }
            ?: if (companyCode == "ALL") active.firstOrNull() else null
    }

    private fun resolveCompanyScope(requested: String?, project: BoundProjectEntity?): String {
        if (project != null && project.productCode.isNotBlank() && !project.productCode.equals("ALL", ignoreCase = true)) {
            return project.productCode.uppercase()
        }
        return requested?.trim()?.uppercase()?.ifBlank { "ALL" } ?: "ALL"
    }

    private fun aiGatewayToSafeJson(gw: AiGatewayEntity): JSONObject = JSONObject().apply {
        put("id", gw.id)
        put("companyCode", gw.companyCode)
        put("name", gw.name)
        put("gatewayType", gw.gatewayType)
        put("endpointUrl", gw.endpointUrl)
        put("modelId", gw.modelId)
        put("keyPrefix", gw.keyPrefix)
        put("lastLatencyMs", gw.lastLatencyMs ?: JSONObject.NULL)
        put("lastStatusNote", gw.lastStatusNote ?: JSONObject.NULL)
    }

    private fun errorJson(message: String): JSONObject = JSONObject().apply {
        put("ok", false)
        put("error", message)
    }
}
