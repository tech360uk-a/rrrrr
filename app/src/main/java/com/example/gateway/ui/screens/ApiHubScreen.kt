package com.example.gateway.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Api
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Webhook
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.VerifiedUser
import com.example.gateway.calling.ui.CallingScreenUiState
import com.example.gateway.calling.ui.CallingViewModel
import com.example.gateway.calling.ui.PrivateProjectsSection
import com.example.gateway.data.local.WebhookEndpointEntity
import com.example.gateway.ui.GatewayUiState
import com.example.gateway.ui.components.AloReControlCenterSection
import com.example.gateway.ui.components.SectionTitle
import com.example.gateway.ui.components.StatusPill
import com.example.gateway.ui.components.ZeroCostOtpSection
import com.example.gateway.ui.components.formatTimestamp
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyanElectric
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoBodyStyle
import com.example.ui.theme.MonoLabelStyle

@Composable
fun ApiHubScreen(
    state: GatewayUiState,
    callingState: CallingScreenUiState,
    callingViewModel: CallingViewModel,
    onAddSenderChannel: (
        companyCode: String,
        label: String,
        channelType: String,
        addressOrPhone: String,
        simSubId: Int?,
        whatsappBridgeUrl: String,
        smtpHost: String,
        smtpPort: Int,
        smtpUsername: String,
        smtpPassword: String
    ) -> Unit,
    onToggleSenderChannel: (id: String, active: Boolean) -> Unit,
    onDeleteSenderChannel: (id: String) -> Unit,
    onDispatchFreeOtp: (companyCode: String, phone: String, email: String, preferWhatsApp: Boolean) -> Unit,
    onVerifyFreeOtp: (recipient: String, code: String) -> Unit,
    onToggleLocalServer: (enabled: Boolean, port: Int) -> Unit,
    onRotateLocalApiKey: () -> Unit,
    onToggleRevealLocalKey: () -> Unit,
    onAddWebhook: (label: String, url: String, secret: String) -> Unit,
    onToggleWebhook: (id: String, enabled: Boolean) -> Unit,
    onDeleteWebhook: (id: String) -> Unit,
    onTestWebhook: (WebhookEndpointEntity) -> Unit,
    onSaveE2ee: (enabled: Boolean, passphrase: String?) -> Unit,
    onSaveApiKey: (String) -> Unit,
    onCheckHealth: () -> Unit,
    onFetchUsage: () -> Unit,
    onSendSms: (to: String, message: String) -> Unit,
    onSendEmail: (to: String, subject: String, text: String) -> Unit,
    onSendOtp: (recipient: String, channel: String) -> Unit,
    onVerifyOtp: (recipient: String, code: String) -> Unit,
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
    onRunAiPrompt: (gatewayId: String, companyCode: String, prompt: String) -> Unit,
    modifier: Modifier = Modifier
) {
    var hubMode by rememberSaveable { mutableIntStateOf(0) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionTitle(
                title = "Private Multi-Company Comms Hub",
                subtitle = "Zero-cost OTP (WhatsApp -> SIM -> Gmail), private project keys & REST API"
            )
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = hubMode == 0,
                    onClick = { hubMode = 0 },
                    leadingIcon = { Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Free OTP ($0)") },
                    modifier = Modifier.testTag("mode_free_otp_chip")
                )
                FilterChip(
                    selected = hubMode == 1,
                    onClick = { hubMode = 1 },
                    leadingIcon = { Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("AloRE & AI") },
                    modifier = Modifier.testTag("mode_alore_ai_chip")
                )
                FilterChip(
                    selected = hubMode == 2,
                    onClick = { hubMode = 2 },
                    leadingIcon = { Icon(Icons.Default.Hub, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Private Projects") },
                    modifier = Modifier.testTag("mode_private_projects_chip")
                )
                FilterChip(
                    selected = hubMode == 3,
                    onClick = { hubMode = 3 },
                    leadingIcon = { Icon(Icons.Default.Dns, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Phone HTTP Server") },
                    modifier = Modifier.testTag("mode_phone_server_chip")
                )
                FilterChip(
                    selected = hubMode == 4,
                    onClick = { hubMode = 4 },
                    leadingIcon = { Icon(Icons.Default.Webhook, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Webhooks & E2EE") },
                    modifier = Modifier.testTag("mode_webhooks_e2ee_chip")
                )
                FilterChip(
                    selected = hubMode == 5,
                    onClick = { hubMode = 5 },
                    leadingIcon = { Icon(Icons.Default.Api, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("ALO Hub v1") },
                    modifier = Modifier.testTag("mode_remote_hub_chip")
                )
            }
        }

        when (hubMode) {
            0 -> {
                item {
                    ZeroCostOtpSection(
                        senderChannels = state.senderChannels,
                        otpRecords = state.otpRecords,
                        simConfigs = state.simConfigs,
                        lastOtpResult = state.lastOtpResult,
                        isBusy = state.isBusy,
                        onAddSenderChannel = onAddSenderChannel,
                        onToggleChannel = onToggleSenderChannel,
                        onDeleteChannel = onDeleteSenderChannel,
                        onDispatchFreeOtp = onDispatchFreeOtp,
                        onVerifyFreeOtp = onVerifyFreeOtp
                    )
                }
            }

            1 -> {
                item {
                    AloReControlCenterSection(
                        aiGateways = state.aiGateways,
                        blueprints = state.blueprints,
                        localIps = state.localIpAddresses,
                        localPort = state.config.localServerPort,
                        localServerEnabled = state.config.localServerEnabled,
                        lastAiOutput = state.lastAiOutput,
                        isBusy = state.isBusy,
                        onRunAloReAnalysis = onRunAloReAnalysis,
                        onDeleteBlueprint = onDeleteBlueprint,
                        onAddAiGateway = onAddAiGateway,
                        onToggleAiGateway = onToggleAiGateway,
                        onProbeAiGateway = onProbeAiGateway,
                        onDeleteAiGateway = onDeleteAiGateway,
                        onRunAiPrompt = onRunAiPrompt
                    )
                }
            }

            2 -> {
                item {
                    PrivateProjectsSection(
                        projects = callingState.boundProjects,
                        revealedKeys = callingState.revealedProjectKeys,
                        simConfigs = state.simConfigs,
                        localIps = state.localIpAddresses,
                        localPort = state.config.localServerPort,
                        onBindProject = callingViewModel::bindInternalProject,
                        onRevealKey = callingViewModel::toggleRevealProjectKey,
                        onRotateKey = callingViewModel::rotateProjectKey,
                        onToggleActive = callingViewModel::toggleProjectActive,
                        onDeleteProject = callingViewModel::deleteProject
                    )
                }
            }

            3 -> {
                item {
                    PhoneHttpServerSection(
                        state = state,
                        onToggleLocalServer = onToggleLocalServer,
                        onRotateLocalApiKey = onRotateLocalApiKey,
                        onToggleRevealLocalKey = onToggleRevealLocalKey
                    )
                }
            }

            4 -> {
                item {
                    E2eeAndWebhookFormSection(
                        state = state,
                        onSaveE2ee = onSaveE2ee,
                        onAddWebhook = onAddWebhook
                    )
                }
                if (state.webhookEndpoints.isNotEmpty()) {
                    items(state.webhookEndpoints, key = { it.id }) { ep ->
                        WebhookEndpointCard(
                            endpoint = ep,
                            onToggle = { onToggleWebhook(ep.id, it) },
                            onTest = { onTestWebhook(ep) },
                            onDelete = { onDeleteWebhook(ep.id) }
                        )
                    }
                }
                if (state.webhookDeliveries.isNotEmpty()) {
                    item {
                        Text(
                            text = "Recent Webhook Deliveries",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    items(state.webhookDeliveries.take(15), key = { it.id }) { del ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(text = del.eventType, style = MonoBodyStyle, color = CyanElectric)
                                    Text(
                                        text = "${del.responseNote ?: "--"} • ${formatTimestamp(del.attemptedAt)}",
                                        style = MonoLabelStyle,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                StatusPill(
                                    label = if (del.success) "OK" else "ERR",
                                    toneColor = if (del.success) EmeraldSignal else CoralAlert
                                )
                            }
                        }
                    }
                }
            }

            else -> {
                item {
                    RemoteHubConsoleSection(
                        state = state,
                        onSaveApiKey = onSaveApiKey,
                        onCheckHealth = onCheckHealth,
                        onFetchUsage = onFetchUsage,
                        onSendSms = onSendSms,
                        onSendEmail = onSendEmail,
                        onSendOtp = onSendOtp,
                        onVerifyOtp = onVerifyOtp
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneHttpServerSection(
    state: GatewayUiState,
    onToggleLocalServer: (enabled: Boolean, port: Int) -> Unit,
    onRotateLocalApiKey: () -> Unit,
    onToggleRevealLocalKey: () -> Unit
) {
    val config = state.config
    val clipboard = LocalClipboardManager.current
    var portInput by rememberSaveable(config.localServerPort) { mutableStateOf(config.localServerPort.toString()) }
    var snippetTab by rememberSaveable { mutableIntStateOf(0) }

    val primaryIp = state.localIpAddresses.firstOrNull() ?: "YOUR_PHONE_IP"
    val baseEndpoint = "http://$primaryIp:${config.localServerPort}"
    val keyPlaceholder = state.revealedLocalApiKey ?: "<YOUR_X_API_KEY>"

    val curlSnippet = """
        curl -X POST $baseEndpoint/v1/messages/send \
          -H "Content-Type: application/json" \
          -H "x-api-key: $keyPlaceholder" \
          -d '{"to":"+15551234567","content":"Hello from ALO Gateway!"}'
    """.trimIndent()

    val jsSnippet = """
        await fetch("$baseEndpoint/v1/messages/send", {
          method: "POST",
          headers: { "Content-Type": "application/json", "x-api-key": "$keyPlaceholder" },
          body: JSON.stringify({ to: "+15551234567", content: "Hello from ALO Gateway!" })
        });
    """.trimIndent()

    val pySnippet = """
        import requests
        requests.post(
            "$baseEndpoint/v1/messages/send",
            headers={"x-api-key": "$keyPlaceholder"},
            json={"to": "+15551234567", "content": "Hello from ALO Gateway!"}
        )
    """.trimIndent()

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("On-Device REST SMS Server", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "httpSMS-compatible API directly on your phone (zero cloud cost)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusPill(
                        label = if (config.localServerEnabled) "ENABLED" else "OFF",
                        toneColor = if (config.localServerEnabled) EmeraldSignal else AmberTelemetry
                    )
                }

                OutlinedTextField(
                    value = portInput,
                    onValueChange = { portInput = it.filter { ch -> ch.isDigit() } },
                    label = { Text("HTTP Port (1024-65535)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("local_server_port_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            val port = portInput.toIntOrNull() ?: 8080
                            onToggleLocalServer(!config.localServerEnabled, port)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("toggle_local_server_button")
                    ) {
                        Text(if (config.localServerEnabled) "Stop HTTP Server" else "Enable HTTP Server")
                    }
                }

                if (state.localIpAddresses.isNotEmpty()) {
                    Text(
                        text = "Phone URLs: ${state.localIpAddresses.joinToString { "http://$it:${config.localServerPort}" }}",
                        style = MonoLabelStyle,
                        color = CyanElectric
                    )
                } else {
                    Text(
                        text = "Connect to Wi-Fi, Hotspot, or Tailscale/VPN to expose LAN IP.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Local x-api-key Credential Card
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Gateway x-api-key Credential", style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = state.revealedLocalApiKey ?: config.maskedLocalServerApiKey,
                        style = MonoBodyStyle,
                        color = CyanElectric,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onToggleRevealLocalKey,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = if (state.revealedLocalApiKey != null) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "Reveal or hide local API key"
                        )
                    }
                    if (state.revealedLocalApiKey != null) {
                        IconButton(
                            onClick = { clipboard.setText(AnnotatedString(state.revealedLocalApiKey)) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy API key")
                        }
                    }
                }
                OutlinedButton(
                    onClick = onRotateLocalApiKey,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("rotate_local_api_key_button")
                ) {
                    Icon(Icons.Default.Autorenew, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Generate / Rotate x-api-key")
                }
            }
        }

        // Copyable Integration Snippets
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Developer Quickstart", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Endpoints: GET /v1/health • GET /v1/sims • POST /v1/messages/send • POST /v1/messages/bulk • GET /v1/messages",
                    style = MonoLabelStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = snippetTab == 0, onClick = { snippetTab = 0 }, label = { Text("cURL") })
                    FilterChip(selected = snippetTab == 1, onClick = { snippetTab = 1 }, label = { Text("JS") })
                    FilterChip(selected = snippetTab == 2, onClick = { snippetTab = 2 }, label = { Text("Python") })
                }
                val activeCode = when (snippetTab) {
                    0 -> curlSnippet
                    1 -> jsSnippet
                    else -> pySnippet
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = activeCode,
                        style = MonoLabelStyle,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp)
                    )
                }
                OutlinedButton(
                    onClick = { clipboard.setText(AnnotatedString(activeCode)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Copy Snippet")
                }
            }
        }
    }
}

@Composable
private fun E2eeAndWebhookFormSection(
    state: GatewayUiState,
    onSaveE2ee: (enabled: Boolean, passphrase: String?) -> Unit,
    onAddWebhook: (label: String, url: String, secret: String) -> Unit
) {
    var e2eeEnabled by rememberSaveable(state.config.e2eeEnabled) { mutableStateOf(state.config.e2eeEnabled) }
    var passphrase by rememberSaveable { mutableStateOf("") }

    var whLabel by rememberSaveable { mutableStateOf("") }
    var whUrl by rememberSaveable { mutableStateOf("") }
    var whSecret by rememberSaveable { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // E2EE Card
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.EnhancedEncryption, contentDescription = null, tint = EmeraldSignal)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("End-to-End Encryption (E2EE)", style = MaterialTheme.typography.titleMedium)
                    }
                    Switch(
                        checked = e2eeEnabled,
                        onCheckedChange = { e2eeEnabled = it },
                        modifier = Modifier.testTag("e2ee_switch")
                    )
                }
                Text(
                    text = "Optional AES-256-GCM payload encryption for inbound webhooks and encrypted /v1/messages/send requests.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = {
                        Text(
                            if (state.config.hasE2eePassphrase) "Update E2EE Passphrase (optional)"
                            else "Set E2EE Passphrase"
                        )
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        onSaveE2ee(e2eeEnabled, passphrase.takeIf { it.isNotBlank() })
                        passphrase = ""
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text("Save E2EE Policy")
                }
            }
        }

        // Add Webhook Card
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Add CloudEvents Webhook", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Receives message.phone.received, message.phone.sent, message.phone.delivered, and message.send.failed.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = whLabel,
                    onValueChange = { whLabel = it },
                    label = { Text("Label (e.g. Production CRM)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = whUrl,
                    onValueChange = { whUrl = it },
                    label = { Text("HTTPS Webhook URL") },
                    placeholder = { Text("https://example.com/webhooks/sms") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("webhook_url_input")
                )
                OutlinedTextField(
                    value = whSecret,
                    onValueChange = { whSecret = it },
                    label = { Text("HMAC Signing Secret (optional)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        onAddWebhook(whLabel, whUrl, whSecret)
                        whLabel = ""
                        whUrl = ""
                        whSecret = ""
                    },
                    enabled = whUrl.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("add_webhook_button")
                ) {
                    Text("Add Webhook Endpoint")
                }
            }
        }
    }
}

@Composable
private fun WebhookEndpointCard(
    endpoint: WebhookEndpointEntity,
    onToggle: (Boolean) -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = endpoint.label, style = MaterialTheme.typography.titleMedium)
                    Text(text = endpoint.url, style = MonoLabelStyle, color = CyanElectric)
                }
                Switch(checked = endpoint.isEnabled, onCheckedChange = onToggle)
            }
            if (endpoint.lastTriggeredAt != null) {
                Text(
                    text = "Last: HTTP ${endpoint.lastStatusCode ?: "--"} • ${endpoint.lastError ?: "OK"} (${formatTimestamp(endpoint.lastTriggeredAt)})",
                    style = MonoLabelStyle,
                    color = if (endpoint.lastError == null) EmeraldSignal else CoralAlert
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onTest,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text("Send Test Ping")
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete webhook", tint = CoralAlert)
                }
            }
        }
    }
}

@Composable
private fun RemoteHubConsoleSection(
    state: GatewayUiState,
    onSaveApiKey: (String) -> Unit,
    onCheckHealth: () -> Unit,
    onFetchUsage: () -> Unit,
    onSendSms: (to: String, message: String) -> Unit,
    onSendEmail: (to: String, subject: String, text: String) -> Unit,
    onSendOtp: (recipient: String, channel: String) -> Unit,
    onVerifyOtp: (recipient: String, code: String) -> Unit
) {
    val console = state.apiConsole
    var apiKeyInput by rememberSaveable { mutableStateOf("") }
    var channelTab by rememberSaveable { mutableIntStateOf(0) }

    var smsTo by rememberSaveable { mutableStateOf("") }
    var smsBody by rememberSaveable { mutableStateOf("") }
    var emailTo by rememberSaveable { mutableStateOf("") }
    var emailSubject by rememberSaveable { mutableStateOf("") }
    var emailBody by rememberSaveable { mutableStateOf("") }
    var otpRecipient by rememberSaveable { mutableStateOf("") }
    var otpChannel by rememberSaveable { mutableStateOf("sms") }
    var otpCode by rememberSaveable { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (console.isLoading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        if (!console.lastOutputMessage.isNullOrBlank()) {
            val tone = if (console.lastOutputSuccess) EmeraldSignal else CoralAlert
            Surface(
                shape = MaterialTheme.shapes.small,
                color = tone.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, tone.copy(alpha = 0.45f))
            ) {
                Text(
                    text = console.lastOutputMessage,
                    style = MonoBodyStyle,
                    color = tone,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp)
                )
            }
        }

        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Remote ALO Hub API Key", style = MaterialTheme.typography.titleMedium)
                    StatusPill(
                        label = if (state.config.hasPublicApiKey) "KEY SAVED" else "UNSET",
                        toneColor = if (state.config.hasPublicApiKey) EmeraldSignal else CoralAlert
                    )
                }
                Text(
                    text = "${state.config.serverBaseUrl}/api/communication/v1 • Key: ${state.config.maskedPublicApiKey}",
                    style = MonoLabelStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it },
                    label = { Text("Paste ALO_API_KEY") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("alo_api_key_input")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            onSaveApiKey(apiKeyInput)
                            apiKeyInput = ""
                        },
                        enabled = apiKeyInput.isNotBlank(),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("save_api_key_button")
                    ) {
                        Text("Save Key")
                    }
                    if (state.config.hasPublicApiKey) {
                        OutlinedButton(
                            onClick = { onSaveApiKey("") },
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("Clear")
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onCheckHealth,
                enabled = !console.isLoading,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("check_health_button")
            ) {
                Icon(Icons.Default.HealthAndSafety, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("GET /health")
            }
            OutlinedButton(
                onClick = onFetchUsage,
                enabled = !console.isLoading && state.config.hasPublicApiKey,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("fetch_usage_button")
            ) {
                Icon(Icons.Default.BarChart, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("GET /usage")
            }
        }

        console.usageResult?.let { usage ->
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("Internal Dispatch Summary ($0 External Cost)", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "SMS: ${usage.smsCount ?: 0} • Email: ${usage.emailCount ?: 0} • WhatsApp: ${usage.whatsappCount ?: 0} • OTP: ${usage.otpCount ?: 0}",
                        style = MonoBodyStyle
                    )
                    Text(
                        text = "Internal API Requests: ${usage.apiRequests ?: 0} • Self-Hosted Free Mode",
                        style = MonoLabelStyle,
                        color = CyanElectric
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = channelTab == 0,
                onClick = { channelTab = 0 },
                leadingIcon = { Icon(Icons.Default.Sms, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("SMS") }
            )
            FilterChip(
                selected = channelTab == 1,
                onClick = { channelTab = 1 },
                leadingIcon = { Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("Email") }
            )
            FilterChip(
                selected = channelTab == 2,
                onClick = { channelTab = 2 },
                leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("OTP") }
            )
        }

        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (channelTab) {
                    0 -> {
                        OutlinedTextField(value = smsTo, onValueChange = { smsTo = it }, label = { Text("To (E.164)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = smsBody, onValueChange = { smsBody = it }, label = { Text("Message") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                        Button(
                            onClick = { onSendSms(smsTo, smsBody) },
                            enabled = !console.isLoading && state.config.hasPublicApiKey && smsTo.isNotBlank() && smsBody.isNotBlank(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) { Text("Send via Remote SMS API") }
                    }

                    1 -> {
                        OutlinedTextField(value = emailTo, onValueChange = { emailTo = it }, label = { Text("Recipient Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = emailSubject, onValueChange = { emailSubject = it }, label = { Text("Subject") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = emailBody, onValueChange = { emailBody = it }, label = { Text("Plain Text Body") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                        Button(
                            onClick = { onSendEmail(emailTo, emailSubject, emailBody) },
                            enabled = !console.isLoading && state.config.hasPublicApiKey && emailTo.isNotBlank() && emailSubject.isNotBlank(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) { Text("Send via SMTP Gateway") }
                    }

                    else -> {
                        OutlinedTextField(value = otpRecipient, onValueChange = { otpRecipient = it }, label = { Text("Phone or Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = otpChannel == "sms", onClick = { otpChannel = "sms" }, label = { Text("SMS OTP") })
                            FilterChip(selected = otpChannel == "email", onClick = { otpChannel = "email" }, label = { Text("Email OTP") })
                        }
                        Button(
                            onClick = { onSendOtp(otpRecipient, otpChannel) },
                            enabled = !console.isLoading && state.config.hasPublicApiKey && otpRecipient.isNotBlank(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) { Text("Generate & Send OTP") }
                        OutlinedTextField(value = otpCode, onValueChange = { otpCode = it }, label = { Text("Verification Code") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(
                            onClick = { onVerifyOtp(otpRecipient, otpCode) },
                            enabled = !console.isLoading && state.config.hasPublicApiKey && otpRecipient.isNotBlank() && otpCode.isNotBlank(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) { Text("Verify OTP") }
                    }
                }
            }
        }
    }
}
