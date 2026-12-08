package com.example.gateway.calling.ui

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
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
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
import androidx.compose.ui.unit.dp
import com.example.gateway.calling.data.BoundProjectEntity
import com.example.gateway.data.local.SimConfigEntity
import com.example.gateway.ui.components.StatusPill
import com.example.gateway.ui.components.formatTimestamp
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyanElectric
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoBodyStyle
import com.example.ui.theme.MonoLabelStyle

private data class ProjectTemplate(
    val name: String,
    val code: String,
    val baseUrl: String,
    val email: String,
    val phone: String,
    val branch: String
)

private val ALO_TEMPLATES = listOf(
    ProjectTemplate("ALO Education CRM", "ALO_EDUCATION", "https://alolabs.net", "admissions@aloeducation.com", "+8801805020100", "DHK-MAIN"),
    ProjectTemplate("ALO Marketing", "ALO_MARKETING", "https://alolabs.net", "campaigns@alolabs.net", "+8801805020102", "ALL"),
    ProjectTemplate("ALO English", "ALO_ENGLISH", "https://alolabs.net", "english@alolabs.net", "+8801805020103", "ALL"),
    ProjectTemplate("ALO Learn", "ALO_LEARN", "https://alolabs.net", "learn@alolabs.net", "+8801805020104", "ALL"),
    ProjectTemplate("ALO AI", "ALO_AI", "https://alolabs.net", "ai@alolabs.net", "+8801805020105", "ALL")
)

@Composable
fun PrivateProjectsSection(
    projects: List<BoundProjectEntity>,
    revealedKeys: Map<String, String>,
    simConfigs: List<SimConfigEntity>,
    localIps: List<String>,
    localPort: Int,
    onBindProject: (
        name: String,
        productCode: String,
        baseUrl: String,
        webhookUrl: String,
        senderPhone: String,
        senderEmail: String,
        smtpHost: String,
        simSubId: Int?,
        branchScope: String,
        channelsCsv: String,
        allowPrivateLanHttp: Boolean
    ) -> Unit,
    onRevealKey: (String) -> Unit,
    onRotateKey: (String) -> Unit,
    onToggleActive: (String, Boolean) -> Unit,
    onDeleteProject: (String) -> Unit
) {
    var projectName by rememberSaveable { mutableStateOf("ALO Education CRM") }
    var productCode by rememberSaveable { mutableStateOf("ALO_EDUCATION") }
    var baseUrl by rememberSaveable { mutableStateOf("https://alolabs.net") }
    var webhookUrl by rememberSaveable { mutableStateOf("") }
    var senderPhone by rememberSaveable { mutableStateOf("+8801805020100") }
    var senderEmail by rememberSaveable { mutableStateOf("admissions@aloeducation.com") }
    var smtpHost by rememberSaveable { mutableStateOf("smtp.gmail.com:587") }
    var branchScope by rememberSaveable { mutableStateOf("ALL") }
    var selectedSimSubId by rememberSaveable { mutableStateOf<Int?>(null) }
    var allowLanHttp by rememberSaveable { mutableStateOf(true) }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Private Lock Guarantee Banner
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = EmeraldSignal.copy(alpha = 0.11f),
            border = BorderStroke(1.dp, EmeraldSignal.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = EmeraldSignal, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Private Internal ALO Connectors", style = MaterialTheme.typography.titleMedium)
                    }
                    StatusPill(label = "PRIVATE ONLY", toneColor = EmeraldSignal)
                }
                Text(
                    text = "httpSMS-style SIM, Phone, Gmail/SMTP & Webhook plug-in for every ALO project — locked strictly to internal ALO API keys with zero public registration or third-party cloud lock-in.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Bind New Internal ALO Project Card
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
                Text("Bind Phone SIM + Gmail to an ALO Project", style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ALO_TEMPLATES.forEach { tpl ->
                        FilterChip(
                            selected = productCode == tpl.code,
                            onClick = {
                                projectName = tpl.name
                                productCode = tpl.code
                                baseUrl = tpl.baseUrl
                                senderEmail = tpl.email
                                senderPhone = tpl.phone
                                branchScope = tpl.branch
                            },
                            label = { Text(tpl.name) }
                        )
                    }
                }

                OutlinedTextField(
                    value = projectName,
                    onValueChange = { projectName = it },
                    label = { Text("Project Name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("project_name_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = productCode,
                        onValueChange = { productCode = it.uppercase() },
                        label = { Text("Code") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = branchScope,
                        onValueChange = { branchScope = it.uppercase() },
                        label = { Text("Branch Scope") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Project CRM / App URL (HTTPS or Private LAN)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = webhookUrl,
                    onValueChange = { webhookUrl = it },
                    label = { Text("Project Inbound SMS/Call Webhook URL (optional)") },
                    placeholder = { Text("https://alolabs.net/api/internal/webhook") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = senderPhone,
                        onValueChange = { senderPhone = it },
                        label = { Text("Assigned SIM Phone") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = senderEmail,
                        onValueChange = { senderEmail = it },
                        label = { Text("Bound Gmail / Sender Email") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = smtpHost,
                    onValueChange = { smtpHost = it },
                    label = { Text("SMTP Relay Host (configured on project backend)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (simConfigs.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = selectedSimSubId == null,
                            onClick = { selectedSimSubId = null },
                            label = { Text("Auto SIM") }
                        )
                        simConfigs.forEach { sim ->
                            FilterChip(
                                selected = selectedSimSubId == sim.subscriptionId,
                                onClick = { selectedSimSubId = sim.subscriptionId },
                                label = { Text("SIM ${sim.slotIndex + 1}: ${sim.carrierName}") }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Allow private LAN HTTP endpoints (192.168.x / 10.x)",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = allowLanHttp, onCheckedChange = { allowLanHttp = it })
                }

                Button(
                    onClick = {
                        onBindProject(
                            projectName,
                            productCode,
                            baseUrl,
                            webhookUrl,
                            senderPhone,
                            senderEmail,
                            smtpHost,
                            selectedSimSubId,
                            branchScope,
                            "SMS,EMAIL,OTP,CALLING,WHATSAPP_POOL,WEBHOOK",
                            allowLanHttp
                        )
                    },
                    enabled = projectName.isNotBlank() && baseUrl.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("bind_project_button")
                ) {
                    Icon(Icons.Default.AddLink, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Bind Internal Project & Issue Private Key")
                }
            }
        }

        if (projects.isEmpty()) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
            ) {
                Text(
                    text = "No internal projects bound yet. Bind your first ALO project above to issue a scoped x-api-key and copy-paste integration code.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            projects.forEach { prj ->
                BoundProjectCard(
                    project = prj,
                    revealedKey = revealedKeys[prj.id],
                    phoneIp = localIps.firstOrNull() ?: "YOUR_PHONE_IP",
                    port = localPort,
                    onRevealKey = { onRevealKey(prj.id) },
                    onRotateKey = { onRotateKey(prj.id) },
                    onToggleActive = { onToggleActive(prj.id, it) },
                    onDelete = { onDeleteProject(prj.id) }
                )
            }
        }
    }
}

@Composable
private fun BoundProjectCard(
    project: BoundProjectEntity,
    revealedKey: String?,
    phoneIp: String,
    port: Int,
    onRevealKey: () -> Unit,
    onRotateKey: () -> Unit,
    onToggleActive: (Boolean) -> Unit,
    onDelete: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var snippetTab by rememberSaveable(project.id) { mutableIntStateOf(0) }
    val keyToken = revealedKey ?: "<COPY_SCOPED_X_API_KEY>"
    val localUrl = "http://$phoneIp:$port/v1/messages/send"
    val otpUrl = "http://$phoneIp:$port/v1/otp/send"

    val snippetText = when (snippetTab) {
        0 -> """
            # Zero-Cost Student OTP (WhatsApp -> Android SIM -> Gmail)
            curl -X POST $otpUrl \
              -H "Content-Type: application/json" \
              -H "x-api-key: $keyToken" \
              -d '{"phone":"+8801711000000","email":"student@alo.edu","companyCode":"${project.productCode}","preferWhatsApp":true}'
        """.trimIndent()
        1 -> """
            curl -X POST $localUrl \
              -H "Content-Type: application/json" \
              -H "x-api-key: $keyToken" \
              -d '{"to":"+8801711000000","content":"${project.name}: OTP 482910"}'
        """.trimIndent()
        2 -> """
            // PHP / Laravel / CRM Integration (${project.name})
            ${'$'}ch = curl_init("$otpUrl");
            curl_setopt_array(${'$'}ch, [
              CURLOPT_POST => true,
              CURLOPT_HTTPHEADER => ["Content-Type: application/json", "x-api-key: $keyToken"],
              CURLOPT_POSTFIELDS => json_encode(["phone" => "+8801711000000", "companyCode" => "${project.productCode}", "preferWhatsApp" => true]),
              CURLOPT_RETURNTRANSFER => true
            ]);
            ${'$'}res = curl_exec(${'$'}ch);
        """.trimIndent()
        else -> """
            // Node.js / Express Free OTP Integration (${project.name})
            await fetch("$otpUrl", {
              method: "POST",
              headers: { "Content-Type": "application/json", "x-api-key": "$keyToken" },
              body: JSON.stringify({ phone: "+8801711000000", companyCode: "${project.productCode}", preferWhatsApp: true })
            });
        """.trimIndent()
    }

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
                    Text(project.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "${project.productCode} • Branch: ${project.branchScope} • SIM: ${project.assignedSimSubscriptionId ?: "Auto"}",
                        style = MonoLabelStyle,
                        color = CyanElectric
                    )
                }
                Switch(checked = project.isActive, onCheckedChange = onToggleActive)
            }

            Text(
                text = "Phone: ${project.senderPhoneLabel.ifBlank { "Device SIM" }} • Mail: ${project.senderEmailAddress.ifBlank { "N/A" }} (${project.smtpHostLabel.ifBlank { "Server SMTP" }})",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = revealedKey ?: project.keyPrefix,
                    style = MonoBodyStyle,
                    color = if (project.isActive) EmeraldSignal else AmberTelemetry,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onRevealKey, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(
                        imageVector = if (revealedKey != null) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = "Reveal or hide project key"
                    )
                }
                if (revealedKey != null) {
                    IconButton(
                        onClick = { clipboard.setText(AnnotatedString(revealedKey)) },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy project API key")
                    }
                }
                IconButton(onClick = onRotateKey, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(Icons.Default.Autorenew, contentDescription = "Rotate project key")
                }
                IconButton(onClick = onDelete, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete project binding", tint = CoralAlert)
                }
            }

            if (project.lastUsedAt != null) {
                Text(
                    text = "Last request authenticated: ${formatTimestamp(project.lastUsedAt)}",
                    style = MonoLabelStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(selected = snippetTab == 0, onClick = { snippetTab = 0 }, label = { Text("Free OTP") })
                FilterChip(selected = snippetTab == 1, onClick = { snippetTab = 1 }, label = { Text("SMS cURL") })
                FilterChip(selected = snippetTab == 2, onClick = { snippetTab = 2 }, label = { Text("PHP/CRM") })
                FilterChip(selected = snippetTab == 3, onClick = { snippetTab = 3 }, label = { Text("Node.js") })
            }

            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Text(
                    text = snippetText,
                    style = MonoLabelStyle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp)
                )
            }

            OutlinedButton(
                onClick = { clipboard.setText(AnnotatedString(snippetText)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Copy ${project.name} Connector Code")
            }
        }
    }
}
