package com.example.gateway.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ScheduleSend
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.gateway.data.local.SmsJobEntity
import com.example.gateway.data.local.SmsJobStatus
import com.example.gateway.sms.SmsSegmentCalculator
import com.example.gateway.ui.GatewayUiState
import com.example.gateway.ui.components.SectionTitle
import com.example.gateway.ui.components.StatusPill
import com.example.gateway.ui.components.formatTimestamp
import com.example.gateway.ui.components.statusToneColor
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyanElectric
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoBodyStyle
import com.example.ui.theme.MonoLabelStyle

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DispatchConsoleScreen(
    state: GatewayUiState,
    onBack: () -> Unit,
    onDispatchBatch: (recipientsRaw: String, body: String, simSubId: Int?, priority: Int, dispatchNow: Boolean) -> Unit,
    onProcessQueueNow: () -> Unit,
    onDispatchQueuedJobNow: (jobId: String) -> Unit,
    onPrioritizeJob: (jobId: String) -> Unit,
    onCancelQueuedJob: (jobId: String) -> Unit,
    onRetryJob: (jobId: String) -> Unit,
    onRetryAllFailed: () -> Unit,
    onClearPendingQueue: () -> Unit,
    onOpenDeliveryReports: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    var recipientsText by rememberSaveable { mutableStateOf("") }
    var messageBody by rememberSaveable { mutableStateOf("") }
    var selectedSimSubId by rememberSaveable { mutableStateOf<Int?>(null) }
    var selectedPriority by rememberSaveable { mutableIntStateOf(5) } // 1 = High OTP, 5 = Normal

    val batchParse = SmsSegmentCalculator.parseRecipientBatch(recipientsText)
    val segmentInfo = SmsSegmentCalculator.analyze(messageBody)
    val liveSimsMap = state.telemetry?.sims.orEmpty().associateBy { it.subscriptionId }

    val managedQueueJobs = state.jobs.filter {
        val status = SmsJobStatus.fromString(it.status)
        status == SmsJobStatus.QUEUED ||
            status == SmsJobStatus.ACCEPTED ||
            status == SmsJobStatus.RATE_LIMITED ||
            status == SmsJobStatus.SUBMITTED ||
            status == SmsJobStatus.FAILED
    }
    val pendingCount = managedQueueJobs.count {
        val s = SmsJobStatus.fromString(it.status)
        s == SmsJobStatus.QUEUED || s == SmsJobStatus.ACCEPTED || s == SmsJobStatus.RATE_LIMITED
    }
    val failedCount = managedQueueJobs.count { SmsJobStatus.fromString(it.status) == SmsJobStatus.FAILED }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("dispatch_console_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("dispatch_console_back_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                SectionTitle(
                    title = "SMS Dispatch Console",
                    subtitle = "Direct single & batch SIM dispatch with live queue control",
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = onOpenDeliveryReports,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("console_open_reports_button")
                ) {
                    Text("Reports")
                }
            }
        }

        // Composer Card: Recipients, Body, SIM Slot Selector, Batch Dispatch Actions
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
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("1. Recipient Numbers", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(
                                onClick = {
                                    recipientsText = "+8801711000101\n+8801811000202"
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text("Sample Batch")
                            }
                            if (recipientsText.isNotBlank()) {
                                TextButton(
                                    onClick = { recipientsText = "" },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Text("Clear")
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = recipientsText,
                        onValueChange = { recipientsText = it },
                        label = { Text("Recipient(s) E.164 (comma or newline separated)") },
                        placeholder = { Text("+8801711000101, +8801811000202") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("console_recipient_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${batchParse.validRecipients.size} valid recipient(s)" +
                                if (batchParse.duplicateCount > 0) " • ${batchParse.duplicateCount} dup skipped" else "",
                            style = MonoLabelStyle,
                            color = if (batchParse.validRecipients.isNotEmpty()) EmeraldSignal else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (batchParse.invalidTokens.isNotEmpty()) {
                            Text(
                                text = "${batchParse.invalidTokens.size} invalid",
                                style = MonoLabelStyle,
                                color = CoralAlert
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                    Text("2. Message Body Editor", style = MaterialTheme.typography.titleMedium)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = false,
                            onClick = {
                                messageBody = "ALO Verification: Your security code is 482910. Valid for 5 minutes."
                            },
                            label = { Text("OTP Template") }
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                messageBody = "ALO Admissions: Your counselor is ready for your scheduled callback."
                            },
                            label = { Text("Counselor Alert") }
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                messageBody = "ALO Portal: Reminder for document verification today at 3:00 PM."
                            },
                            label = { Text("Portal Notice") }
                        )
                    }

                    OutlinedTextField(
                        value = messageBody,
                        onValueChange = { messageBody = it },
                        label = { Text("SMS Message Body") },
                        placeholder = { Text("Type message or select a template above...") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("console_message_body_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${segmentInfo.charCount} chars • ${segmentInfo.segmentCount} seg(s) • ${segmentInfo.remainingInCurrentSegment} left",
                            style = MonoLabelStyle,
                            color = CyanElectric
                        )
                        Text(
                            text = if (segmentInfo.isUnicode) "UCS-2 Unicode" else "GSM-7",
                            style = MonoLabelStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                    Text("3. SIM Slot Selector", style = MaterialTheme.typography.titleMedium)
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("console_sim_selector"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = selectedSimSubId == null,
                            onClick = { selectedSimSubId = null },
                            leadingIcon = { Icon(Icons.Default.Router, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text("Auto Round-Robin") },
                            modifier = Modifier.testTag("sim_slot_auto")
                        )
                        state.simConfigs.forEach { sim ->
                            val live = liveSimsMap[sim.subscriptionId]
                            val dbmLabel = live?.signalDbm?.let { " • ${it}dBm" }.orEmpty()
                            val roamTag = if (live?.isRoaming == true) " [ROAM]" else ""
                            FilterChip(
                                selected = selectedSimSubId == sim.subscriptionId,
                                onClick = { selectedSimSubId = sim.subscriptionId },
                                leadingIcon = { Icon(Icons.Default.SimCard, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = {
                                    Text("Slot ${sim.slotIndex + 1} (${sim.carrierName}$dbmLabel$roamTag)")
                                },
                                modifier = Modifier.testTag("sim_slot_${sim.subscriptionId}")
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Priority:", style = MaterialTheme.typography.bodyMedium)
                        FilterChip(
                            selected = selectedPriority == 1,
                            onClick = { selectedPriority = 1 },
                            leadingIcon = { Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text("High (OTP)") },
                            modifier = Modifier.testTag("priority_high_chip")
                        )
                        FilterChip(
                            selected = selectedPriority == 5,
                            onClick = { selectedPriority = 5 },
                            label = { Text("Normal Batch") },
                            modifier = Modifier.testTag("priority_normal_chip")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                onDispatchBatch(recipientsText, messageBody, selectedSimSubId, selectedPriority, true)
                            },
                            enabled = !state.isBusy && batchParse.validRecipients.isNotEmpty() && messageBody.isNotBlank(),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("console_dispatch_now_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                if (batchParse.validRecipients.size > 1) "Dispatch (${batchParse.validRecipients.size})"
                                else "Dispatch Now"
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                onDispatchBatch(recipientsText, messageBody, selectedSimSubId, selectedPriority, false)
                            },
                            enabled = !state.isBusy && batchParse.validRecipients.isNotEmpty() && messageBody.isNotBlank(),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("console_queue_batch_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ScheduleSend, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Queue Batch")
                        }
                    }
                }
            }
        }

        // Batch Queue Management Header & Actions
        item {
            Surface(
                modifier = Modifier.testTag("batch_queue_manager"),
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
                            Text("Batch Dispatch Queue Manager", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "$pendingCount queued/waiting • $failedCount failed • ${state.queueDepth} active queue depth",
                                style = MonoLabelStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        StatusPill(
                            label = if (pendingCount > 0) "$pendingCount QUEUED" else "CLEAR",
                            toneColor = if (pendingCount > 0) AmberTelemetry else EmeraldSignal
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onProcessQueueNow,
                            enabled = !state.isBusy && (pendingCount > 0 || failedCount > 0),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("process_batch_queue_button")
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Run Queue")
                        }
                        OutlinedButton(
                            onClick = onClearPendingQueue,
                            enabled = !state.isBusy && pendingCount > 0,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("clear_pending_queue_button")
                        ) {
                            Icon(Icons.Default.ClearAll, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Clear Queued")
                        }
                    }

                    if (failedCount > 0) {
                        OutlinedButton(
                            onClick = onRetryAllFailed,
                            enabled = !state.isBusy,
                            border = BorderStroke(1.dp, CoralAlert.copy(alpha = 0.65f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("console_retry_all_failed_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, tint = CoralAlert, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Retry Failed Batch Jobs ($failedCount)", color = CoralAlert)
                        }
                    }
                }
            }
        }

        if (managedQueueJobs.isEmpty()) {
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
                            imageVector = Icons.AutoMirrored.Filled.ScheduleSend,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(34.dp)
                        )
                        Text("Batch Queue Empty", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Add one or multiple recipients above and tap Queue Batch or Dispatch Now to manage jobs here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(managedQueueJobs, key = { "console_job_${it.id}" }) { job ->
                BatchQueueJobCard(
                    job = job,
                    isBusy = state.isBusy,
                    onRunNow = { onDispatchQueuedJobNow(job.id) },
                    onPrioritize = { onPrioritizeJob(job.id) },
                    onRetry = { onRetryJob(job.id) },
                    onCancel = { onCancelQueuedJob(job.id) }
                )
            }
        }
    }
}

@Composable
private fun BatchQueueJobCard(
    job: SmsJobEntity,
    isBusy: Boolean,
    onRunNow: () -> Unit,
    onPrioritize: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit
) {
    val status = SmsJobStatus.fromString(job.status)
    val isPending = status == SmsJobStatus.QUEUED ||
        status == SmsJobStatus.ACCEPTED ||
        status == SmsJobStatus.RATE_LIMITED
    val isFailed = status == SmsJobStatus.FAILED || status == SmsJobStatus.UNKNOWN

    Surface(
        modifier = Modifier.testTag("batch_queue_job_${job.id}"),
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
                    Text(
                        text = job.recipient,
                        style = MonoBodyStyle.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = buildString {
                            append("P${job.priority} • ${job.segmentCount} seg")
                            job.simSubscriptionId?.let { append(" • SIM sub=$it") }
                            job.campaignId?.let { append(" • $it") }
                        },
                        style = MonoLabelStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusPill(label = status.displayLabel, toneColor = statusToneColor(status.name))
            }

            Text(
                text = job.body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2
            )

            Text(
                text = "Queued ${formatTimestamp(job.acceptedAt)} • Retries ${job.retryCount}/${job.maxRetries}",
                style = MonoLabelStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!job.errorMessage.isNullOrBlank()) {
                Text(
                    text = "${job.errorCode ?: "ERR"}: ${job.errorMessage}",
                    style = MaterialTheme.typography.bodySmall,
                    color = CoralAlert
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isPending) {
                    OutlinedButton(
                        onClick = onRunNow,
                        enabled = !isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("dispatch_queued_job_${job.id}")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Send")
                    }
                    if (job.priority > 1) {
                        IconButton(
                            onClick = onPrioritize,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("prioritize_job_${job.id}")
                        ) {
                            Icon(Icons.Default.Bolt, contentDescription = "Prioritize job", tint = AmberTelemetry)
                        }
                    }
                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("cancel_queued_job_${job.id}")
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Cancel queued job", tint = CoralAlert)
                    }
                } else if (isFailed) {
                    OutlinedButton(
                        onClick = onRetry,
                        enabled = !isBusy,
                        border = BorderStroke(1.dp, CoralAlert.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("retry_queued_job_${job.id}")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = CoralAlert, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Retry", color = CoralAlert)
                    }
                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("cancel_queued_job_${job.id}")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Dismiss failed job", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
