package com.example.gateway.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Queue
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Webhook
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.gateway.security.EnrollmentStatus
import com.example.gateway.ui.GatewayUiState
import com.example.gateway.ui.components.NodeRegistrationCard
import com.example.gateway.ui.components.SectionTitle
import com.example.gateway.ui.components.StatusPill
import com.example.gateway.ui.components.TelemetryMetricCard
import com.example.gateway.ui.components.formatTimestamp
import com.example.gateway.ui.components.statusToneColor
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyanElectric
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoBodyStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OverviewScreen(
    state: GatewayUiState,
    onRequestPermissions: () -> Unit,
    onToggleGateway: () -> Unit,
    onPollNow: () -> Unit,
    onSendHeartbeat: () -> Unit,
    onRegisterNode: (url: String, name: String, orgId: String, regenerateDeviceId: Boolean) -> Unit,
    onEnrollDevice: (token: String, url: String, name: String) -> Unit,
    onDismissRevealedNodeSecret: () -> Unit,
    onOpenEnrollment: () -> Unit = {},
    onOpenDispatchConsole: () -> Unit = {},
    onOpenDeliveryReports: () -> Unit = {},
    onOpenWebhooks: () -> Unit = {},
    onOpenApiKeys: () -> Unit = {},
    onOpenBackendEndpoint: () -> Unit = {},
    onRefreshHealth: (recordHeartbeat: Boolean) -> Unit = {},
    onPushTelemetryNow: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val telemetry = state.telemetry
    val config = state.config
    val needsPermissions = telemetry != null &&
        (!telemetry.hasSendSmsPermission || !telemetry.hasReadPhoneStatePermission || !telemetry.hasReceiveSmsPermission)

    Column(modifier = modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("Node Overview") },
                icon = { Icon(Icons.Default.Dashboard, contentDescription = null, modifier = Modifier.size(18.dp)) },
                modifier = Modifier.testTag("overview_tab_overview")
            )
            Tab(
                selected = selectedTab == 1,
                onClick = {
                    selectedTab = 1
                    onRefreshHealth(false)
                },
                text = { Text("Health & Watchdog") },
                icon = { Icon(Icons.Default.HealthAndSafety, contentDescription = null, modifier = Modifier.size(18.dp)) },
                modifier = Modifier.testTag("overview_tab_health")
            )
        }

        if (selectedTab == 1) {
            SystemHealthTab(
                state = state,
                onRefreshHealth = onRefreshHealth,
                onPushTelemetryNow = onPushTelemetryNow,
                onOpenWebhooks = onOpenWebhooks
            )
            return@Column
        }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Hero Node Card
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                color = MaterialTheme.colorScheme.surface
            ) {
                Column {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(176.dp)
                            .clip(MaterialTheme.shapes.large)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.img_gateway_hero),
                            contentDescription = "ALO Labs telemetry gateway banner",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.horizontalGradient(
                                        colors = listOf(
                                            Color(0xEE0B1018),
                                            Color(0xB80B1018),
                                            Color(0x440B1018)
                                        )
                                    )
                                )
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(18.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusPill(
                                    label = if (config.isGatewayRunning) "NODE ONLINE" else config.enrollmentStatus.label,
                                    toneColor = if (config.isGatewayRunning) EmeraldSignal else statusToneColor(config.enrollmentStatus.name)
                                )
                                Text(
                                    text = config.deviceId.ifBlank { "Initializing ID..." },
                                    style = MonoBodyStyle,
                                    color = Color(0xFFCBD5E1)
                                )
                            }
                            Column {
                                Text(
                                    text = "ALO Gateway Node",
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = Color.White
                                )
                                Text(
                                    text = config.serverBaseUrl,
                                    style = MonoBodyStyle,
                                    color = CyanElectric
                                )
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = onToggleGateway,
                                enabled = !state.isBusy && config.enrollmentStatus != EnrollmentStatus.SUSPENDED,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (config.isGatewayRunning) CoralAlert else MaterialTheme.colorScheme.primary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("toggle_gateway_button")
                            ) {
                                Icon(
                                    imageVector = if (config.isGatewayRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(
                                        if (config.isGatewayRunning) R.string.action_stop_gateway
                                        else R.string.action_start_gateway
                                    )
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onPollNow,
                                enabled = !state.isBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("poll_now_button")
                            ) {
                                Icon(Icons.Default.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.action_poll_now))
                            }
                            OutlinedButton(
                                onClick = onSendHeartbeat,
                                enabled = !state.isBusy && config.hasDeviceToken,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("heartbeat_button")
                            ) {
                                Icon(Icons.Default.Favorite, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.action_send_heartbeat))
                            }
                        }
                        if (config.isGatewayRunning) {
                            Text(
                                text = "Reactive DB Watcher Active • Watching local sms_jobs queue -> SmsManager -> CRM reports",
                                style = MaterialTheme.typography.bodySmall,
                                color = EmeraldSignal
                            )
                        }
                        if (config.lastHeartbeatAt > 0L) {
                            Text(
                                text = "Last heartbeat: ${formatTimestamp(config.lastHeartbeatAt)}" +
                                    (config.lastHeartbeatError?.let { " • $it" } ?: " • Ack OK"),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (config.lastHeartbeatOk == true) EmeraldSignal else AmberTelemetry
                            )
                        }
                    }
                }
            }
        }

        // Permission Warning Card
        item {
            AnimatedVisibility(visible = needsPermissions) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = AmberTelemetry.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, AmberTelemetry.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = AmberTelemetry)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "SIM & SMS Permissions Required",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Text(
                            text = "Grant SEND_SMS, RECEIVE_SMS, READ_PHONE_STATE, and Notifications so this device can read active SIM slots and report real carrier delivery receipts.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onRequestPermissions,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("grant_permissions_button")
                        ) {
                            Text(stringResource(R.string.action_grant_permissions))
                        }
                    }
                }
            }
        }

        // Live Hardware Telemetry Grid
        item {
            SectionTitle(
                title = "Live Hardware Telemetry",
                subtitle = "Real-time Android radio, battery, and local queue state"
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TelemetryMetricCard(
                    title = "Battery",
                    value = "${telemetry?.batteryPercent ?: 100}%",
                    subtitle = if (telemetry?.isCharging == true) "Charging AC/USB" else "On Battery",
                    icon = if (telemetry?.isCharging == true) Icons.Default.BatteryChargingFull else Icons.Default.BatteryStd,
                    accentColor = if ((telemetry?.batteryPercent ?: 100) < 20) CoralAlert else EmeraldSignal,
                    modifier = Modifier.weight(1f)
                )
                TelemetryMetricCard(
                    title = "Network",
                    value = telemetry?.networkType ?: "CHECKING",
                    subtitle = if (telemetry?.isOnline == true) "Internet Ready" else "No Uplink",
                    icon = Icons.Default.Wifi,
                    accentColor = if (telemetry?.isOnline == true) CyanElectric else CoralAlert,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TelemetryMetricCard(
                    title = "Active SIMs",
                    value = "${state.simConfigs.count { it.isEnabled }} / ${telemetry?.sims?.size ?: state.simConfigs.size}",
                    subtitle = telemetry?.sims?.firstOrNull()?.carrierName ?: "Awaiting SIM state",
                    icon = Icons.Default.SimCard,
                    accentColor = CyanElectric,
                    modifier = Modifier.weight(1f)
                )
                TelemetryMetricCard(
                    title = "Queue Depth",
                    value = "${state.queueDepth}",
                    subtitle = "Limit ${config.maxMessagesPerMinute}/min",
                    icon = Icons.Default.Queue,
                    accentColor = if (state.queueDepth > 0) AmberTelemetry else EmeraldSignal,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Delivery Lifecycle Metrics (Strictly separates SENT vs DELIVERED)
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
                    Text(
                        text = "Today's Carrier Lifecycle",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LifecycleCounterBox(
                            label = "Delivered",
                            count = state.deliveredTodayCount,
                            color = EmeraldSignal,
                            modifier = Modifier.weight(1f)
                        )
                        LifecycleCounterBox(
                            label = "Sent (Ack)",
                            count = state.sentTodayCount,
                            color = CyanElectric,
                            modifier = Modifier.weight(1f)
                        )
                        LifecycleCounterBox(
                            label = "Failed",
                            count = state.failedTodayCount,
                            color = CoralAlert,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text(
                        text = "ALO Gateway never marks a message DELIVERED until the cellular network returns a delivery PDU.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onOpenDispatchConsole,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("overview_open_dispatch_console_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("SMS Console")
                        }
                        OutlinedButton(
                            onClick = onOpenDeliveryReports,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("overview_open_reports_button")
                        ) {
                            Icon(Icons.Default.Assessment, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Reports")
                        }
                    }
                }
            }
        }

        // QR Provisioning & Cluster Enrollment Launcher
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, CyanElectric.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("QR Provisioning & Cluster Enrollment", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Bind node with ALO Labs backend via alo://enroll QR URI, admin token, or share this node's pairing QR.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Button(
                        onClick = onOpenEnrollment,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("open_enrollment_button")
                    ) {
                        Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Enroll / QR")
                    }
                }
            }
        }

        // HTTP / MQTT Webhook Telemetry Launcher
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, EmeraldSignal.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("HTTP & MQTT Telemetry Webhooks", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Push live SIM signal telemetry and SMS delivery receipts to external HTTPS or MQTT servers.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    OutlinedButton(
                        onClick = onOpenWebhooks,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("overview_open_webhooks_button")
                    ) {
                        Icon(Icons.Default.Webhook, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Webhooks")
                    }
                }
            }
        }

        // API Keys & Backend Auth Launcher
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, AmberTelemetry.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("API Keys & Auth Tokens", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Configure HTTPS backend auth scheme, Keystore-encrypted primary/secondary tokens, and live auth check.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    OutlinedButton(
                        onClick = onOpenApiKeys,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("overview_open_api_keys_button")
                    ) {
                        Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("API Keys")
                    }
                }
            }
        }

        // Dynamic Backend API Endpoint Launcher
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, CyanElectric.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("Dynamic Backend API Endpoint", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "${config.serverBaseUrl} • ${config.backendPlatformMode.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    OutlinedButton(
                        onClick = onOpenBackendEndpoint,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("overview_open_backend_endpoint_button")
                    ) {
                        Icon(Icons.Default.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Endpoint")
                    }
                }
            }
        }

        // Device Registration Card
        item {
            NodeRegistrationCard(
                state = state,
                onRegisterNode = onRegisterNode,
                onEnrollDevice = onEnrollDevice,
                onDismissRevealedSecret = onDismissRevealedNodeSecret
            )
        }
    }
    }
}

@Composable
private fun LifecycleCounterBox(
    label: String,
    count: Int,
    color: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = color.copy(alpha = 0.1f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.headlineSmall,
                color = color
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
