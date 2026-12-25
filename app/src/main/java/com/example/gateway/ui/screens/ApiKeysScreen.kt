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
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.gateway.security.AuthHeaderScheme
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ApiKeysScreen(
    state: GatewayUiState,
    onBack: () -> Unit,
    onSaveBackendAuth: (
        serverBaseUrl: String,
        authHeaderScheme: AuthHeaderScheme,
        authEndpointPath: String,
        primaryApiKey: String?,
        secondaryApiKey: String?
    ) -> Unit,
    onGenerateBackendToken: () -> Unit,
    onToggleRevealTokens: () -> Unit,
    onVerifyAuth: () -> Unit,
    onClearTokens: () -> Unit,
    onRotateDeviceToken: () -> Unit,
    onRotateLocalApiKey: () -> Unit,
    onToggleRevealLocalApiKey: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val config = state.config
    val clipboard = LocalClipboardManager.current

    var serverUrl by rememberSaveable(config.serverBaseUrl) { mutableStateOf(config.serverBaseUrl) }
    var authPath by rememberSaveable(config.authEndpointPath) { mutableStateOf(config.authEndpointPath) }
    var selectedSchemeName by rememberSaveable(config.authHeaderScheme.name) { mutableStateOf(config.authHeaderScheme.name) }
    var primaryKeyInput by rememberSaveable { mutableStateOf("") }
    var secondaryKeyInput by rememberSaveable { mutableStateOf("") }
    var showPrimaryInput by rememberSaveable { mutableStateOf(false) }
    var showClearDialog by rememberSaveable { mutableStateOf(false) }

    val selectedScheme = AuthHeaderScheme.fromStored(selectedSchemeName)
    val revealedPair = state.revealedApiAuthTokens

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear Stored API Tokens?") },
            text = {
                Text("This permanently wipes the encrypted primary and secondary backend API keys from Android Keystore on this device.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearDialog = false
                        onClearTokens()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CoralAlert),
                    modifier = Modifier.testTag("confirm_clear_api_tokens_button")
                ) {
                    Text("Wipe Tokens")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("api_keys_screen")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("api_keys_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back"
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "API Keys & Auth Tokens",
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Encrypted with Android Keystore AES-256-GCM",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            StatusPill(
                label = if (config.hasPublicApiKey) "KEY SET" else "UNSET",
                toneColor = if (config.hasPublicApiKey) EmeraldSignal else AmberTelemetry
            )
            Spacer(modifier = Modifier.width(8.dp))
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("api_keys_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Backend Auth Verification Banner
            if (config.lastAuthCheckAt > 0L) {
                item {
                    val ok = config.lastAuthCheckOk == true
                    val tone = if (ok) EmeraldSignal else CoralAlert
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = tone.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, tone.copy(alpha = 0.45f)),
                        modifier = Modifier.testTag("api_auth_status_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (ok) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                                contentDescription = if (ok) "Auth verified" else "Auth failed",
                                tint = tone
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (ok) "Backend Authentication Verified" else "Backend Authentication Failed",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = tone
                                )
                                Text(
                                    text = "${config.lastAuthCheckMessage.orEmpty()} • ${formatTimestamp(config.lastAuthCheckAt)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Main API Key Configuration Card
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, CyanElectric.copy(alpha = 0.45f))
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.Key, contentDescription = null, tint = CyanElectric)
                                Text("Backend API Authentication", style = MaterialTheme.typography.titleMedium)
                            }
                            StatusPill(label = "HTTPS", toneColor = EmeraldSignal)
                        }

                        OutlinedTextField(
                            value = serverUrl,
                            onValueChange = { serverUrl = it },
                            label = { Text("Backend HTTPS Base URL") },
                            placeholder = { Text("https://alolabs.net") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("api_keys_server_url_input")
                        )

                        OutlinedTextField(
                            value = authPath,
                            onValueChange = { authPath = it },
                            label = { Text("Auth Verification Endpoint Path") },
                            placeholder = { Text("/api/v1/health") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("api_keys_auth_path_input")
                        )

                        Text(
                            text = "HTTP Authentication Header Scheme",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            AuthHeaderScheme.entries.forEach { scheme ->
                                FilterChip(
                                    selected = selectedScheme == scheme,
                                    onClick = { selectedSchemeName = scheme.name },
                                    label = { Text(scheme.label) },
                                    modifier = Modifier.testTag("auth_scheme_${scheme.name}")
                                )
                            }
                        }

                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = "Header preview: ${selectedScheme.headerName}: ${selectedScheme.formatHeaderValue(config.maskedPublicApiKey.ifBlank { "<token>" })}",
                                style = MonoBodyStyle,
                                color = CyanElectric,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp)
                            )
                        }

                        OutlinedTextField(
                            value = primaryKeyInput,
                            onValueChange = { primaryKeyInput = it },
                            label = { Text(if (config.hasPublicApiKey) "Primary API Key (saved — leave blank to keep)" else "Primary API Key / Bearer Token") },
                            placeholder = { Text("alo_live_... or JWT token") },
                            singleLine = true,
                            visualTransformation = if (showPrimaryInput) VisualTransformation.None else PasswordVisualTransformation(),
                            leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            trailingIcon = {
                                IconButton(
                                    onClick = { showPrimaryInput = !showPrimaryInput },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = if (showPrimaryInput) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (showPrimaryInput) "Hide input" else "Show input"
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("api_keys_primary_input")
                        )

                        OutlinedTextField(
                            value = secondaryKeyInput,
                            onValueChange = { secondaryKeyInput = it },
                            label = { Text(if (config.hasSecondaryApiKey) "Secondary / Fallback Token (saved)" else "Secondary / Fallback Token (optional)") },
                            placeholder = { Text("Zero-downtime rotation backup key") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            leadingIcon = { Icon(Icons.Default.EnhancedEncryption, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("api_keys_secondary_input")
                        )

                        Button(
                            onClick = {
                                onSaveBackendAuth(
                                    serverUrl,
                                    selectedScheme,
                                    authPath,
                                    primaryKeyInput.takeIf { it.isNotBlank() },
                                    secondaryKeyInput.takeIf { it.isNotBlank() }
                                )
                                primaryKeyInput = ""
                                secondaryKeyInput = ""
                            },
                            enabled = !state.isBusy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("save_api_auth_config_button")
                        ) {
                            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Save & Encrypt Auth Tokens")
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onVerifyAuth,
                                enabled = !state.isBusy && config.hasPublicApiKey,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("verify_api_auth_button")
                            ) {
                                Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Verify Auth")
                            }
                            OutlinedButton(
                                onClick = onGenerateBackendToken,
                                enabled = !state.isBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("generate_api_token_button")
                            ) {
                                Icon(Icons.Default.Autorenew, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Generate Key")
                            }
                        }
                    }
                }
            }

            // Stored Keystore Vault Summary
            item {
                SectionTitle(
                    title = "Android Keystore Token Vault",
                    subtitle = "Masked fingerprints — excluded from Android cloud backup & device transfer"
                )
            }

            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
                    modifier = Modifier.testTag("keystore_vault_summary_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TokenVaultRow("Primary API Key", config.maskedPublicApiKey, "SHA-256: ${config.publicApiKeyFingerprint}")
                        TokenVaultRow(
                            "Key Updated",
                            if (config.publicApiKeyUpdatedAt > 0L) formatTimestamp(config.publicApiKeyUpdatedAt) else "Never",
                            "Scheme: ${config.authHeaderScheme.headerName}"
                        )
                        TokenVaultRow("Secondary Token", config.maskedSecondaryApiKey, "SHA-256: ${config.secondaryApiKeyFingerprint}")
                        HorizontalDivider()
                        TokenVaultRow("Device Bearer Token", config.maskedDeviceToken, "SHA-256: ${config.deviceTokenFingerprint}")
                        TokenVaultRow("HMAC Signing Secret", config.maskedDeviceSecret, "SHA-256: ${config.deviceSecretFingerprint}")
                        TokenVaultRow("Local LAN HTTP Key", config.maskedLocalServerApiKey, "Port ${config.localServerPort} • x-api-key")

                        if (revealedPair != null) {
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
                                    if (revealedPair.first.isNotBlank()) {
                                        CopyableSecretRow(
                                            label = "REVEALED PRIMARY API KEY",
                                            secret = revealedPair.first,
                                            onCopy = { clipboard.setText(AnnotatedString(revealedPair.first)) }
                                        )
                                    }
                                    if (revealedPair.second.isNotBlank()) {
                                        CopyableSecretRow(
                                            label = "REVEALED SECONDARY TOKEN",
                                            secret = revealedPair.second,
                                            onCopy = { clipboard.setText(AnnotatedString(revealedPair.second)) }
                                        )
                                    }
                                }
                            }
                        }

                        if (!state.revealedLocalApiKey.isNullOrBlank()) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = CyanElectric.copy(alpha = 0.08f),
                                border = BorderStroke(1.dp, CyanElectric.copy(alpha = 0.45f))
                            ) {
                                CopyableSecretRow(
                                    label = "REVEALED LOCAL LAN API KEY",
                                    secret = state.revealedLocalApiKey,
                                    onCopy = { clipboard.setText(AnnotatedString(state.revealedLocalApiKey)) },
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onToggleRevealTokens,
                                enabled = !state.isBusy && (config.hasPublicApiKey || config.hasSecondaryApiKey),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("reveal_api_tokens_button")
                            ) {
                                Icon(
                                    imageVector = if (revealedPair != null) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (revealedPair != null) "Hide Keys" else "Reveal Keys")
                            }
                            OutlinedButton(
                                onClick = { showClearDialog = true },
                                enabled = !state.isBusy && (config.hasPublicApiKey || config.hasSecondaryApiKey),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = CoralAlert),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("clear_api_tokens_button")
                            ) {
                                Icon(Icons.Default.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Wipe Keys")
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onRotateDeviceToken,
                                enabled = !state.isBusy && config.hasDeviceToken,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("apikeys_rotate_device_token_button")
                            ) {
                                Icon(Icons.Default.Autorenew, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Rotate Node")
                            }
                            OutlinedButton(
                                onClick = onRotateLocalApiKey,
                                enabled = !state.isBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("apikeys_rotate_local_key_button")
                            ) {
                                Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Rotate LAN")
                            }
                        }

                        TextButton(
                            onClick = onToggleRevealLocalApiKey,
                            enabled = config.hasLocalServerApiKey,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("apikeys_toggle_local_reveal_button")
                        ) {
                            Text(if (state.revealedLocalApiKey != null) "Hide Local LAN Key" else "Reveal Local LAN Key")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TokenVaultRow(label: String, value: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(value, style = MonoBodyStyle, color = CyanElectric)
        }
        Text(
            text = subtitle,
            style = MonoLabelStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun CopyableSecretRow(
    label: String,
    secret: String,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MonoLabelStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text = secret,
                style = MonoBodyStyle,
                color = CyanElectric,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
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
