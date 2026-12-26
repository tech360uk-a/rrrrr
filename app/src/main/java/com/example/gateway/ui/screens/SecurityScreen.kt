package com.example.gateway.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.example.gateway.ui.GatewayUiState
import com.example.gateway.ui.components.AppUpdateCard
import com.example.gateway.ui.components.SectionTitle
import com.example.gateway.ui.components.StatusPill
import com.example.gateway.ui.components.formatTimestamp
import com.example.gateway.ui.components.statusToneColor
import com.example.gateway.update.AppReleaseInfo
import com.example.gateway.update.AppUpdateState
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyanElectric
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoBodyStyle
import com.example.ui.theme.MonoLabelStyle

@Composable
fun SecurityScreen(
    state: GatewayUiState,
    onRotateToken: () -> Unit,
    onRevokeDevice: () -> Unit,
    onToggleRevealNodeCredentials: () -> Unit,
    onRegenerateNodeSecret: () -> Unit,
    onSaveSettings: (
        baseUrl: String,
        deviceName: String,
        pollIntervalSec: Int,
        heartbeatIntervalSec: Int,
        maxPerMinute: Int,
        maxPerHour: Int,
        forwardInbound: Boolean
    ) -> Unit,
    onOpenEnrollment: () -> Unit = {},
    onOpenApiKeys: () -> Unit = {},
    onOpenBackendEndpoint: () -> Unit = {},
    updateState: AppUpdateState = AppUpdateState.Idle,
    onCheckForUpdates: () -> Unit = {},
    onDownloadUpdate: (AppReleaseInfo) -> Unit = {},
    onOpenInstallPermission: () -> Unit = {},
    onInstallUpdate: (AppReleaseInfo, String) -> Unit = { _, _ -> },
    onSaveUpdateSettings: (autoCheck: Boolean, customUrl: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val config = state.config
    val clipboard = LocalClipboardManager.current
    var showRevokeDialog by rememberSaveable { mutableStateOf(false) }

    var baseUrl by rememberSaveable(config.serverBaseUrl) { mutableStateOf(config.serverBaseUrl) }
    var deviceName by rememberSaveable(config.deviceName) { mutableStateOf(config.deviceName) }
    var pollInterval by rememberSaveable(config.pollingIntervalSeconds) { mutableStateOf(config.pollingIntervalSeconds.toString()) }
    var heartbeatInterval by rememberSaveable(config.heartbeatIntervalSeconds) { mutableStateOf(config.heartbeatIntervalSeconds.toString()) }
    var maxPerMinute by rememberSaveable(config.maxMessagesPerMinute) { mutableStateOf(config.maxMessagesPerMinute.toString()) }
    var maxPerHour by rememberSaveable(config.maxMessagesPerHour) { mutableStateOf(config.maxMessagesPerHour.toString()) }
    var forwardInbound by rememberSaveable(config.forwardInboundSms) { mutableStateOf(config.forwardInboundSms) }

    if (showRevokeDialog) {
        AlertDialog(
            onDismissRequest = { showRevokeDialog = false },
            title = { Text("Revoke Device Credentials?") },
            text = {
                Text("This wipes encrypted device tokens from Android Keystore and notifies ALO Labs to revoke this node immediately.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRevokeDialog = false
                        onRevokeDevice()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CoralAlert)
                ) {
                    Text("Revoke Now")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRevokeDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionTitle(
                title = "Security & Policy",
                subtitle = "Android Keystore AES-256-GCM credentials & rate limits"
            )
        }

        // Credentials & Token Lifecycle Card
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
                            Text("Keystore Credential Vault", style = MaterialTheme.typography.titleMedium)
                        }
                        StatusPill(
                            label = config.enrollmentStatus.label,
                            toneColor = statusToneColor(config.enrollmentStatus.name)
                        )
                    }
                    KeyValueMonoRow("Device ID", config.deviceId.ifBlank { "Pending" })
                    KeyValueMonoRow("Organization", config.organizationId.ifBlank { "Unassigned" })
                    KeyValueMonoRow("Device Token", config.maskedDeviceToken)
                    KeyValueMonoRow("Token SHA-256", config.deviceTokenFingerprint)
                    KeyValueMonoRow("API Secret Key", config.maskedDeviceSecret)
                    KeyValueMonoRow("Secret SHA-256", config.deviceSecretFingerprint)
                    KeyValueMonoRow("Last Rotated", formatTimestamp(config.lastRotatedAt))
                    KeyValueMonoRow(
                        "Token Expires",
                        if (config.tokenExpiresAt > 0L) formatTimestamp(config.tokenExpiresAt) else "Server Policy"
                    )

                    state.revealedNodeCredentials?.let { (revealedId, revealedSecret) ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = EmeraldSignal.copy(alpha = 0.08f),
                            border = BorderStroke(1.dp, EmeraldSignal.copy(alpha = 0.45f))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Device ID", style = MonoLabelStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(revealedId, style = MonoBodyStyle, color = CyanElectric)
                                    }
                                    IconButton(
                                        onClick = { clipboard.setText(AnnotatedString(revealedId)) },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy Device ID", tint = CyanElectric)
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("API Secret Key", style = MonoLabelStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(revealedSecret, style = MonoBodyStyle, color = CyanElectric)
                                    }
                                    IconButton(
                                        onClick = { clipboard.setText(AnnotatedString(revealedSecret)) },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy API Secret Key", tint = CyanElectric)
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
                            onClick = onToggleRevealNodeCredentials,
                            enabled = !state.isBusy && config.hasDeviceSecret,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("reveal_node_secret_button")
                        ) {
                            Icon(
                                imageVector = if (state.revealedNodeCredentials != null) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = null
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (state.revealedNodeCredentials != null) "Hide Secret" else "Reveal Secret")
                        }
                        OutlinedButton(
                            onClick = onRegenerateNodeSecret,
                            enabled = !state.isBusy,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("regenerate_node_secret_button")
                        ) {
                            Icon(Icons.Default.Autorenew, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Regenerate")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onRotateToken,
                            enabled = !state.isBusy && config.hasDeviceToken,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("rotate_token_button")
                        ) {
                            Icon(Icons.Default.Autorenew, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Rotate")
                        }
                        OutlinedButton(
                            onClick = { showRevokeDialog = true },
                            enabled = !state.isBusy && (config.hasDeviceToken || config.hasDeviceSecret),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = CoralAlert),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("revoke_device_button")
                        ) {
                            Icon(Icons.Default.DeleteForever, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Revoke")
                        }
                    }

                    Button(
                        onClick = onOpenEnrollment,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("security_open_qr_enrollment_button")
                    ) {
                        Icon(Icons.Default.QrCode2, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Open QR & Cluster Enrollment Flow")
                    }
                    OutlinedButton(
                        onClick = onOpenApiKeys,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("security_open_api_keys_button")
                    ) {
                        Icon(Icons.Default.Key, contentDescription = null, tint = CyanElectric)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Manage API Keys & Auth Tokens")
                    }
                    OutlinedButton(
                        onClick = onOpenBackendEndpoint,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("security_open_backend_endpoint_button")
                    ) {
                        Icon(Icons.Default.CloudSync, contentDescription = null, tint = CyanElectric)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Configure Backend API Endpoint")
                    }
                }
            }
        }

        // Gateway Rate Limits & Intervals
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
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Node Sync & Rate Limit Policy", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("ALO Labs HTTPS Endpoint") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_url_input")
                    )
                    OutlinedTextField(
                        value = deviceName,
                        onValueChange = { deviceName = it },
                        label = { Text("Device Display Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = pollInterval,
                            onValueChange = { pollInterval = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Poll (sec)") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_poll_input")
                        )
                        OutlinedTextField(
                            value = heartbeatInterval,
                            onValueChange = { heartbeatInterval = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Heartbeat (sec)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = maxPerMinute,
                            onValueChange = { maxPerMinute = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Max SMS / min") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_rate_limit_input")
                        )
                        OutlinedTextField(
                            value = maxPerHour,
                            onValueChange = { maxPerHour = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Max SMS / hr") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Forward Inbound SMS", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = "Relay SMS_RECEIVED messages to /devices/inbound",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = forwardInbound,
                            onCheckedChange = { forwardInbound = it }
                        )
                    }
                    Button(
                        onClick = {
                            onSaveSettings(
                                baseUrl,
                                deviceName,
                                pollInterval.toIntOrNull() ?: 15,
                                heartbeatInterval.toIntOrNull() ?: 30,
                                maxPerMinute.toIntOrNull() ?: 20,
                                maxPerHour.toIntOrNull() ?: 300,
                                forwardInbound
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("save_settings_button")
                    ) {
                        Text("Save Gateway Policy")
                    }
                }
            }
        }

        // In-Place Signed APK Auto-Update Card
        item {
            AppUpdateCard(
                updateState = updateState,
                autoCheckEnabled = config.autoCheckUpdates,
                lastUpdateCheckAt = config.lastUpdateCheckAt,
                customUpdateUrl = config.customUpdateUrl,
                defaultBackendUrl = config.serverBaseUrl,
                onCheckForUpdates = onCheckForUpdates,
                onDownloadUpdate = onDownloadUpdate,
                onOpenInstallPermission = onOpenInstallPermission,
                onInstallUpdate = onInstallUpdate,
                onSaveUpdateSettings = onSaveUpdateSettings
            )
        }
    }
}

@Composable
private fun KeyValueMonoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MonoLabelStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MonoBodyStyle,
            color = CyanElectric
        )
    }
}
