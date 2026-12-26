package com.example.gateway.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.gateway.update.AppReleaseInfo
import com.example.gateway.update.AppUpdateState
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyanElectric
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoLabelStyle

@Composable
fun AppUpdateCard(
    updateState: AppUpdateState,
    autoCheckEnabled: Boolean,
    lastUpdateCheckAt: Long,
    customUpdateUrl: String,
    defaultBackendUrl: String,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: (AppReleaseInfo) -> Unit,
    onOpenInstallPermission: () -> Unit,
    onInstallUpdate: (AppReleaseInfo, String) -> Unit,
    onSaveUpdateSettings: (autoCheck: Boolean, customUrl: String) -> Unit,
    modifier: Modifier = Modifier
) {
    var editedCustomUrl by rememberSaveable(customUpdateUrl) { mutableStateOf(customUpdateUrl) }

    val (pillLabel, pillColor) = when (updateState) {
        is AppUpdateState.Idle -> "READY" to CyanElectric
        is AppUpdateState.Checking -> "CHECKING" to AmberTelemetry
        is AppUpdateState.UpToDate -> "UP TO DATE" to EmeraldSignal
        is AppUpdateState.Unavailable -> "NOT SET" to AmberTelemetry
        is AppUpdateState.UpdateAvailable -> "UPDATE v${updateState.release.versionName}" to AmberTelemetry
        is AppUpdateState.Downloading -> "${updateState.progressPercent}%" to CyanElectric
        is AppUpdateState.Verifying -> "VERIFYING" to CyanElectric
        is AppUpdateState.PermissionRequired -> "ALLOW INSTALL" to AmberTelemetry
        is AppUpdateState.ReadyToInstall -> "READY TO INSTALL" to EmeraldSignal
        is AppUpdateState.Installing -> "INSTALLING" to CyanElectric
        is AppUpdateState.Installed -> "UPDATED" to EmeraldSignal
        is AppUpdateState.Error -> "ERROR" to CoralAlert
    }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
        modifier = modifier.fillMaxWidth()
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
                    Icon(
                        imageVector = Icons.Default.SystemUpdate,
                        contentDescription = null,
                        tint = CyanElectric,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "In-Place App Auto-Update",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                StatusPill(label = pillLabel, toneColor = pillColor)
            }

            Text(
                text = "Installed: v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE}) • Last check: ${formatTimestamp(lastUpdateCheckAt)}",
                style = MonoLabelStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text(
                text = "Updates install directly over the existing app using the same signing keystore — no uninstall or re-pairing needed. Android requires a one-time “Install unknown apps” permission.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            when (updateState) {
                is AppUpdateState.UpToDate -> {
                    Text(
                        text = "You are on the latest verified version (v${updateState.currentVersionName}).",
                        style = MaterialTheme.typography.bodyMedium,
                        color = EmeraldSignal
                    )
                }
                is AppUpdateState.Unavailable -> {
                    Text(
                        text = updateState.reason,
                        style = MaterialTheme.typography.bodyMedium,
                        color = AmberTelemetry
                    )
                }
                is AppUpdateState.UpdateAvailable -> {
                    Text(
                        text = "New version v${updateState.release.versionName} (code ${updateState.release.versionCode}) is available.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = AmberTelemetry
                    )
                    if (updateState.release.releaseNotes.isNotBlank()) {
                        Text(
                            text = updateState.release.releaseNotes,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                is AppUpdateState.Downloading -> {
                    LinearProgressIndicator(
                        progress = { updateState.progressPercent / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "Downloading signed update… ${updateState.progressPercent}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = CyanElectric
                    )
                }
                is AppUpdateState.Verifying -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = "Verifying SHA-256 checksum & signing certificate…",
                        style = MaterialTheme.typography.bodySmall,
                        color = CyanElectric
                    )
                }
                is AppUpdateState.PermissionRequired -> {
                    Text(
                        text = "Verified APK is ready. Grant one-time “Install unknown apps” permission to upgrade in-place.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AmberTelemetry
                    )
                }
                is AppUpdateState.ReadyToInstall -> {
                    Text(
                        text = "SHA-256 & signing key verified. Tap Install Update to upgrade v${updateState.release.versionName} in-place.",
                        style = MaterialTheme.typography.bodySmall,
                        color = EmeraldSignal
                    )
                }
                is AppUpdateState.Installing -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = "Starting Android in-place installer…",
                        style = MaterialTheme.typography.bodySmall,
                        color = CyanElectric
                    )
                }
                is AppUpdateState.Installed -> {
                    Text(
                        text = "Update installed successfully.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = EmeraldSignal
                    )
                }
                is AppUpdateState.Error -> {
                    Text(
                        text = updateState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = CoralAlert
                    )
                }
                else -> Unit
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (updateState) {
                    is AppUpdateState.UpdateAvailable -> {
                        Button(
                            onClick = { onDownloadUpdate(updateState.release) },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("download_update_button")
                        ) {
                            Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Download & Verify")
                        }
                    }
                    is AppUpdateState.PermissionRequired -> {
                        Button(
                            onClick = onOpenInstallPermission,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("allow_install_unknown_button")
                        ) {
                            Text("Allow App Installs")
                        }
                    }
                    is AppUpdateState.ReadyToInstall -> {
                        Button(
                            onClick = { onInstallUpdate(updateState.release, updateState.apkPath) },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("install_verified_update_button")
                        ) {
                            Icon(Icons.Default.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Install Update")
                        }
                    }
                    else -> {
                        val busy = updateState is AppUpdateState.Checking ||
                            updateState is AppUpdateState.Downloading ||
                            updateState is AppUpdateState.Verifying ||
                            updateState is AppUpdateState.Installing
                        Button(
                            onClick = onCheckForUpdates,
                            enabled = !busy,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("check_update_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Check for Update")
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-check on app launch", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = if (defaultBackendUrl.isBlank()) {
                            "Uses custom HTTPS URL below"
                        } else {
                            "Defaults to $defaultBackendUrl/api/v1/releases/latest"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = autoCheckEnabled,
                    onCheckedChange = { enabled -> onSaveUpdateSettings(enabled, editedCustomUrl) },
                    modifier = Modifier.testTag("auto_check_updates_switch")
                )
            }

            OutlinedTextField(
                value = editedCustomUrl,
                onValueChange = { editedCustomUrl = it },
                label = { Text("Custom Update Manifest URL (optional HTTPS)") },
                placeholder = { Text("https://gateway.yourdomain.com/api/v1/releases/latest") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_update_url_input")
            )

            OutlinedButton(
                onClick = { onSaveUpdateSettings(autoCheckEnabled, editedCustomUrl) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("save_update_settings_button")
            ) {
                Text("Save Update Source")
            }
        }
    }
}
