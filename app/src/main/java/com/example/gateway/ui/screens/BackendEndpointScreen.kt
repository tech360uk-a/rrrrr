package com.example.gateway.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.gateway.security.BackendPlatformMode
import com.example.gateway.ui.GatewayUiState
import com.example.gateway.ui.components.SectionTitle
import com.example.gateway.ui.components.StatusPill
import com.example.gateway.ui.components.formatTimestamp
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyanElectric
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoBodyStyle
import com.example.ui.theme.MonoLabelStyle
import java.net.URI

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackendEndpointScreen(
    state: GatewayUiState,
    onBack: () -> Unit,
    onSaveEndpoint: (
        serverBaseUrl: String,
        platformMode: BackendPlatformMode,
        healthEndpointPath: String,
        pairingClaimPath: String,
        enrollmentPath: String,
        clearCredentialsOnOriginChange: Boolean
    ) -> Unit,
    onProbeEndpoint: (serverBaseUrl: String, healthEndpointPath: String) -> Unit,
    onOpenQrPairing: () -> Unit,
    onOpenApiKeys: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val config = state.config
    var serverUrl by rememberSaveable(config.serverBaseUrl) { mutableStateOf(config.serverBaseUrl) }
    var selectedModeName by rememberSaveable(config.backendPlatformMode.name) {
        mutableStateOf(config.backendPlatformMode.name)
    }
    var healthPath by rememberSaveable(config.healthEndpointPath) { mutableStateOf(config.healthEndpointPath) }
    var pairingClaimPath by rememberSaveable(config.pairingClaimPath) { mutableStateOf(config.pairingClaimPath) }
    var enrollmentPath by rememberSaveable(config.enrollmentPath) { mutableStateOf(config.enrollmentPath) }
    var wipeOnOriginChange by rememberSaveable { mutableStateOf(true) }
    var showOriginChangeDialog by rememberSaveable { mutableStateOf(false) }

    val selectedMode = BackendPlatformMode.fromStored(selectedModeName)
    val cleanCandidate = serverUrl.trim().trimEnd('/')
    val currentClean = config.serverBaseUrl.trim().trimEnd('/')
    val urlValidationError = validateEndpointPreview(cleanCandidate)
    val hasStoredCreds = config.hasDeviceToken || config.hasDeviceSecret || config.hasPublicApiKey || config.hasSecondaryApiKey
    val originChanged = !cleanCandidate.equals(currentClean, ignoreCase = true)

    fun commitSave() {
        onSaveEndpoint(
            cleanCandidate,
            selectedMode,
            healthPath,
            pairingClaimPath,
            enrollmentPath,
            wipeOnOriginChange
        )
    }

    if (showOriginChangeDialog) {
        AlertDialog(
            onDismissRequest = { showOriginChangeDialog = false },
            title = { Text("Switch Backend Host?") },
            text = {
                Text(
                    if (wipeOnOriginChange) {
                        "Changing the backend from $currentClean to $cleanCandidate will wipe existing device and API credentials from Keystore so tokens are never sent to a different server."
                    } else {
                        "Changing the backend from $currentClean to $cleanCandidate while keeping existing tokens may fail authentication or expose tokens to the new host. Continue only if both URLs are trusted aliases of the same backend."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showOriginChangeDialog = false
                        commitSave()
                    },
                    colors = if (wipeOnOriginChange) ButtonDefaults.buttonColors(containerColor = AmberTelemetry)
                    else ButtonDefaults.buttonColors(containerColor = CoralAlert),
                    modifier = Modifier.testTag("confirm_switch_backend_button")
                ) {
                    Text(if (wipeOnOriginChange) "Switch & Reset Tokens" else "Switch Anyway")
                }
            },
            dismissButton = {
                TextButton(onClick = { showOriginChangeDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("backend_endpoint_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("backend_endpoint_back_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                SectionTitle(
                    title = "Backend API Endpoint",
                    subtitle = "Connect this gateway node to your independent cloud instance",
                    modifier = Modifier.weight(1f)
                )
                StatusPill(
                    label = when (config.lastEndpointCheckOk) {
                        true -> "REACHABLE"
                        false -> "PROBE FAIL"
                        null -> "UNVERIFIED"
                    },
                    toneColor = when (config.lastEndpointCheckOk) {
                        true -> EmeraldSignal
                        false -> CoralAlert
                        null -> AmberTelemetry
                    }
                )
            }
        }

        // Active Endpoint Summary Card
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, CyanElectric.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CloudSync, contentDescription = null, tint = CyanElectric)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Active Cloud Instance", style = MaterialTheme.typography.titleMedium)
                        }
                        StatusPill(label = "TLS ONLY", toneColor = EmeraldSignal)
                    }
                    Text(
                        text = config.serverBaseUrl,
                        style = MonoBodyStyle.copy(fontWeight = FontWeight.SemiBold),
                        color = CyanElectric
                    )
                    Text(
                        text = "Mode: ${config.backendPlatformMode.label}",
                        style = MonoLabelStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Health: ${config.healthEndpointPath} • Claim: ${config.pairingClaimPath}",
                        style = MonoLabelStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (config.lastEndpointCheckAt > 0L) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (config.lastEndpointCheckOk == true) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = if (config.lastEndpointCheckOk == true) EmeraldSignal else CoralAlert,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "${config.lastEndpointCheckMessage.orEmpty()} (${formatTimestamp(config.lastEndpointCheckAt)})",
                                style = MonoLabelStyle,
                                color = if (config.lastEndpointCheckOk == true) EmeraldSignal else CoralAlert
                            )
                        }
                    }
                }
            }
        }

        // Dynamic Endpoint Editor Card
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Platform Profile & API URL", style = MaterialTheme.typography.titleMedium)

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        BackendPlatformMode.entries.forEach { mode ->
                            FilterChip(
                                selected = selectedMode == mode,
                                onClick = {
                                    selectedModeName = mode.name
                                    healthPath = mode.defaultHealthPath
                                    pairingClaimPath = mode.defaultPairingClaimPath
                                    enrollmentPath = mode.defaultEnrollmentPath
                                },
                                label = { Text(mode.label) },
                                modifier = Modifier.testTag("backend_mode_${mode.name.lowercase()}")
                            )
                        }
                    }

                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = { Text("Cloud Backend HTTPS Base URL") },
                        placeholder = { Text("https://api.your-domain.com") },
                        isError = urlValidationError != null,
                        supportingText = {
                            if (urlValidationError != null) {
                                Text(urlValidationError, color = CoralAlert)
                            } else {
                                Text("Trailing slashes are stripped automatically. Cleartext HTTP is blocked.")
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backend_url_input")
                    )

                    OutlinedTextField(
                        value = healthPath,
                        onValueChange = { healthPath = it },
                        label = { Text("Health Check Path") },
                        placeholder = { Text("/api/v1/health") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backend_health_path_input")
                    )

                    OutlinedTextField(
                        value = pairingClaimPath,
                        onValueChange = { pairingClaimPath = it },
                        label = { Text("QR Pairing Claim Path") },
                        placeholder = { Text("/api/v1/pairing-sessions/claim") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backend_pairing_path_input")
                    )

                    OutlinedTextField(
                        value = enrollmentPath,
                        onValueChange = { enrollmentPath = it },
                        label = { Text("Cluster Enrollment Path (legacy)") },
                        placeholder = { Text("/api/devices/enroll") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backend_enrollment_path_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = AmberTelemetry, modifier = Modifier.size(18.dp))
                            Column {
                                Text("Clear tokens on host change", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = "Recommended so existing tokens never leak to a different domain.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = wipeOnOriginChange,
                            onCheckedChange = { wipeOnOriginChange = it },
                            modifier = Modifier.testTag("wipe_on_origin_change_switch")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onProbeEndpoint(cleanCandidate, healthPath) },
                            enabled = !state.isBusy && urlValidationError == null,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("test_backend_connection_button")
                        ) {
                            Icon(Icons.Default.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test Health")
                        }
                        Button(
                            onClick = {
                                if (originChanged && hasStoredCreds) {
                                    showOriginChangeDialog = true
                                } else {
                                    commitSave()
                                }
                            },
                            enabled = !state.isBusy && urlValidationError == null,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("save_backend_endpoint_button")
                        ) {
                            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Save Endpoint")
                        }
                    }
                }
            }
        }

        // Next-step Pairing & Auth Actions
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, EmeraldSignal.copy(alpha = 0.4f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Connect & Authenticate Device", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "After saving and verifying your backend instance, pair this Android node using a single-use QR code or configure backend API keys.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onOpenQrPairing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("backend_open_qr_pairing_button")
                    ) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Open QR Scanner Pairing")
                    }
                    OutlinedButton(
                        onClick = onOpenApiKeys,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("backend_open_api_keys_button")
                    ) {
                        Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(18.dp), tint = CyanElectric)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Manage API Keys & Auth Tokens")
                    }
                }
            }
        }
    }
}

private fun validateEndpointPreview(cleanUrl: String): String? {
    if (cleanUrl.isBlank()) return "Enter an HTTPS backend URL."
    if (!cleanUrl.startsWith("https://")) return "URL must start with https:// (TLS enforced)."
    val uri = runCatching { URI(cleanUrl) }.getOrNull() ?: return "Malformed URL."
    if (uri.host.isNullOrBlank()) return "Include a valid domain or hostname."
    if (!uri.userInfo.isNullOrBlank() || !uri.rawQuery.isNullOrBlank() || !uri.rawFragment.isNullOrBlank()) {
        return "Do not include credentials, query strings, or fragments."
    }
    return null
}
