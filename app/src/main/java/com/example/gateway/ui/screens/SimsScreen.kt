package com.example.gateway.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Webhook
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.gateway.ui.GatewayUiState
import com.example.gateway.ui.components.SectionTitle
import com.example.gateway.ui.components.StatusPill
import com.example.gateway.ui.components.TelemetryMetricCard
import com.example.gateway.ui.components.formatTimestamp
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CoralAlert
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
    onOpenWebhooks: () -> Unit = {},
    onPushTelemetryNow: () -> Unit = {},
    onSaveManualSimNumber: (subId: Int, phone: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val liveSims = state.telemetry?.sims.orEmpty()
    val liveSimsMap = liveSims.associateBy { it.subscriptionId }
    val hasPhonePermission = state.telemetry?.hasReadPhoneStatePermission == true
    val enabledCount = state.simConfigs.count { it.isEnabled }
    val roamingSims = liveSims.filter { it.isRoaming }
    val primarySignalDbm = state.telemetry?.primarySignalDbm
    val primarySignalQuality = liveSims.firstOrNull()?.signalQualityLabel ?: "NO_SIGNAL"
    val totalSentToday = state.simConfigs.sumOf { it.sentToday }
    val totalFailedToday = state.simConfigs.sumOf { it.failedToday }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("sim_telemetry_dashboard"),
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
                    title = "SIM Telemetry Dashboard",
                    subtitle = state.telemetry?.capturedAt?.let { "Radio scan: ${formatTimestamp(it)}" }
                        ?: "Multi-SIM signal strength, carrier & roaming telemetry",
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

        // Aggregate Telemetry Overview Row
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TelemetryMetricCard(
                        title = "Active Slots",
                        value = "$enabledCount / ${state.simConfigs.size}",
                        subtitle = if (liveSims.isNotEmpty()) {
                            liveSims.joinToString(" • ") { "Slot ${it.slotIndex + 1}" }
                        } else {
                            "Awaiting SIM hardware"
                        },
                        icon = Icons.Default.SimCard,
                        accentColor = CyanElectric,
                        modifier = Modifier.weight(1f)
                    )
                    TelemetryMetricCard(
                        title = "Signal Peak",
                        value = primarySignalDbm?.let { "$it dBm" } ?: "-- dBm",
                        subtitle = "Quality: $primarySignalQuality",
                        icon = Icons.Default.SignalCellularAlt,
                        accentColor = signalToneColor(liveSims.firstOrNull()?.signalLevel ?: 0),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TelemetryMetricCard(
                        title = "Roaming Status",
                        value = if (roamingSims.isEmpty()) "HOME" else "${roamingSims.size} ROAMING",
                        subtitle = if (roamingSims.isEmpty()) {
                            "All active SIMs on home carrier"
                        } else {
                            "Roaming on ${roamingSims.joinToString { it.operatorName }}"
                        },
                        icon = Icons.Default.Public,
                        accentColor = if (roamingSims.isEmpty()) EmeraldSignal else AmberTelemetry,
                        modifier = Modifier.weight(1f)
                    )
                    TelemetryMetricCard(
                        title = "Carrier Quota",
                        value = "$totalSentToday sent",
                        subtitle = "$totalFailedToday failed today",
                        icon = Icons.Default.CellTower,
                        accentColor = if (totalFailedToday > 0) AmberTelemetry else EmeraldSignal,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Quick HTTP/MQTT Telemetry Push Action Bar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onPushTelemetryNow,
                    enabled = !state.isBusy,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("sims_push_telemetry_button")
                ) {
                    Icon(Icons.Default.Sensors, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Push Telemetry")
                }
                OutlinedButton(
                    onClick = onOpenWebhooks,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("sims_open_webhooks_button")
                ) {
                    Icon(Icons.Default.Webhook, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("HTTP / MQTT")
                }
            }
        }

        if (roamingSims.isNotEmpty()) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = AmberTelemetry.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, AmberTelemetry.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = AmberTelemetry)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Carrier Roaming Detected", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "${roamingSims.joinToString { "Slot ${it.slotIndex + 1} (${it.operatorName} ${it.countryIso})" }} operating in roaming mode. Review SMS rate limits.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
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
                            text = "Grant READ_PHONE_STATE to enumerate active physical/eSIM subscriptions, MCC/MNC carrier codes, roaming state, and signal strength.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onRequestPermissions,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("grant_sim_permission_button")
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
                            text = "Insert a physical SIM or provision an eSIM profile, then tap Scan to capture carrier, signal, and slot telemetry.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = state.config.preferredSimSubscriptionId == -1,
                        onClick = { onSelectPreferredSim(-1) },
                        leadingIcon = {
                            Icon(Icons.Default.Router, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("Auto Round-Robin Routing") },
                        modifier = Modifier.testTag("sim_auto_round_robin_chip")
                    )
                    Text(
                        text = "${state.simConfigs.size} slot(s)",
                        style = MonoLabelStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            items(state.simConfigs, key = { it.subscriptionId }) { sim ->
                val live = liveSimsMap[sim.subscriptionId]
                val isPreferred = state.config.preferredSimSubscriptionId == sim.subscriptionId
                val signalLevel = live?.signalLevel ?: 0
                val signalTone = signalToneColor(signalLevel)
                val formFactor = if (live?.isEmbedded == true) "eSIM" else "Physical SIM"
                val netType = live?.networkType ?: "CELLULAR"

                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = if (isPreferred) 3.dp else 1.dp,
                    border = BorderStroke(
                        width = if (isPreferred) 1.5.dp else 1.dp,
                        color = if (isPreferred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Header Row: Carrier Identity & Slot Toggle
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "Slot ${sim.slotIndex + 1} • ${live?.operatorName ?: sim.carrierName}",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    if (isPreferred) {
                                        StatusPill(label = "PRIMARY", toneColor = CyanElectric)
                                    }
                                }
                                Text(
                                    text = "$formFactor • $netType • subId=${sim.subscriptionId}",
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

                        // Signal Strength Gauge + Roaming & Readiness Badges
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                SimSignalMeter(
                                    level = signalLevel,
                                    activeColor = signalTone,
                                    inactiveColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${live?.signalQualityLabel ?: "SCANNING"} • $signalLevel/4 bars",
                                        style = MonoBodyStyle.copy(fontWeight = FontWeight.SemiBold),
                                        color = signalTone
                                    )
                                    Text(
                                        text = live?.signalDbm?.let { "$it dBm RF power" } ?: "Awaiting live dBm reading",
                                        style = MonoLabelStyle,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Column(
                                    horizontalAlignment = Alignment.End,
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    StatusPill(
                                        label = if (live?.isRoaming == true) "ROAMING" else "HOME",
                                        toneColor = if (live?.isRoaming == true) AmberTelemetry else EmeraldSignal
                                    )
                                    StatusPill(
                                        label = if (sim.isEnabled) (live?.simStateLabel ?: "READY") else "DISABLED",
                                        toneColor = if (sim.isEnabled) CyanElectric else CoralAlert
                                    )
                                }
                            }
                        }

                        // Structured Active Slot Telemetry Grid
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SlotDetailBox(
                                label = "MCC / MNC",
                                value = sim.mccMnc.ifBlank { "--" },
                                modifier = Modifier.weight(1f)
                            )
                            SlotDetailBox(
                                label = "Country",
                                value = sim.countryIso.ifBlank { "--" },
                                modifier = Modifier.weight(1f)
                            )
                            SlotDetailBox(
                                label = "Radio Tech",
                                value = netType,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                        // Per-SIM Rate Limit Stepper
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Dispatch cap: ${sim.perMinuteLimit} SMS/min",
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

                        // Daily Counters & Preferred Route Selector
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "Sent: ${sim.sentToday} • Failed: ${sim.failedToday}",
                                    style = MonoLabelStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                sim.lastUsedAt?.let { usedAt ->
                                    Text(
                                        text = "Last used: ${formatTimestamp(usedAt)}",
                                        style = MonoLabelStyle,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            FilterChip(
                                selected = isPreferred,
                                onClick = { onSelectPreferredSim(sim.subscriptionId) },
                                label = { Text(if (isPreferred) "Preferred SIM" else "Set Preferred") }
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.28f))

                        // Encrypted Manual SIM Phone Number Fallback (Section 31B #6)
                        val savedManualNumber = state.config.manualSimNumbers[sim.subscriptionId].orEmpty()
                        var manualInput by remember(sim.subscriptionId, savedManualNumber) {
                            mutableStateOf(savedManualNumber)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = if (savedManualNumber.isNotBlank()) {
                                    "Manual SIM number (encrypted): $savedManualNumber"
                                } else {
                                    "Manual SIM number fallback (optional, encrypted)"
                                },
                                style = MonoLabelStyle,
                                color = if (savedManualNumber.isNotBlank()) {
                                    EmeraldSignal
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = manualInput,
                                    onValueChange = { manualInput = it },
                                    label = { Text("E.164 e.g. +8801XXXXXXXXX") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("sim_manual_phone_input_${sim.subscriptionId}")
                                )
                                Button(
                                    onClick = { onSaveManualSimNumber(sim.subscriptionId, manualInput) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("sim_manual_phone_save_${sim.subscriptionId}")
                                ) {
                                    Text(if (manualInput.isBlank() && savedManualNumber.isNotBlank()) "Clear" else "Save")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SimSignalMeter(
    level: Int,
    activeColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(width = 34.dp, height = 26.dp)) {
        val barCount = 4
        val gap = 3.dp.toPx()
        val barWidth = (size.width - gap * (barCount - 1)) / barCount
        for (i in 0 until barCount) {
            val heightFraction = (i + 1) / barCount.toFloat()
            val barHeight = size.height * (0.3f + 0.7f * heightFraction)
            val x = i * (barWidth + gap)
            val y = size.height - barHeight
            drawRoundRect(
                color = if (i < level) activeColor else inactiveColor,
                topLeft = Offset(x, y),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )
        }
    }
}

@Composable
private fun SlotDetailBox(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MonoLabelStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MonoBodyStyle,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

private fun signalToneColor(level: Int): Color = when {
    level >= 4 -> EmeraldSignal
    level == 3 -> CyanElectric
    level >= 1 -> AmberTelemetry
    else -> CoralAlert
}

