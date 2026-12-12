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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.gateway.ui.GatewayUiState
import com.example.gateway.ui.components.SectionTitle
import com.example.gateway.ui.components.StatusPill
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CyanElectric
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoBodyStyle
import com.example.ui.theme.MonoLabelStyle

@Composable
fun SimsScreen(
    state: GatewayUiState,
    onRefreshSims: () -> Unit,
    onRequestPermissions: () -> Unit,
    onToggleSim: (subId: Int, enabled: Boolean) -> Unit,
    onUpdateLimit: (subId: Int, newLimit: Int) -> Unit,
    onSelectPreferredSim: (subId: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val liveSimsMap = state.telemetry?.sims?.associateBy { it.subscriptionId }.orEmpty()
    val hasPhonePermission = state.telemetry?.hasReadPhoneStatePermission == true

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionTitle(
                    title = "SIM Slot Routing",
                    subtitle = "Multi-SIM rate limits & carrier telemetry",
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = onRefreshSims,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("refresh_sims_button")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Scan")
                }
            }
        }

        if (!hasPhonePermission) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = AmberTelemetry.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, AmberTelemetry.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Phone State Permission Needed", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Grant READ_PHONE_STATE to enumerate active physical/eSIM subscriptions, MCC/MNC carrier codes, and signal strength.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onRequestPermissions,
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("Grant SIM Permission")
                        }
                    }
                }
            }
        }

        if (state.simConfigs.isEmpty()) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.SimCard,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(36.dp)
                        )
                        Text("No Active SIMs Detected", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Insert an active SIM or tap Scan after granting telephony permissions.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            item {
                FilterChip(
                    selected = state.config.preferredSimSubscriptionId == -1,
                    onClick = { onSelectPreferredSim(-1) },
                    label = { Text("Automatic Round-Robin Across Enabled SIMs") },
                    modifier = Modifier.testTag("sim_auto_round_robin_chip")
                )
            }

            items(state.simConfigs, key = { it.subscriptionId }) { sim ->
                val live = liveSimsMap[sim.subscriptionId]
                val isPreferred = state.config.preferredSimSubscriptionId == sim.subscriptionId

                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        width = if (isPreferred) 1.5.dp else 1.dp,
                        color = if (isPreferred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)
                    )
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
                                Text(
                                    text = "Slot ${sim.slotIndex + 1} • ${live?.operatorName ?: sim.carrierName}",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                val formFactor = if (live?.isEmbedded == true) "eSIM" else "Physical"
                                val netType = live?.networkType ?: "CELLULAR"
                                Text(
                                    text = "subId=${sim.subscriptionId} • $formFactor • $netType • MCC/MNC=${sim.mccMnc.ifBlank { "--" }} • ${sim.countryIso.ifBlank { "--" }}",
                                    style = MonoLabelStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = sim.isEnabled,
                                onCheckedChange = { onToggleSim(sim.subscriptionId, it) },
                                modifier = Modifier.testTag("sim_toggle_${sim.subscriptionId}")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.SignalCellularAlt,
                                contentDescription = null,
                                tint = CyanElectric,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Signal: ${live?.signalLevel ?: 0}/4" +
                                    (live?.signalDbm?.let { " ($it dBm)" } ?: "") +
                                    (live?.signalQualityLabel?.let { " • $it" } ?: ""),
                                style = MonoBodyStyle
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            if (live?.isRoaming == true) {
                                StatusPill(label = "ROAMING", toneColor = AmberTelemetry)
                            } else {
                                StatusPill(
                                    label = if (sim.isEnabled) (live?.simStateLabel ?: "READY") else "DISABLED",
                                    toneColor = if (sim.isEnabled) EmeraldSignal else AmberTelemetry
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Rate limit: ${sim.perMinuteLimit} SMS/min",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { onUpdateLimit(sim.subscriptionId, (sim.perMinuteLimit - 5).coerceAtLeast(1)) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.Remove, contentDescription = "Decrease SIM rate limit")
                                }
                                Text(
                                    text = "${sim.perMinuteLimit}",
                                    style = MonoBodyStyle,
                                    modifier = Modifier.padding(horizontal = 6.dp)
                                )
                                IconButton(
                                    onClick = { onUpdateLimit(sim.subscriptionId, (sim.perMinuteLimit + 5).coerceAtMost(60)) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "Increase SIM rate limit")
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Sent: ${sim.sentToday} • Failed: ${sim.failedToday}",
                                style = MonoLabelStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FilterChip(
                                selected = isPreferred,
                                onClick = { onSelectPreferredSim(sim.subscriptionId) },
                                label = { Text(if (isPreferred) "Preferred SIM" else "Set Preferred") }
                            )
                        }
                    }
                }
            }
        }
    }
}
