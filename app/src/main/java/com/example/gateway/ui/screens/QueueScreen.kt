package com.example.gateway.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ScheduleSend
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.gateway.data.local.AuditLogEntity
import com.example.gateway.data.local.InboundSmsEntity
import com.example.gateway.data.local.SmsJobEntity
import com.example.gateway.data.local.SmsJobStatus
import com.example.gateway.data.local.SmsLogEntity
import com.example.gateway.sms.SmsSegmentCalculator
import com.example.gateway.ui.GatewayUiState
import com.example.gateway.ui.components.SectionTitle
import com.example.gateway.ui.components.StatusPill
import com.example.gateway.ui.components.formatTimestamp
import com.example.gateway.ui.components.statusToneColor
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CyanElectric
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoBodyStyle
import com.example.ui.theme.MonoLabelStyle

@Composable
fun QueueScreen(
    state: GatewayUiState,
    onSendTestSms: (recipient: String, body: String, simSubId: Int?) -> Unit,
    onQueueDbTask: (recipient: String, body: String, simSubId: Int?) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showComposer by rememberSaveable { mutableStateOf(false) }
    var testRecipient by rememberSaveable { mutableStateOf("") }
    var testBody by rememberSaveable { mutableStateOf("") }
    var selectedSimSubId by rememberSaveable { mutableStateOf<Int?>(null) }

    val segmentInfo = SmsSegmentCalculator.analyze(testBody)

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionTitle(
                    title = "Message Queue & Logs",
                    subtitle = if (state.config.isGatewayRunning) {
                        "DB Watcher Active • Watching sms_jobs table"
                    } else {
                        "DB Watcher Paused • Start Gateway to auto-dispatch"
                    },
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                StatusPill(
                    label = if (state.config.isGatewayRunning) "WATCHING DB" else "PAUSED",
                    toneColor = if (state.config.isGatewayRunning) EmeraldSignal else AmberTelemetry
                )
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(
                    onClick = { showComposer = !showComposer },
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("toggle_test_sms_composer")
                ) {
                    Icon(
                        imageVector = if (showComposer) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Test SIM")
                }
            }
        }

        item {
            AnimatedVisibility(visible = showComposer) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Local SIM Dispatch Test", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(
                            value = testRecipient,
                            onValueChange = { testRecipient = it },
                            label = { Text("Recipient Phone (E.164)") },
                            placeholder = { Text("+8801XXXXXXXXX") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("test_sms_recipient_input")
                        )
                        OutlinedTextField(
                            value = testBody,
                            onValueChange = { testBody = it },
                            label = { Text("SMS Message Body") },
                            minLines = 3,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("test_sms_body_input")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${segmentInfo.charCount} chars • ${segmentInfo.segmentCount} segment(s)",
                                style = MonoLabelStyle,
                                color = CyanElectric
                            )
                            Text(
                                text = if (segmentInfo.isUnicode) "UCS-2 Unicode" else "GSM-7",
                                style = MonoLabelStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (state.simConfigs.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = selectedSimSubId == null,
                                    onClick = { selectedSimSubId = null },
                                    label = { Text("Auto SIM") }
                                )
                                state.simConfigs.forEach { sim ->
                                    FilterChip(
                                        selected = selectedSimSubId == sim.subscriptionId,
                                        onClick = { selectedSimSubId = sim.subscriptionId },
                                        label = { Text("SIM ${sim.slotIndex + 1} (${sim.carrierName})") }
                                    )
                                }
                            }
                        }
                        Button(
                            onClick = {
                                onSendTestSms(testRecipient, testBody, selectedSimSubId)
                            },
                            enabled = !state.isBusy && testRecipient.isNotBlank() && testBody.isNotBlank(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("send_test_sms_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Dispatch via Android SIM")
                        }
                        OutlinedButton(
                            onClick = {
                                onQueueDbTask(testRecipient, testBody, selectedSimSubId)
                            },
                            enabled = !state.isBusy && testRecipient.isNotBlank() && testBody.isNotBlank(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("queue_db_task_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ScheduleSend, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Queue Task (Watch DB Service)")
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    label = { Text("Outbound (${state.jobs.size})") },
                    modifier = Modifier.testTag("filter_outbound_tab")
                )
                FilterChip(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    label = { Text("Inbound (${state.inboundSms.size})") },
                    modifier = Modifier.testTag("filter_inbound_tab")
                )
                FilterChip(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    label = { Text("Offline Logs (${state.smsLogs.size})") },
                    modifier = Modifier.testTag("filter_offline_logs_tab")
                )
                FilterChip(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    label = { Text("Audit (${state.auditLogs.size})") },
                    modifier = Modifier.testTag("filter_audit_tab")
                )
            }
        }

        when (selectedTab) {
            0 -> {
                if (state.jobs.isEmpty()) {
                    item {
                        EmptyQueueCard(
                            icon = Icons.Default.Sms,
                            title = "No SMS jobs queued yet",
                            description = "Start the gateway relay to poll jobs from ALO Labs, or use Test SIM above to verify carrier delivery reports."
                        )
                    }
                } else {
                    items(state.jobs, key = { it.id }) { job ->
                        OutboundJobCard(job)
                    }
                }
            }

            1 -> {
                if (state.inboundSms.isEmpty()) {
                    item {
                        EmptyQueueCard(
                            icon = Icons.Default.Inbox,
                            title = "No inbound SMS captured",
                            description = "Incoming SMS messages received on this device's SIMs appear here and forward to ALO Labs webhooks."
                        )
                    }
                } else {
                    items(state.inboundSms, key = { it.id }) { sms ->
                        InboundSmsCard(sms)
                    }
                }
            }

            2 -> {
                if (state.smsLogs.isEmpty()) {
                    item {
                        EmptyQueueCard(
                            icon = Icons.Default.Sms,
                            title = "No offline SMS logs yet",
                            description = "All sent, failed, delivered, and received SMS entries are stored locally in sms_logs for offline tracking."
                        )
                    }
                } else {
                    items(state.smsLogs, key = { it.id }) { smsLog ->
                        OfflineSmsLogCard(smsLog)
                    }
                }
            }

            else -> {
                if (state.auditLogs.isEmpty()) {
                    item {
                        EmptyQueueCard(
                            icon = Icons.Default.Security,
                            title = "No audit events recorded",
                            description = "Device enrollment, token rotation, rate-limit enforcement, and carrier events appear here."
                        )
                    }
                } else {
                    items(state.auditLogs, key = { it.id }) { log ->
                        AuditLogCard(log)
                    }
                }
            }
        }
    }
}

@Composable
private fun OfflineSmsLogCard(log: SmsLogEntity) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${log.direction}: ${log.recipient}",
                    style = MonoBodyStyle,
                    color = MaterialTheme.colorScheme.onSurface
                )
                StatusPill(
                    label = log.deliveryStatus,
                    toneColor = statusToneColor(log.deliveryStatus)
                )
            }
            Text(
                text = log.messageBody,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3
            )
            Text(
                text = "Logged ${formatTimestamp(log.timestamp)} • Updated ${formatTimestamp(log.updatedAt)}",
                style = MonoLabelStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!log.errorReason.isNullOrBlank()) {
                Text(
                    text = log.errorReason,
                    style = MonoLabelStyle,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun OutboundJobCard(job: SmsJobEntity) {
    val status = SmsJobStatus.fromString(job.status)
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = job.recipient,
                    style = MonoBodyStyle,
                    color = MaterialTheme.colorScheme.onSurface
                )
                StatusPill(label = status.displayLabel, toneColor = statusToneColor(status.name))
            }
            Text(
                text = job.body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${job.segmentCount} seg • ${job.direction} • Retry ${job.retryCount}/${job.maxRetries}",
                    style = MonoLabelStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = formatTimestamp(job.deliveredAt ?: job.sentAt ?: job.submittedAt ?: job.acceptedAt),
                    style = MonoLabelStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!job.errorMessage.isNullOrBlank()) {
                Text(
                    text = "${job.errorCode ?: "ERR"}: ${job.errorMessage}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (job.remoteJobId != null) {
                Text(
                    text = if (job.syncedToServer) "Synced to ALO Hub" else "Pending server report sync",
                    style = MonoLabelStyle,
                    color = if (job.syncedToServer) EmeraldSignal else CyanElectric
                )
            }
        }
    }
}

@Composable
private fun InboundSmsCard(sms: InboundSmsEntity) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "From: ${sms.sender}", style = MonoBodyStyle)
                StatusPill(
                    label = if (sms.syncedToServer) "FORWARDED" else "LOCAL",
                    toneColor = if (sms.syncedToServer) EmeraldSignal else CyanElectric
                )
            }
            Text(
                text = sms.body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Received ${formatTimestamp(sms.receivedAt)}" + (sms.syncError?.let { " • $it" } ?: ""),
                style = MonoLabelStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun AuditLogCard(log: AuditLogEntity) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = log.title, style = MaterialTheme.typography.titleMedium)
                StatusPill(label = log.category, toneColor = statusToneColor(log.severity))
            }
            Text(
                text = log.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = formatTimestamp(log.timestamp),
                style = MonoLabelStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun EmptyQueueCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    description: String
) {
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
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(36.dp)
            )
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
