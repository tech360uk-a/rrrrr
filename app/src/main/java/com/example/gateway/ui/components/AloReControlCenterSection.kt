package com.example.gateway.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.gateway.alore.AloReEngine
import com.example.gateway.data.local.AiGatewayEntity
import com.example.gateway.data.local.BlueprintAnalysisEntity
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyanElectric
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoBodyStyle
import com.example.ui.theme.MonoLabelStyle

private val ALORE_COMPANY_SCOPES = listOf(
    "ALL",
    "ALO_EDUCATION",
    "ALO_ENGLISH",
    "ALO_LEARN",
    "ALO_MARKETING",
    "ALO_AI"
)

private val ALORE_REPO_PRESETS = listOf(
    "android-sms-gateway" to "https://github.com/capcom6/android-sms-gateway.git",
    "OpenSMS" to "https://github.com/amjiddader/opensms.git",
    "https-portal" to "https://github.com/SteveLTN/https-portal.git",
    "cpp-httplib" to "https://github.com/yhirose/cpp-httplib.git",
    "AloRE (rea)" to "https://github.com/morluto/rea.git",
    "Domovina API" to "https://sms-api.domovina.ai/index.html"
)

private data class AiPreset(
    val label: String,
    val type: String,
    val endpoint: String,
    val model: String
)

private val AI_GATEWAY_PRESETS = listOf(
    AiPreset("Local Ollama", "AI_MODEL_GATEWAY", "http://192.168.1.50:11434", "qwen2.5-coder:7b"),
    AiPreset("Groq Free", "AI_MODEL_GATEWAY", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
    AiPreset("OpenRouter Free", "AI_MODEL_GATEWAY", "https://openrouter.ai/api/v1", "qwen/qwen-2.5-coder-32b-instruct:free"),
    AiPreset("Coding Agent", "CODING_AGENT", "http://192.168.1.50:11434", "deepseek-coder-v2:16b")
)

@Composable
fun AloReControlCenterSection(
    aiGateways: List<AiGatewayEntity>,
    blueprints: List<BlueprintAnalysisEntity>,
    localIps: List<String>,
    localPort: Int,
    localServerEnabled: Boolean,
    lastAiOutput: Pair<String, Boolean>?,
    isBusy: Boolean,
    onRunAloReAnalysis: (companyCode: String, sourceUrl: String, useConnectedAi: Boolean) -> Unit,
    onDeleteBlueprint: (id: String) -> Unit,
    onAddAiGateway: (
        companyCode: String,
        name: String,
        gatewayType: String,
        endpointUrl: String,
        modelId: String,
        apiKey: String
    ) -> Unit,
    onToggleAiGateway: (id: String, active: Boolean) -> Unit,
    onProbeAiGateway: (id: String) -> Unit,
    onDeleteAiGateway: (id: String) -> Unit,
    onRunAiPrompt: (gatewayId: String, companyCode: String, prompt: String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var companyScope by rememberSaveable { mutableStateOf("ALL") }
    var domainInput by rememberSaveable { mutableStateOf("control.alolabs.net") }

    var repoUrl by rememberSaveable { mutableStateOf("https://github.com/capcom6/android-sms-gateway.git") }
    var useConnectedAi by rememberSaveable { mutableStateOf(true) }

    var gwTypeIdx by rememberSaveable { mutableIntStateOf(0) }
    var gwName by rememberSaveable { mutableStateOf("Local Ollama Qwen") }
    var gwEndpoint by rememberSaveable { mutableStateOf("http://192.168.1.50:11434") }
    var gwModel by rememberSaveable { mutableStateOf("qwen2.5-coder:7b") }
    var gwApiKey by rememberSaveable { mutableStateOf("") }

    var selectedGatewayId by rememberSaveable { mutableStateOf("") }
    var promptText by rememberSaveable { mutableStateOf("") }

    val primaryIp = localIps.firstOrNull() ?: "192.168.1.50"
    val webUrl = "http://$primaryIp:$localPort/control-center"
    val portalYaml = AloReEngine.generateHttpsPortalCompose(
        companyDomain = domainInput,
        gatewayLanIp = primaryIp,
        gatewayPort = localPort
    )

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 1. Embedded Multi-Company Control Center Web App Card
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = EmeraldSignal.copy(alpha = 0.09f),
            border = BorderStroke(1.dp, EmeraldSignal.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Public, contentDescription = null, tint = EmeraldSignal)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Control Center Web App", style = MaterialTheme.typography.titleMedium)
                    }
                    StatusPill(
                        label = if (localServerEnabled) "WEB ONLINE" else "SERVER OFF",
                        toneColor = if (localServerEnabled) EmeraldSignal else AmberTelemetry
                    )
                }
                Text(
                    text = "Open in desktop/CRM browser via private LAN or https-portal TLS proxy. Authenticated by your x-api-key (zero public access).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = webUrl,
                        style = MonoBodyStyle,
                        color = CyanElectric,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { clipboard.setText(AnnotatedString(webUrl)) },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy Web Control Center URL")
                    }
                }
                OutlinedTextField(
                    value = domainInput,
                    onValueChange = { domainInput = it },
                    label = { Text("https-portal Reverse Proxy Domain") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = { clipboard.setText(AnnotatedString(portalYaml)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("copy_https_portal_yaml_button")
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Copy https-portal Docker Compose YAML")
                }
            }
        }

        // Company Scope Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ALORE_COMPANY_SCOPES.forEach { code ->
                FilterChip(
                    selected = companyScope == code,
                    onClick = { companyScope = code },
                    label = { Text(code) }
                )
            }
        }

        // 2. AloRE Engine — Open-Source Protocol & Architecture Adapter
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Code, contentDescription = null, tint = CyanElectric)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("AloRE Engine — Protocol & Blueprint Adapter", style = MaterialTheme.typography.titleMedium)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ALORE_REPO_PRESETS.forEach { (label, url) ->
                        FilterChip(
                            selected = repoUrl == url,
                            onClick = { repoUrl = url },
                            label = { Text(label) }
                        )
                    }
                }
                OutlinedTextField(
                    value = repoUrl,
                    onValueChange = { repoUrl = it },
                    label = { Text("Open-Source Repo / API URL") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("alore_repo_url_input")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Enrich blueprint via connected Free AI",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = useConnectedAi, onCheckedChange = { useConnectedAi = it })
                }
                Button(
                    onClick = { onRunAloReAnalysis(companyScope, repoUrl, useConnectedAi) },
                    enabled = !isBusy && repoUrl.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("run_alore_button")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Inspect & Map to $companyScope")
                }

                blueprints.take(5).forEach { bp ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${bp.engineBrand} • ${bp.companyCode}",
                                    style = MonoLabelStyle,
                                    color = EmeraldSignal
                                )
                                IconButton(
                                    onClick = { onDeleteBlueprint(bp.id) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete blueprint", tint = CoralAlert)
                                }
                            }
                            Text(text = bp.detectedProtocol, style = MaterialTheme.typography.titleSmall)
                            Text(text = "Mapped: ${bp.rebrandedEndpointPath}", style = MonoLabelStyle, color = CyanElectric)
                            Text(text = bp.generatedContractSummary, style = MaterialTheme.typography.bodySmall)
                            if (bp.aiAnalysisNote.isNotBlank()) {
                                Text(
                                    text = bp.aiAnalysisNote,
                                    style = MonoLabelStyle,
                                    color = AmberTelemetry
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Free AI Model Gateways & Coding Agents Registration + Console
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Memory, contentDescription = null, tint = EmeraldSignal)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Free AI Model Gateways & Coding Agents", style = MaterialTheme.typography.titleMedium)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AI_GATEWAY_PRESETS.forEach { preset ->
                        FilterChip(
                            selected = gwEndpoint == preset.endpoint && gwModel == preset.model,
                            onClick = {
                                gwTypeIdx = if (preset.type == "CODING_AGENT") 1 else 0
                                gwName = preset.label
                                gwEndpoint = preset.endpoint
                                gwModel = preset.model
                            },
                            label = { Text(preset.label) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = gwTypeIdx == 0,
                        onClick = { gwTypeIdx = 0 },
                        label = { Text("AI Model Gateway") }
                    )
                    FilterChip(
                        selected = gwTypeIdx == 1,
                        onClick = { gwTypeIdx = 1 },
                        label = { Text("Coding Agent") }
                    )
                }
                OutlinedTextField(
                    value = gwName,
                    onValueChange = { gwName = it },
                    label = { Text("Gateway Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = gwEndpoint,
                    onValueChange = { gwEndpoint = it },
                    label = { Text("OpenAI-Compatible URL (LAN Ollama or HTTPS)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_gateway_url_input")
                )
                OutlinedTextField(
                    value = gwModel,
                    onValueChange = { gwModel = it },
                    label = { Text("Model ID (e.g. qwen2.5-coder:7b)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_gateway_model_input")
                )
                OutlinedTextField(
                    value = gwApiKey,
                    onValueChange = { gwApiKey = it },
                    label = { Text("API Key (optional for local Ollama, Keystore encrypted)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        onAddAiGateway(
                            companyScope,
                            gwName,
                            if (gwTypeIdx == 1) "CODING_AGENT" else "AI_MODEL_GATEWAY",
                            gwEndpoint,
                            gwModel,
                            gwApiKey
                        )
                        gwApiKey = ""
                    },
                    enabled = !isBusy && gwEndpoint.isNotBlank() && gwModel.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("add_ai_gateway_button")
                ) {
                    Icon(Icons.Default.AddCircleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Connect Free AI / Agent")
                }

                aiGateways.forEach { gw ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(text = "${gw.name} (${gw.companyCode})", style = MaterialTheme.typography.titleSmall)
                                    Text(text = "${gw.gatewayType} • ${gw.modelId}", style = MonoLabelStyle, color = CyanElectric)
                                    Text(text = "${gw.endpointUrl} • ${gw.keyPrefix}", style = MonoLabelStyle)
                                }
                                Switch(
                                    checked = gw.isActive,
                                    onCheckedChange = { onToggleAiGateway(gw.id, it) }
                                )
                            }
                            gw.lastStatusNote?.let { note ->
                                Text(
                                    text = note,
                                    style = MonoLabelStyle,
                                    color = if (gw.lastLatencyMs != null) EmeraldSignal else AmberTelemetry
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { onProbeAiGateway(gw.id) },
                                    enabled = !isBusy,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                ) {
                                    Icon(Icons.Default.NetworkCheck, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Probe /models")
                                }
                                IconButton(
                                    onClick = { onDeleteAiGateway(gw.id) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete AI gateway", tint = CoralAlert)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Prompt & Coding Agent Runner
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Multi-Company AI & Coding Agent Console", style = MaterialTheme.typography.titleMedium)
                if (aiGateways.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = selectedGatewayId.isBlank(),
                            onClick = { selectedGatewayId = "" },
                            label = { Text("Auto ($companyScope)") }
                        )
                        aiGateways.filter { it.isActive }.forEach { gw ->
                            FilterChip(
                                selected = selectedGatewayId == gw.id,
                                onClick = { selectedGatewayId = gw.id },
                                label = { Text(gw.name) }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = promptText,
                    onValueChange = { promptText = it },
                    label = { Text("Prompt or Coding Agent Task") },
                    placeholder = { Text("Write a Laravel webhook listener for /v1/otp/send...") },
                    minLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_prompt_input")
                )
                Button(
                    onClick = { onRunAiPrompt(selectedGatewayId, companyScope, promptText) },
                    enabled = !isBusy && promptText.isNotBlank() && aiGateways.any { it.isActive },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("run_ai_prompt_button")
                ) {
                    Text("Run via Connected AI / Agent")
                }
                lastAiOutput?.let { (replyText, isSuccess) ->
                    val tone = if (isSuccess) EmeraldSignal else CoralAlert
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = tone.copy(alpha = 0.1f),
                        border = BorderStroke(1.dp, tone.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = replyText,
                            style = MonoBodyStyle,
                            color = tone,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp)
                        )
                    }
                }
            }
        }
    }
}
