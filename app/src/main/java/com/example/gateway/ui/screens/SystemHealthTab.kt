package com.example.gateway.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Webhook
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.gateway.data.local.AuditLogEntity
import com.example.gateway.telemetry.SystemHealthMonitor
import com.example.gateway.telemetry.SystemHealthSnapshot
import com.example.gateway.telemetry.WatchdogStatus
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

private val HEALTH_LOG_CATEGORIES = setOf("HEARTBEAT", "SERVICE", "TELEMETRY", "WEBHOOK", "WATCHDOG")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SystemHealthTab(
    state: GatewayUiState,
    onRefreshHealth: (recordHeartbeat: Boolean) -> Unit,
    onPushTelemetryNow: () -> Unit,
    onOpenWebhooks: () -> Unit,
    modifier: Modifier = Modifier
) {
    val health = state.systemHealth
    val history = state.healthHistory
    var selectedFilter by rememberSaveable { mutableStateOf("ALL") }

    val relevantLogs = remember(state.auditLogs, selectedFilter) {
        state.auditLogs.filter { log ->
            val cat = log.category.uppercase()
            val isHealthRelevant = cat in HEALTH_LOG_CATEGORIES ||
                log.title.contains("heartbeat", ignoreCase = true) ||
                log.title.contains("watchdog", ignoreCase = true)
            isHealthRelevant && (selectedFilter == "ALL" || cat == selectedFilter)
        }
    }

    val watchdogStatus = health?.watchdogStatus ?: if (state.config.isGatewayRunning) WatchdogStatus.HEALTHY else WatchdogStatus.WARNING
    val watchdogColor = when (watchdogStatus) {
        WatchdogStatus.HEALTHY -> EmeraldSignal
        WatchdogStatus.WARNING -> AmberTelemetry
        WatchdogStatus.CRITICAL -> CoralAlert
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("system_health_tab"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Watchdog Hero Card
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, watchdogColor.copy(alpha = 0.55f))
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
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = when (watchdogStatus) {
                                    WatchdogStatus.HEALTHY -> Icons.Default.HealthAndSafety
                                    WatchdogStatus.WARNING -> Icons.Default.Warning
                                    WatchdogStatus.CRITICAL -> Icons.Default.ErrorOutline
                                },
                                contentDescription = "Watchdog status",
                                tint = watchdogColor,
                                modifier = Modifier.size(28.dp)
                            )
                            Column {
                                Text("System Health & Watchdog", style = MaterialTheme.typography.titleLarge)
                                Text(
                                    text = if (health != null) {
                                        "Sampled ${formatTimestamp(health.capturedAt)} • Uptime ${SystemHealthMonitor.formatUptime(health.uptimeMillis)}"
                                    } else {
                                        "Tap Run Check to capture live node diagnostics"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        StatusPill(
                            label = watchdogStatus.label,
                            toneColor = watchdogColor
                        )
                    }

                    Text(
                        text = health?.watchdogNote
                            ?: if (state.config.isGatewayRunning) {
                                "Foreground gateway service active. Watchdog monitors heartbeats every ${state.config.heartbeatIntervalSeconds}s."
                            } else {
                                "Gateway relay is currently stopped. Start the service to activate automated watchdog heartbeats."
                            },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onRefreshHealth(true) },
                            enabled = !state.isBusy,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("watchdog_check_now_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Run Check")
                        }
                        OutlinedButton(
                            onClick = onPushTelemetryNow,
                            enabled = !state.isBusy,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("health_push_telemetry_button")
                        ) {
                            Icon(Icons.Default.Sensors, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Push Stats")
                        }
                    }

                    OutlinedButton(
                        onClick = onOpenWebhooks,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("health_open_webhooks_button")
                    ) {
                        Icon(Icons.Default.Webhook, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Configure HTTP / MQTT Webhooks")
                    }
                }
            }
        }

        // CPU Load Gauge & Sparkline Card
        item {
            CpuLoadCard(
                cpuPercent = health?.cpuLoadPercent ?: 0,
                sourceLabel = health?.cpuSampleSource ?: "initializing",
                activeThreads = health?.activeThreadCount ?: Thread.activeCount(),
                history = history
            )
        }

        // Battery & Thermal + Memory Cards
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                BatteryHealthCard(
                    percent = health?.batteryPercent ?: state.telemetry?.batteryPercent ?: 100,
                    isCharging = health?.isCharging ?: state.telemetry?.isCharging ?: false,
                    tempC = health?.batteryTempC ?: 30.0f,
                    voltageMv = health?.batteryVoltageMv ?: 3900,
                    healthLabel = health?.batteryHealthLabel ?: "GOOD",
                    modifier = Modifier.weight(1f)
                )
                MemoryUtilizationCard(
                    memoryPercent = health?.memoryPercent ?: 0,
                    usedMb = health?.memoryUsedMb ?: 0L,
                    totalMb = health?.memoryTotalMb ?: 0L,
                    jvmUsedMb = health?.jvmHeapUsedMb ?: 0L,
                    jvmMaxMb = health?.jvmHeapMaxMb ?: 0L,
                    isLowMemory = health?.isLowMemory ?: false,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Heartbeat & Service Status Summary
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("SERVICE HEARTBEAT CADENCE", style = MonoLabelStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = "Every ${state.config.heartbeatIntervalSeconds}s • Poll ${state.config.pollingIntervalSeconds}s",
                            style = MonoBodyStyle,
                            color = CyanElectric
                        )
                    }
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("LAST ACK", style = MonoLabelStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = if (state.config.lastHeartbeatAt > 0L) formatTimestamp(state.config.lastHeartbeatAt) else "Pending",
                            style = MonoBodyStyle,
                            color = when (state.config.lastHeartbeatOk) {
                                true -> EmeraldSignal
                                false -> CoralAlert
                                null -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }
        }

        // Heartbeat Logs Section
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle(
                    title = "Background Service Heartbeat Logs",
                    subtitle = "${relevantLogs.size} watchdog, service & telemetry events"
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("ALL", "HEARTBEAT", "SERVICE", "TELEMETRY", "WEBHOOK").forEach { filter ->
                        FilterChip(
                            selected = selectedFilter == filter,
                            onClick = { selectedFilter = filter },
                            label = { Text(filter) },
                            modifier = Modifier.testTag("health_log_filter_$filter")
                        )
                    }
                }
            }
        }

        if (relevantLogs.isEmpty()) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "No heartbeat logs recorded yet for this filter. Start the gateway service or tap Run Check to emit a watchdog heartbeat entry.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(relevantLogs.take(40), key = { it.id }) { entry ->
                HeartbeatLogRow(entry = entry)
            }
        }
    }
}

@Composable
private fun CpuLoadCard(
    cpuPercent: Int,
    sourceLabel: String,
    activeThreads: Int,
    history: List<SystemHealthSnapshot>
) {
    val accentColor = when {
        cpuPercent >= 85 -> CoralAlert
        cpuPercent >= 60 -> AmberTelemetry
        else -> CyanElectric
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
        modifier = Modifier.testTag("health_cpu_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(84.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokeWidth = 10.dp.toPx()
                    val diameter = size.minDimension - strokeWidth
                    val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
                    drawArc(
                        color = accentColor.copy(alpha = 0.16f),
                        startAngle = 135f,
                        sweepAngle = 270f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = Size(diameter, diameter),
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = accentColor,
                        startAngle = 135f,
                        sweepAngle = 270f * (cpuPercent.coerceIn(0, 100) / 100f),
                        useCenter = false,
                        topLeft = topLeft,
                        size = Size(diameter, diameter),
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "$cpuPercent%",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = accentColor
                    )
                    Text(
                        text = "CPU",
                        style = MonoLabelStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.Speed, contentDescription = null, tint = accentColor, modifier = Modifier.size(18.dp))
                    Text("CPU Load & Threads", style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    text = "$activeThreads active threads • source: $sourceLabel",
                    style = MonoBodyStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                CpuSparkline(
                    samples = history.map { it.cpuLoadPercent },
                    lineColor = accentColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                )
            }
        }
    }
}

@Composable
private fun CpuSparkline(
    samples: List<Int>,
    lineColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val values = if (samples.size >= 2) samples else listOf(samples.firstOrNull() ?: 8, samples.firstOrNull() ?: 12)
        val stepX = size.width / (values.size - 1).coerceAtLeast(1)
        val path = Path()
        values.forEachIndexed { idx, v ->
            val x = idx * stepX
            val normalized = (v.coerceIn(0, 100) / 100f)
            val y = size.height - (normalized * (size.height - 6f)) - 3f
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawLine(
            color = lineColor.copy(alpha = 0.2f),
            start = Offset(0f, size.height - 1f),
            end = Offset(size.width, size.height - 1f),
            strokeWidth = 1.dp.toPx()
        )
        drawPath(
            path = path,
            color = lineColor,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

@Composable
private fun BatteryHealthCard(
    percent: Int,
    isCharging: Boolean,
    tempC: Float,
    voltageMv: Int,
    healthLabel: String,
    modifier: Modifier = Modifier
) {
    val accent = when {
        percent <= 15 && !isCharging -> CoralAlert
        percent <= 30 && !isCharging -> AmberTelemetry
        else -> EmeraldSignal
    }
    Surface(
        modifier = modifier.testTag("health_battery_card"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = if (isCharging) Icons.Default.BatteryChargingFull else Icons.Default.BatteryStd,
                    contentDescription = "Battery",
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
                Text("Battery Level", style = MaterialTheme.typography.titleSmall)
            }
            Text(
                text = "$percent%",
                style = MaterialTheme.typography.headlineSmall,
                color = accent,
                fontWeight = FontWeight.Bold
            )
            LinearProgressIndicator(
                progress = { (percent.coerceIn(0, 100) / 100f) },
                color = accent,
                trackColor = accent.copy(alpha = 0.16f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
            )
            Text(
                text = if (isCharging) "Charging • $healthLabel" else "Discharging • $healthLabel",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(Icons.Default.Thermostat, contentDescription = null, tint = AmberTelemetry, modifier = Modifier.size(14.dp))
                Text(
                    text = "${"%.1f".format(tempC)}°C • ${voltageMv}mV",
                    style = MonoBodyStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun MemoryUtilizationCard(
    memoryPercent: Int,
    usedMb: Long,
    totalMb: Long,
    jvmUsedMb: Long,
    jvmMaxMb: Long,
    isLowMemory: Boolean,
    modifier: Modifier = Modifier
) {
    val accent = when {
        isLowMemory || memoryPercent >= 90 -> CoralAlert
        memoryPercent >= 78 -> AmberTelemetry
        else -> CyanElectric
    }
    Surface(
        modifier = modifier.testTag("health_memory_card"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Memory,
                    contentDescription = "Memory",
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
                Text("Memory Usage", style = MaterialTheme.typography.titleSmall)
            }
            Text(
                text = "$memoryPercent%",
                style = MaterialTheme.typography.headlineSmall,
                color = accent,
                fontWeight = FontWeight.Bold
            )
            LinearProgressIndicator(
                progress = { (memoryPercent.coerceIn(0, 100) / 100f) },
                color = accent,
                trackColor = accent.copy(alpha = 0.16f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
            )
            Text(
                text = if (totalMb > 0L) "$usedMb / $totalMb MB RAM" else "Sampling RAM...",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = if (isLowMemory) "LOW_MEMORY ALERT" else "Heap: $jvmUsedMb / $jvmMaxMb MB",
                style = MonoBodyStyle,
                color = if (isLowMemory) CoralAlert else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun HeartbeatLogRow(entry: AuditLogEntity) {
    val toneColor = when (entry.severity.uppercase()) {
        "ERROR" -> CoralAlert
        "WARN" -> AmberTelemetry
        else -> if (entry.category.equals("HEARTBEAT", ignoreCase = true)) EmeraldSignal else CyanElectric
    }
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = when (entry.severity.uppercase()) {
                    "ERROR" -> Icons.Default.ErrorOutline
                    "WARN" -> Icons.Default.Warning
                    else -> Icons.Default.CheckCircle
                },
                contentDescription = entry.severity,
                tint = toneColor,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(18.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusPill(label = entry.category, toneColor = toneColor)
                    Text(
                        text = formatTimestamp(entry.timestamp),
                        style = MonoLabelStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = entry.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
