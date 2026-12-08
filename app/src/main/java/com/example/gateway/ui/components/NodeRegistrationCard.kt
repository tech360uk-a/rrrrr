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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.gateway.ui.GatewayUiState
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CyanElectric
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoBodyStyle
import com.example.ui.theme.MonoLabelStyle

@Composable
fun NodeRegistrationCard(
    state: GatewayUiState,
    onRegisterNode: (url: String, name: String, orgId: String, regenerateDeviceId: Boolean) -> Unit,
    onEnrollDevice: (token: String, url: String, name: String) -> Unit,
    onDismissRevealedSecret: () -> Unit,
    modifier: Modifier = Modifier
) {
    val config = state.config
    val clipboard = LocalClipboardManager.current

    var registrationMode by rememberSaveable { mutableIntStateOf(0) } // 0 = Self-Register, 1 = Token Enroll
    var serverUrl by rememberSaveable(config.serverBaseUrl) { mutableStateOf(config.serverBaseUrl) }
    var deviceName by rememberSaveable(config.deviceName) { mutableStateOf(config.deviceName) }
    var organizationId by rememberSaveable(config.organizationId) {
        mutableStateOf(config.organizationId.ifBlank { "ALO_CRM" })
    }
    var regenerateDeviceId by rememberSaveable { mutableStateOf(false) }
    var enrollmentToken by rememberSaveable { mutableStateOf("") }

    val isRegistered = config.hasDeviceToken || config.hasDeviceSecret

    Surface(
        modifier = modifier,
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isRegistered) "ALO CRM Gateway Registration" else "Register Phone as Gateway Node",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                StatusPill(
                    label = if (isRegistered) "REGISTERED" else "UNREGISTERED",
                    toneColor = if (isRegistered) EmeraldSignal else AmberTelemetry
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = registrationMode == 0,
                    onClick = { registrationMode = 0 },
                    label = { Text("Generate Device ID + Secret") },
                    modifier = Modifier.testTag("mode_self_register_chip")
                )
                FilterChip(
                    selected = registrationMode == 1,
                    onClick = { registrationMode = 1 },
                    label = { Text("Admin Token Enroll") },
                    modifier = Modifier.testTag("mode_token_enroll_chip")
                )
            }

            OutlinedTextField(
                value = serverUrl,
                onValueChange = { serverUrl = it },
                label = { Text("ALO CRM Hub URL (HTTPS)") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("server_url_input")
            )
            OutlinedTextField(
                value = deviceName,
                onValueChange = { deviceName = it },
                label = { Text("Device Label") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("device_name_input")
            )

            if (registrationMode == 0) {
                Text(
                    text = "Generates a unique Device ID and 256-bit Keystore-encrypted API Secret Key for HMAC-SHA256 authenticated ALO CRM sync & delivery status reporting.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = organizationId,
                    onValueChange = { organizationId = it },
                    label = { Text("CRM Organization / Branch") },
                    placeholder = { Text("ALO_CRM") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("org_id_input")
                )
                if (config.deviceId.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Generate New Device ID", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = "Current: ${config.deviceId}",
                                style = MonoLabelStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = regenerateDeviceId,
                            onCheckedChange = { regenerateDeviceId = it }
                        )
                    }
                }
                Button(
                    onClick = {
                        onRegisterNode(serverUrl, deviceName, organizationId, regenerateDeviceId)
                    },
                    enabled = !state.isBusy && serverUrl.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("register_node_button")
                ) {
                    Text(
                        text = if (config.hasDeviceSecret) {
                            "Rotate API Secret & Sync CRM"
                        } else {
                            "Register Node & Generate Secret"
                        }
                    )
                }

                state.revealedNodeCredentials?.let { (generatedId, generatedSecret) ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = EmeraldSignal.copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, EmeraldSignal.copy(alpha = 0.5f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Node Credentials (Keystore Vault)",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = EmeraldSignal
                                )
                                TextButton(onClick = onDismissRevealedSecret) {
                                    Icon(
                                        Icons.Default.VisibilityOff,
                                        contentDescription = "Hide credentials",
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Hide")
                                }
                            }
                            CopyableCredentialRow(
                                label = "Device ID",
                                value = generatedId,
                                onCopy = { clipboard.setText(AnnotatedString(generatedId)) }
                            )
                            CopyableCredentialRow(
                                label = "API Secret Key",
                                value = generatedSecret,
                                onCopy = { clipboard.setText(AnnotatedString(generatedSecret)) }
                            )
                            Text(
                                text = "Copy these credentials into ALO CRM Super Admin if pairing offline. Secrets remain encrypted inside Android Keystore.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } ?: if (config.hasDeviceSecret) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Device ID: ${config.deviceId}",
                                style = MonoLabelStyle,
                                color = CyanElectric
                            )
                            Text(
                                text = "API Secret Key: ${config.maskedDeviceSecret} (sha256:${config.deviceSecretFingerprint})",
                                style = MonoLabelStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else Unit
            } else {
                Text(
                    text = "Generate a single-use enrollment token in ALO Labs Super Admin (/admin/communication) to bind this device with server-issued credentials.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = enrollmentToken,
                    onValueChange = { enrollmentToken = it },
                    label = { Text("Enrollment Token") },
                    placeholder = { Text("alo_enroll_...") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("enrollment_token_input")
                )
                Button(
                    onClick = { onEnrollDevice(enrollmentToken, serverUrl, deviceName) },
                    enabled = !state.isBusy && enrollmentToken.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("enroll_device_button")
                ) {
                    Text(stringResource(R.string.action_enroll_device))
                }
            }
        }
    }
}

@Composable
private fun CopyableCredentialRow(
    label: String,
    value: String,
    onCopy: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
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
        IconButton(
            onClick = onCopy,
            modifier = Modifier.minimumInteractiveComponentSize()
        ) {
            Icon(
                imageVector = Icons.Default.ContentCopy,
                contentDescription = "Copy $label",
                tint = CyanElectric
            )
        }
    }
}
