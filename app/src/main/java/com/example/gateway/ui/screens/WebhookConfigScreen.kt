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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Http
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.gateway.data.local.WebhookDeliveryEntity
import com.example.gateway.data.local.WebhookEndpointEntity
import com.example.gateway.ui.GatewayUiState
import com.example.gateway.ui.components.SectionTitle
import com.example.gateway.ui.components.StatusPill
import com.example.gateway.ui.components.formatTimestamp
import com.example.gateway.webhook.MqttTopicBuilder
import com.example.gateway.webhook.WebhookEventTypes
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyanElectric
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoBodyStyle
import com.example.ui.theme.MonoLabelStyle

private val EVENT_LABELS = listOf(
    WebhookEventTypes.SIM_TELEMETRY to "SIM Telemetry",
    WebhookEventTypes.MESSAGE_SENT to "SMS Sent",
    WebhookEventTypes.MESSAGE_DELIVERED to "SMS Delivered",
    WebhookEventTypes.MESSAGE_FAILED to "SMS Failed",
    WebhookEventTypes.MESSAGE_RECEIVED to "Inbound SMS",
    WebhookEventTypes.HEARTBEAT_ONLINE to "Heartbeat",
    WebhookEventTypes.WATCHDOG_HEARTBEAT to "Watchdog"
)

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun WebhookConfigScreen(
    state: GatewayUiState,
    onBack: () -> Unit,
    onAddWebhook: (label: String, url: String, secret: String, eventsCsv: String) -> Unit,
    onUpdateWebhookEvents: (endpoint: WebhookEndpointEntity, eventsCsv: String) -> Unit,
    onToggleWebhook: (id: String, enabled: Boolean) -> Unit,
    onDeleteWebhook: (id: String) -> Unit,
    onTestWebhook: (WebhookEndpointEntity) -> Unit,
    onSaveMqttConfig: (
        enabled: Boolean,
        host: String,
        port: Int,
        useTls: Boolean,
        clientId: String,
        username: String,
        password: String?,
        topicPrefix: String,
        publishSimTelemetry: Boolean,
        publishDeliveryReports: Boolean,
        qos: Int
    ) -> Unit,
    onTestMqttPublish: () -> Unit,
    onPushSimTelemetryNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val config = state.config
    val deviceId = config.deviceId.ifBlank { "local-node" }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("webhook_config_screen")
    ) {
        // Header row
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
                    .testTag("webhook_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back"
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "HTTP & MQTT Webhooks",
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Stream SIM telemetry & carrier delivery reports to external servers",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            OutlinedButton(
                onClick = onPushSimTelemetryNow,
                enabled = !state.isBusy,
                modifier = Modifier
                    .height(48.dp)
                    .padding(end = 8.dp)
                    .testTag("push_telemetry_now_button")
            ) {
                Icon(Icons.Default.Sensors, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Push Now")
            }
        }

        // Transport Tabs: HTTP Webhooks vs MQTT Broker
        PrimaryTabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("HTTP (${state.webhookEndpoints.size})") },
                icon = { Icon(Icons.Default.Http, contentDescription = null, modifier = Modifier.size(18.dp)) },
                modifier = Modifier.testTag("webhook_tab_http")
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text(if (config.mqttEnabled) "MQTT • ON" else "MQTT Broker") },
                icon = { Icon(Icons.Default.Router, contentDescription = null, modifier = Modifier.size(18.dp)) },
                modifier = Modifier.testTag("webhook_tab_mqtt")
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (selectedTab == 0) {
                item {
                    HttpWebhookFormCard(
                        isBusy = state.isBusy,
                        onAddWebhook = onAddWebhook
                    )
                }

                item {
                    SectionTitle(
                        title = "Configured HTTPS Endpoints",
                        subtitle = "${state.webhookEndpoints.count { it.isEnabled }} active • CloudEvents v1.0 + HMAC-SHA256"
                    )
                }

                if (state.webhookEndpoints.isEmpty()) {
                    item {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                        ) {
                            Text(
                                text = "No HTTPS webhook endpoints yet. Add your backend receiver URL above to stream real-time SIM signal telemetry and SMS delivery receipts.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                } else {
                    items(state.webhookEndpoints, key = { it.id }) { endpoint ->
                        HttpWebhookEndpointCard(
                            endpoint = endpoint,
                            isBusy = state.isBusy,
                            onToggle = { onToggleWebhook(endpoint.id, it) },
                            onUpdateEvents = { onUpdateWebhookEvents(endpoint, it) },
                            onTest = { onTestWebhook(endpoint) },
                            onDelete = { onDeleteWebhook(endpoint.id) }
                        )
                    }
                }
            } else {
                item {
                    MqttBrokerConfigCard(
                        state = state,
                        deviceId = deviceId,
                        onSaveMqttConfig = onSaveMqttConfig,
                        onTestMqttPublish = onTestMqttPublish,
                        onPushSimTelemetryNow = onPushSimTelemetryNow
                    )
                }
            }

            // Recent Delivery Log (Unified HTTP + MQTT)
            item {
                SectionTitle(
                    title = "Recent Push Delivery Log",
                    subtitle = "Latest ${state.webhookDeliveries.size.coerceAtMost(15)} HTTP & MQTT dispatch attempts"
                )
            }

            if (state.webhookDeliveries.isEmpty()) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = "No webhook or MQTT deliveries recorded yet. Save an endpoint and tap Push Now or Test.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(state.webhookDeliveries.take(15), key = { it.id }) { delivery ->
                    WebhookDeliveryRow(delivery = delivery)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HttpWebhookFormCard(
    isBusy: Boolean,
    onAddWebhook: (label: String, url: String, secret: String, eventsCsv: String) -> Unit
) {
    var label by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("https://") }
    var secret by rememberSaveable { mutableStateOf("") }
    var selectedEvents by rememberSaveable {
        mutableStateOf(
            setOf(
                WebhookEventTypes.SIM_TELEMETRY,
                WebhookEventTypes.MESSAGE_SENT,
                WebhookEventTypes.MESSAGE_DELIVERED,
                WebhookEventTypes.MESSAGE_FAILED
            )
        )
    }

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
                Text("Add HTTPS Webhook Receiver", style = MaterialTheme.typography.titleMedium)
                StatusPill(label = "HTTPS ONLY", toneColor = EmeraldSignal)
            }
            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text("Endpoint Label") },
                placeholder = { Text("ALO CRM Production") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("webhook_label_input")
            )
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("Backend HTTPS URL") },
                placeholder = { Text("https://api.alolabs.net/hooks/sms") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("webhook_url_input")
            )
            OutlinedTextField(
                value = secret,
                onValueChange = { secret = it },
                label = { Text("HMAC-SHA256 Signing Secret (optional)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("webhook_secret_input")
            )
            Text(
                text = "Event Subscriptions",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                EVENT_LABELS.forEach { (eventKey, title) ->
                    val checked = eventKey in selectedEvents
                    FilterChip(
                        selected = checked,
                        onClick = {
                            selectedEvents = if (checked && selectedEvents.size > 1) {
                                selectedEvents - eventKey
                            } else {
                                selectedEvents + eventKey
                            }
                        },
                        label = { Text(title) },
                        modifier = Modifier.testTag("webhook_event_chip_$eventKey")
                    )
                }
            }
            Button(
                onClick = {
                    onAddWebhook(label, url, secret, selectedEvents.joinToString(","))
                    label = ""
                    url = "https://"
                    secret = ""
                },
                enabled = !isBusy && url.trim().startsWith("https://") && url.trim().length > 10,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("add_webhook_endpoint_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Save HTTPS Webhook")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HttpWebhookEndpointCard(
    endpoint: WebhookEndpointEntity,
    isBusy: Boolean,
    onToggle: (Boolean) -> Unit,
    onUpdateEvents: (String) -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit
) {
    val activeEvents = endpoint.eventsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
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
                    Text(endpoint.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = endpoint.url,
                        style = MonoBodyStyle,
                        color = CyanElectric,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(
                    checked = endpoint.isEnabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("webhook_toggle_${endpoint.id}")
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                EVENT_LABELS.forEach { (eventKey, title) ->
                    val subscribed = eventKey in activeEvents
                    FilterChip(
                        selected = subscribed,
                        onClick = {
                            val next = if (subscribed && activeEvents.size > 1) {
                                activeEvents - eventKey
                            } else {
                                activeEvents + eventKey
                            }
                            onUpdateEvents(next.joinToString(","))
                        },
                        label = { Text(title, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            val statusText = when {
                endpoint.lastTriggeredAt == null -> "Never triggered"
                endpoint.lastError != null -> "Last error: ${endpoint.lastError} (${formatTimestamp(endpoint.lastTriggeredAt)})"
                else -> "Last HTTP ${endpoint.lastStatusCode ?: 200} • ${formatTimestamp(endpoint.lastTriggeredAt)}"
            }
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = if (endpoint.lastError != null) CoralAlert else MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onTest,
                    enabled = !isBusy,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("webhook_test_${endpoint.id}")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Send Test Ping")
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("webhook_delete_${endpoint.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete webhook",
                        tint = CoralAlert
                    )
                }
            }
        }
    }
}

@Composable
private fun MqttBrokerConfigCard(
    state: GatewayUiState,
    deviceId: String,
    onSaveMqttConfig: (
        enabled: Boolean,
        host: String,
        port: Int,
        useTls: Boolean,
        clientId: String,
        username: String,
        password: String?,
        topicPrefix: String,
        publishSimTelemetry: Boolean,
        publishDeliveryReports: Boolean,
        qos: Int
    ) -> Unit,
    onTestMqttPublish: () -> Unit,
    onPushSimTelemetryNow: () -> Unit
) {
    val config = state.config
    var enabled by rememberSaveable(config.mqttEnabled) { mutableStateOf(config.mqttEnabled) }
    var host by rememberSaveable(config.mqttHost) { mutableStateOf(config.mqttHost) }
    var useTls by rememberSaveable(config.mqttUseTls) { mutableStateOf(config.mqttUseTls) }
    var portText by rememberSaveable(config.mqttPort) { mutableStateOf(config.mqttPort.toString()) }
    var clientId by rememberSaveable(config.mqttClientId) {
        mutableStateOf(config.mqttClientId.ifBlank { "alo-${deviceId.takeLast(8)}" })
    }
    var username by rememberSaveable(config.mqttUsername) { mutableStateOf(config.mqttUsername) }
    var password by rememberSaveable { mutableStateOf("") }
    var topicPrefix by rememberSaveable(config.mqttTopicPrefix) { mutableStateOf(config.mqttTopicPrefix) }
    var publishTelemetry by rememberSaveable(config.mqttPublishSimTelemetry) { mutableStateOf(config.mqttPublishSimTelemetry) }
    var publishDelivery by rememberSaveable(config.mqttPublishDeliveryReports) { mutableStateOf(config.mqttPublishDeliveryReports) }
    var qos by rememberSaveable(config.mqttQos) { mutableIntStateOf(config.mqttQos) }

    val scheme = if (useTls) "mqtts" else "mqtt"
    val telemetryTopic = MqttTopicBuilder.simTelemetryTopic(topicPrefix, deviceId)
    val deliveryTopic = MqttTopicBuilder.deliveryReportTopic(topicPrefix, deviceId)
    val heartbeatTopic = MqttTopicBuilder.heartbeatTopic(topicPrefix, deviceId)

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (enabled) EmeraldSignal.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline)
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
                    Text("MQTT v3.1.1 Telemetry Broker", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Pure-Kotlin TCP/TLS publisher (EMQX, Mosquitto, HiveMQ)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = { enabled = it },
                    modifier = Modifier.testTag("mqtt_enabled_switch")
                )
            }

            if (config.mqttLastPublishedAt > 0L) {
                val ok = config.mqttLastPublishOk == true
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = (if (ok) EmeraldSignal else CoralAlert).copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, (if (ok) EmeraldSignal else CoralAlert).copy(alpha = 0.4f))
                ) {
                    Text(
                        text = if (ok) {
                            "Last publish OK • ${formatTimestamp(config.mqttLastPublishedAt)}"
                        } else {
                            "Last publish failed: ${config.mqttLastError ?: "unknown"} (${formatTimestamp(config.mqttLastPublishedAt)})"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (ok) EmeraldSignal else CoralAlert,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("Broker Host") },
                    placeholder = { Text("broker.alolabs.net") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(2f)
                        .testTag("mqtt_host_input")
                )
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter { ch -> ch.isDigit() }.take(5) },
                    label = { Text("Port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mqtt_port_input")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Use TLS Encryption ($scheme://)", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = if (useTls) "Recommended: encrypted port 8883" else "Plaintext LAN mode (port 1883)",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (useTls) EmeraldSignal else AmberTelemetry
                    )
                }
                Switch(
                    checked = useTls,
                    onCheckedChange = { checked ->
                        useTls = checked
                        if (checked && portText == "1883") portText = "8883"
                        if (!checked && portText == "8883") portText = "1883"
                    },
                    modifier = Modifier.testTag("mqtt_tls_switch")
                )
            }

            OutlinedTextField(
                value = clientId,
                onValueChange = { clientId = it },
                label = { Text("Client ID") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("mqtt_client_id_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username (optional)") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mqtt_username_input")
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(if (config.hasMqttPassword) "Password (saved)" else "Password") },
                    placeholder = { Text(if (config.hasMqttPassword) "Leave blank to keep" else "Optional") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mqtt_password_input")
                )
            }

            OutlinedTextField(
                value = topicPrefix,
                onValueChange = { topicPrefix = it },
                label = { Text("Topic Prefix") },
                placeholder = { Text("alo/gateway") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("mqtt_topic_prefix_input")
            )

            // Live Topic Preview Card
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("LIVE MQTT TOPIC PREVIEW", style = MonoLabelStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("SIM Telemetry  -> $telemetryTopic", style = MonoBodyStyle, color = CyanElectric)
                    Text("Delivery PDU   -> $deliveryTopic", style = MonoBodyStyle, color = EmeraldSignal)
                    Text("Watchdog Beat  -> $heartbeatTopic", style = MonoBodyStyle, color = AmberTelemetry)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Publish SIM Telemetry", style = MaterialTheme.typography.bodyLarge)
                Switch(
                    checked = publishTelemetry,
                    onCheckedChange = { publishTelemetry = it },
                    modifier = Modifier.testTag("mqtt_pub_telemetry_switch")
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Publish SMS Delivery Reports", style = MaterialTheme.typography.bodyLarge)
                Switch(
                    checked = publishDelivery,
                    onCheckedChange = { publishDelivery = it },
                    modifier = Modifier.testTag("mqtt_pub_delivery_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("QoS Level:", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FilterChip(
                    selected = qos == 0,
                    onClick = { qos = 0 },
                    label = { Text("QoS 0 (At most once)") },
                    modifier = Modifier.testTag("mqtt_qos_0_chip")
                )
                FilterChip(
                    selected = qos == 1,
                    onClick = { qos = 1 },
                    label = { Text("QoS 1 (PUBACK)") },
                    modifier = Modifier.testTag("mqtt_qos_1_chip")
                )
            }

            HorizontalDivider()

            Button(
                onClick = {
                    val parsedPort = portText.toIntOrNull() ?: if (useTls) 8883 else 1883
                    onSaveMqttConfig(
                        enabled,
                        host,
                        parsedPort,
                        useTls,
                        clientId,
                        username,
                        password.ifBlank { null },
                        topicPrefix,
                        publishTelemetry,
                        publishDelivery,
                        qos
                    )
                    password = ""
                },
                enabled = !state.isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("save_mqtt_config_button")
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Save MQTT Configuration")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onTestMqttPublish,
                    enabled = !state.isBusy && config.mqttHost.isNotBlank(),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("test_mqtt_publish_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Test Publish")
                }
                OutlinedButton(
                    onClick = onPushSimTelemetryNow,
                    enabled = !state.isBusy,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("mqtt_push_telemetry_button")
                ) {
                    Icon(Icons.Default.Sensors, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Push SIMs")
                }
            }
        }
    }
}

@Composable
private fun WebhookDeliveryRow(delivery: WebhookDeliveryEntity) {
    val isMqtt = delivery.webhookId == "mqtt"
    val toneColor = if (delivery.success) EmeraldSignal else CoralAlert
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
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (delivery.success) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                contentDescription = if (delivery.success) "Succeeded" else "Failed",
                tint = toneColor,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusPill(
                        label = if (isMqtt) "MQTT" else "HTTP",
                        toneColor = if (isMqtt) AmberTelemetry else CyanElectric
                    )
                    Text(
                        text = delivery.eventType,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = delivery.targetUrl,
                    style = MonoBodyStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${delivery.responseNote ?: if (delivery.success) "OK" else "Failed"} • ${formatTimestamp(delivery.attemptedAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = toneColor
                )
            }
        }
    }
}
