package com.example.gateway.ui.screens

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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.gateway.data.local.SmsJobEntity
import com.example.gateway.data.local.SmsJobStatus
import com.example.gateway.data.local.SmsLogEntity
import com.example.gateway.ui.GatewayUiState
import com.example.gateway.ui.components.StatusPill
import com.example.gateway.ui.components.formatTimestamp
import com.example.gateway.ui.components.statusToneColor
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyanElectric
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoBodyStyle
import com.example.ui.theme.MonoLabelStyle

enum class DeliveryReportFilter(val label: String, val testTag: String) {
    ALL("All", "report_filter_all"),
    SENT("Sent", "report_filter_sent"),
    DELIVERED("Delivered", "report_filter_delivered"),
    FAILED("Failed", "report_filter_failed")
}

data class DeliveryReportItem(
    val id: String,
    val recipient: String,
    val body: String,
    val status: SmsJobStatus,
    val simSubscriptionId: Int?,
    val segmentCount: Int,
    val direction: String,
    val campaignId: String?,
    val retryCount: Int,
    val maxRetries: Int,
    val acceptedAt: Long,
    val submittedAt: Long?,
    val sentAt: Long?,
    val deliveredAt: Long?,
    val updatedAt: Long,
    val errorCode: String?,
    val errorMessage: String?
) {
    val canRetry: Boolean
        get() = status == SmsJobStatus.FAILED ||
            status == SmsJobStatus.UNKNOWN ||
            status == SmsJobStatus.RATE_LIMITED
}

fun buildDeliveryReportItems(
    jobs: List<SmsJobEntity>,
    smsLogs: List<SmsLogEntity>
): List<DeliveryReportItem> {
    val byId = LinkedHashMap<String, DeliveryReportItem>(jobs.size + smsLogs.size)
    val logMap = smsLogs.associateBy { it.id }

    for (job in jobs) {
        val log = logMap[job.id]
        val jobStatus = SmsJobStatus.fromString(job.status)
        val latest = maxOf(
            job.deliveredAt ?: 0L,
            job.sentAt ?: 0L,
            job.submittedAt ?: 0L,
            job.acceptedAt,
            log?.updatedAt ?: 0L
        )
        byId[job.id] = DeliveryReportItem(
            id = job.id,
            recipient = job.recipient,
            body = job.body,
            status = jobStatus,
            simSubscriptionId = job.simSubscriptionId,
            segmentCount = job.segmentCount,
            direction = job.direction,
            campaignId = job.campaignId,
            retryCount = job.retryCount,
            maxRetries = job.maxRetries,
            acceptedAt = job.acceptedAt,
            submittedAt = job.submittedAt,
            sentAt = job.sentAt,
            deliveredAt = job.deliveredAt,
            updatedAt = latest,
            errorCode = job.errorCode,
            errorMessage = job.errorMessage ?: log?.errorReason
        )
    }

    for (log in smsLogs) {
        if (log.direction == "INBOUND" || byId.containsKey(log.id)) continue
        val status = SmsJobStatus.fromString(log.deliveryStatus)
        byId[log.id] = DeliveryReportItem(
            id = log.id,
            recipient = log.recipient,
            body = log.messageBody,
            status = status,
            simSubscriptionId = log.simSubscriptionId,
            segmentCount = 1,
            direction = log.direction,
            campaignId = null,
            retryCount = 0,
            maxRetries = 3,
            acceptedAt = log.timestamp,
            submittedAt = if (status == SmsJobStatus.SUBMITTED || status == SmsJobStatus.SENT || status == SmsJobStatus.DELIVERED) log.updatedAt else null,
            sentAt = if (status == SmsJobStatus.SENT || status == SmsJobStatus.DELIVERED) log.updatedAt else null,
            deliveredAt = if (status == SmsJobStatus.DELIVERED) log.updatedAt else null,
            updatedAt = log.updatedAt,
            errorCode = null,
            errorMessage = log.errorReason
        )
    }

    return byId.values.sortedByDescending { it.updatedAt }
}

fun LazyListScope.deliveryReportsTabContent(
    state: GatewayUiState,
    filter: DeliveryReportFilter,
    onSelectFilter: (DeliveryReportFilter) -> Unit,
    onRetryJob: (String) -> Unit,
    onRetryAllFailed: () -> Unit,
    onOpenDispatchConsole: () -> Unit
) {
    val allReports = buildDeliveryReportItems(state.jobs, state.smsLogs)
    val sentCount = allReports.count { it.status == SmsJobStatus.SENT }
    val deliveredCount = allReports.count { it.status == SmsJobStatus.DELIVERED }
    val failedCount = allReports.count { it.canRetry }
    val pendingCount = allReports.count {
        it.status == SmsJobStatus.QUEUED ||
            it.status == SmsJobStatus.ACCEPTED ||
            it.status == SmsJobStatus.SUBMITTED
    }

    val filteredReports = when (filter) {
        DeliveryReportFilter.ALL -> allReports
        DeliveryReportFilter.SENT -> allReports.filter { it.status == SmsJobStatus.SENT || it.status == SmsJobStatus.SUBMITTED }
        DeliveryReportFilter.DELIVERED -> allReports.filter { it.status == SmsJobStatus.DELIVERED }
        DeliveryReportFilter.FAILED -> allReports.filter { it.canRetry }
    }

    item {
        Surface(
            modifier = Modifier.testTag("delivery_reports_summary_card"),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Real-Time Delivery Stream", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (state.config.isGatewayRunning) {
                                "Live Room + SmsStatusReceiver callbacks active"
                            } else {
                                "Tracking carrier SENT, DELIVERED & FAILED callbacks"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusPill(
                        label = if (state.config.isGatewayRunning) "LIVE STREAM" else "READY",
                        toneColor = if (state.config.isGatewayRunning) EmeraldSignal else CyanElectric
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DeliveryStatTile(
                        label = "Sent",
                        count = sentCount,
                        icon = Icons.Default.Send,
                        color = CyanElectric,
                        modifier = Modifier.weight(1f)
                    )
                    DeliveryStatTile(
                        label = "Delivered",
                        count = deliveredCount,
                        icon = Icons.Default.CheckCircle,
                        color = EmeraldSignal,
                        modifier = Modifier.weight(1f)
                    )
                    DeliveryStatTile(
                        label = "Failed",
                        count = failedCount,
                        icon = Icons.Default.ErrorOutline,
                        color = CoralAlert,
                        modifier = Modifier.weight(1f)
                    )
                    DeliveryStatTile(
                        label = "Pending",
                        count = pendingCount,
                        icon = Icons.Default.Schedule,
                        color = AmberTelemetry,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (failedCount > 0) {
                    Button(
                        onClick = onRetryAllFailed,
                        enabled = !state.isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = CoralAlert),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("retry_all_failed_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Retry All Failed ($failedCount)")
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
            DeliveryReportFilter.entries.forEach { option ->
                val count = when (option) {
                    DeliveryReportFilter.ALL -> allReports.size
                    DeliveryReportFilter.SENT -> allReports.count { it.status == SmsJobStatus.SENT || it.status == SmsJobStatus.SUBMITTED }
                    DeliveryReportFilter.DELIVERED -> deliveredCount
                    DeliveryReportFilter.FAILED -> failedCount
                }
                FilterChip(
                    selected = filter == option,
                    onClick = { onSelectFilter(option) },
                    label = { Text("${option.label} ($count)") },
                    modifier = Modifier.testTag(option.testTag)
                )
            }
        }
    }

    if (filteredReports.isEmpty()) {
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
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Sms,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = if (allReports.isEmpty()) "No Delivery Reports Recorded" else "No ${filter.label} Messages",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Dispatch messages from the SMS Dispatch Console or gateway queue to inspect live SENT, DELIVERED, and FAILED receipts.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = onOpenDispatchConsole,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("empty_reports_open_console_button")
                    ) {
                        Text("Open Dispatch Console")
                    }
                }
            }
        }
    } else {
        items(filteredReports, key = { "report_${it.id}" }) { report ->
            DeliveryReportCard(
                report = report,
                isBusy = state.isBusy,
                onRetry = { onRetryJob(report.id) }
            )
        }
    }
}

@Composable
private fun DeliveryStatTile(
    label: String,
    count: Int,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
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
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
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

@Composable
private fun DeliveryReportCard(
    report: DeliveryReportItem,
    isBusy: Boolean,
    onRetry: () -> Unit
) {
    val statusTone = statusToneColor(report.status.name)
    Surface(
        modifier = Modifier.testTag("delivery_report_card_${report.id}"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (report.canRetry) 1.25.dp else 1.dp,
            color = if (report.canRetry) CoralAlert.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)
        )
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
                    Text(
                        text = report.recipient,
                        style = MonoBodyStyle.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = buildString {
                            append(report.direction)
                            append(" • ${report.segmentCount} seg")
                            report.simSubscriptionId?.let { append(" • SIM sub=$it") }
                            report.campaignId?.let { append(" • $it") }
                        },
                        style = MonoLabelStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusPill(
                    label = report.status.displayLabel,
                    toneColor = statusTone
                )
            }

            Text(
                text = report.body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

            // Carrier Lifecycle Timestamps Grid
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Queued: ${formatTimestamp(report.acceptedAt)}",
                        style = MonoLabelStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Attempts: ${report.retryCount}/${report.maxRetries}",
                        style = MonoLabelStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Sent: ${report.sentAt?.let(::formatTimestamp) ?: "--"}",
                        style = MonoLabelStyle,
                        color = if (report.sentAt != null) CyanElectric else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Delivered: ${report.deliveredAt?.let(::formatTimestamp) ?: "--"}",
                        style = MonoLabelStyle,
                        color = if (report.deliveredAt != null) EmeraldSignal else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = "Updated: ${formatTimestamp(report.updatedAt)}",
                    style = MonoLabelStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (!report.errorMessage.isNullOrBlank()) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = CoralAlert.copy(alpha = 0.1f),
                    border = BorderStroke(1.dp, CoralAlert.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = listOfNotNull(report.errorCode, report.errorMessage).joinToString(": "),
                        style = MaterialTheme.typography.bodySmall,
                        color = CoralAlert,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
            }

            if (report.canRetry) {
                OutlinedButton(
                    onClick = onRetry,
                    enabled = !isBusy,
                    border = BorderStroke(1.dp, CoralAlert.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("retry_report_button_${report.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        tint = CoralAlert,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Retry Dispatch", color = CoralAlert)
                }
            }
        }
    }
}
