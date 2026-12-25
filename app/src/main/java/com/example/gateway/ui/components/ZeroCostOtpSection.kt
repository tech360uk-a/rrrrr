package com.example.gateway.ui.components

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.gateway.data.local.OtpRecordEntity
import com.example.gateway.data.local.SenderChannelEntity
import com.example.gateway.data.local.SimConfigEntity
import com.example.gateway.otp.ZeroCostOtpDispatchResult
import com.example.gateway.otp.ZeroCostOtpRouter
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyanElectric
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoBodyStyle
import com.example.ui.theme.MonoLabelStyle

private val COMPANY_PRESETS = listOf(
    "ALL",
    "ALO_EDUCATION",
    "ALO_ENGLISH",
    "ALO_LEARN",
    "ALO_MARKETING",
    "ALO_AI"
)

@Composable
fun ZeroCostOtpSection(
    senderChannels: List<SenderChannelEntity>,
    otpRecords: List<OtpRecordEntity>,
    simConfigs: List<SimConfigEntity>,
    lastOtpResult: ZeroCostOtpDispatchResult?,
    isBusy: Boolean,
    onAddSenderChannel: (
        companyCode: String,
        label: String,
        channelType: String,
        addressOrPhone: String,
        simSubId: Int?,
        whatsappBridgeUrl: String,
        smtpHost: String,
        smtpPort: Int,
        smtpUsername: String,
        smtpPassword: String
    ) -> Unit,
    onToggleChannel: (id: String, active: Boolean) -> Unit,
    onDeleteChannel: (id: String) -> Unit,
    onDispatchFreeOtp: (companyCode: String, phone: String, email: String, preferWhatsApp: Boolean) -> Unit,
    onVerifyFreeOtp: (companyCode: String, recipient: String, code: String) -> Unit
) {
    var otpCompany by rememberSaveable { mutableStateOf("ALO_EDUCATION") }
    var studentPhone by rememberSaveable { mutableStateOf("") }
    var studentEmail by rememberSaveable { mutableStateOf("") }
    var preferWhatsApp by rememberSaveable { mutableStateOf(true) }
    var verifyCode by rememberSaveable { mutableStateOf("") }

    var addCompany by rememberSaveable { mutableStateOf("ALL") }
    var addChannelTypeIdx by rememberSaveable { mutableIntStateOf(0) } // 0=WA, 1=SIM, 2=GMAIL
    var addLabel by rememberSaveable { mutableStateOf("") }
    var addAddressOrPhone by rememberSaveable { mutableStateOf("") }
    var addSimSubId by rememberSaveable { mutableStateOf<Int?>(null) }
    var addWaBridgeUrl by rememberSaveable { mutableStateOf("") }
    var addSmtpHost by rememberSaveable { mutableStateOf("smtp.gmail.com") }
    var addSmtpPort by rememberSaveable { mutableStateOf("587") }
    var addSmtpUser by rememberSaveable { mutableStateOf("") }
    var addSmtpPass by rememberSaveable { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Free & Private Architecture Guarantee Card
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = EmeraldSignal.copy(alpha = 0.11f),
            border = BorderStroke(1.dp, EmeraldSignal.copy(alpha = 0.45f))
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = EmeraldSignal, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Zero-Cost Multi-Company OTP Router", style = MaterialTheme.typography.titleMedium)
                    }
                    StatusPill(label = "$0 • PRIVATE", toneColor = EmeraldSignal)
                }
                Text(
                    text = "1. WhatsApp first (if available) -> 2. Android SIM Gateway fallback (SmsManager) -> 3. Own Gmail/SMTP fallback. Zero paid SMS providers, zero public signups, unlimited internal companies.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Send & Verify Free Student OTP Card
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
                Text("Student OTP Waterfall Dispatch ($0)", style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    COMPANY_PRESETS.filter { it != "ALL" }.forEach { comp ->
                        FilterChip(
                            selected = otpCompany == comp,
                            onClick = { otpCompany = comp },
                            label = { Text(comp) }
                        )
                    }
                }
                OutlinedTextField(
                    value = studentPhone,
                    onValueChange = { studentPhone = it },
                    label = { Text("Student Phone (E.164)") },
                    placeholder = { Text("+8801711000000") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("otp_student_phone_input")
                )
                OutlinedTextField(
                    value = studentEmail,
                    onValueChange = { studentEmail = it },
                    label = { Text("Student Email Fallback (optional)") },
                    placeholder = { Text("student@example.com") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("otp_student_email_input")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Try WhatsApp First -> SIM Fallback", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = "Falls back automatically to Android SIM if WhatsApp isn't active",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = preferWhatsApp, onCheckedChange = { preferWhatsApp = it })
                }
                Button(
                    onClick = { onDispatchFreeOtp(otpCompany, studentPhone, studentEmail, preferWhatsApp) },
                    enabled = !isBusy && (studentPhone.isNotBlank() || studentEmail.isNotBlank()),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("send_free_otp_button")
                ) {
                    Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Send Free Student OTP")
                }

                lastOtpResult?.let { result ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = CyanElectric.copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, CyanElectric.copy(alpha = 0.45f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Delivered via ${result.channelUsed} • Sender: ${result.senderAddress} • $0",
                                style = MonoBodyStyle,
                                color = EmeraldSignal
                            )
                            Text(
                                text = "Challenge ${result.challengeId}. Obtain the code from the recipient's device.",
                                style = MonoLabelStyle,
                                color = CyanElectric
                            )
                            result.fallbackTrail.forEach { step ->
                                Text(
                                    text = "• $step",
                                    style = MonoLabelStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = verifyCode,
                        onValueChange = { verifyCode = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Enter OTP Code") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("verify_free_otp_input")
                    )
                    OutlinedButton(
                        onClick = {
                            val target = studentPhone.ifBlank { studentEmail }
                            onVerifyFreeOtp(otpCompany, target, verifyCode)
                        },
                        enabled = !isBusy && verifyCode.isNotBlank() && (studentPhone.isNotBlank() || studentEmail.isNotBlank()),
                        modifier = Modifier
                            .height(52.dp)
                            .testTag("verify_free_otp_button")
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Verify")
                    }
                }
            }
        }

        // Add Multiple Phone Numbers / WhatsApp Lines / Gmail Senders Card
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
                Text("Add Sender Numbers & Gmail/SMTP Lines", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Attach unlimited phone numbers, WhatsApp lines, or Gmail accounts across all your companies.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = addChannelTypeIdx == 0,
                        onClick = { addChannelTypeIdx = 0 },
                        leadingIcon = { Icon(Icons.Default.Sms, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("WhatsApp Line") }
                    )
                    FilterChip(
                        selected = addChannelTypeIdx == 1,
                        onClick = { addChannelTypeIdx = 1 },
                        leadingIcon = { Icon(Icons.Default.PhoneAndroid, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Android SIM") }
                    )
                    FilterChip(
                        selected = addChannelTypeIdx == 2,
                        onClick = { addChannelTypeIdx = 2 },
                        leadingIcon = { Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Gmail / SMTP") }
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    COMPANY_PRESETS.forEach { comp ->
                        FilterChip(
                            selected = addCompany == comp,
                            onClick = { addCompany = comp },
                            label = { Text(if (comp == "ALL") "ALL COMPANIES" else comp) }
                        )
                    }
                }

                OutlinedTextField(
                    value = addLabel,
                    onValueChange = { addLabel = it },
                    label = { Text("Sender Label (e.g. Dhaka SIM 2 / ALO English WA)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = addAddressOrPhone,
                    onValueChange = { addAddressOrPhone = it },
                    label = {
                        Text(if (addChannelTypeIdx == 2) "Gmail / Sender Email" else "Phone Number (E.164)")
                    },
                    placeholder = {
                        Text(if (addChannelTypeIdx == 2) "otp@alolabs.net" else "+8801805020100")
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sender_address_input")
                )

                when (addChannelTypeIdx) {
                    0 -> {
                        OutlinedTextField(
                            value = addWaBridgeUrl,
                            onValueChange = { addWaBridgeUrl = it },
                            label = { Text("Self-Hosted WhatsApp Bridge URL (optional)") },
                            placeholder = { Text("http://192.168.1.50:3000/send") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    1 -> {
                        if (simConfigs.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = addSimSubId == null,
                                    onClick = { addSimSubId = null },
                                    label = { Text("Auto SIM") }
                                )
                                simConfigs.forEach { sim ->
                                    FilterChip(
                                        selected = addSimSubId == sim.subscriptionId,
                                        onClick = { addSimSubId = sim.subscriptionId },
                                        label = { Text("SIM ${sim.slotIndex + 1}: ${sim.carrierName}") }
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = addSmtpHost,
                                onValueChange = { addSmtpHost = it },
                                label = { Text("SMTP Host") },
                                singleLine = true,
                                modifier = Modifier.weight(2f)
                            )
                            OutlinedTextField(
                                value = addSmtpPort,
                                onValueChange = { addSmtpPort = it.filter { ch -> ch.isDigit() } },
                                label = { Text("Port") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        OutlinedTextField(
                            value = addSmtpUser,
                            onValueChange = { addSmtpUser = it },
                            label = { Text("SMTP Username (or Gmail)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = addSmtpPass,
                            onValueChange = { addSmtpPass = it },
                            label = { Text("Gmail App Password / SMTP Secret (Keystore Encrypted)") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Button(
                    onClick = {
                        val type = when (addChannelTypeIdx) {
                            0 -> ZeroCostOtpRouter.TYPE_WHATSAPP
                            1 -> ZeroCostOtpRouter.TYPE_ANDROID_SIM
                            else -> ZeroCostOtpRouter.TYPE_GMAIL_SMTP
                        }
                        onAddSenderChannel(
                            addCompany,
                            addLabel,
                            type,
                            addAddressOrPhone,
                            addSimSubId,
                            addWaBridgeUrl,
                            addSmtpHost,
                            addSmtpPort.toIntOrNull() ?: 587,
                            addSmtpUser,
                            addSmtpPass
                        )
                        addLabel = ""
                        addAddressOrPhone = ""
                        addSmtpPass = ""
                    },
                    enabled = !isBusy && (addAddressOrPhone.isNotBlank() || addChannelTypeIdx == 1),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("add_sender_channel_button")
                ) {
                    Icon(Icons.Default.AddCircleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Add Free Sender Line")
                }
            }
        }

        // Active Multi-Company Pool List
        if (senderChannels.isNotEmpty()) {
            Text(
                text = "Registered Multi-Company Pool (${senderChannels.size})",
                style = MaterialTheme.typography.titleMedium
            )
            senderChannels.forEach { ch ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(ch.label, style = MaterialTheme.typography.titleSmall)
                                StatusPill(
                                    label = ch.channelType,
                                    toneColor = when (ch.channelType) {
                                        ZeroCostOtpRouter.TYPE_WHATSAPP -> EmeraldSignal
                                        ZeroCostOtpRouter.TYPE_ANDROID_SIM -> CyanElectric
                                        else -> AmberTelemetry
                                    }
                                )
                            }
                            Text(
                                text = "${ch.companyCode} • ${ch.addressOrPhone} • Sent: ${ch.sentCount} ($0)",
                                style = MonoLabelStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = ch.isActive, onCheckedChange = { onToggleChannel(ch.id, it) })
                        IconButton(
                            onClick = { onDeleteChannel(ch.id) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "Remove sender line", tint = CoralAlert)
                        }
                    }
                }
            }
        }

        // Recent Free OTP Audit List
        if (otpRecords.isNotEmpty()) {
            Text(
                text = "Recent Zero-Cost OTP Deliveries (${otpRecords.size})",
                style = MaterialTheme.typography.titleMedium
            )
            otpRecords.take(10).forEach { rec ->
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
                            Text(
                                text = rec.recipientPhone.ifBlank { rec.recipientEmail },
                                style = MonoBodyStyle,
                                color = CyanElectric
                            )
                            StatusPill(
                                label = "${rec.channelUsed} • ${rec.status}",
                                toneColor = if (rec.status == "VERIFIED") EmeraldSignal else AmberTelemetry
                            )
                        }
                        Text(
                            text = "${rec.companyCode} • From: ${rec.senderAddress} • $0.00 • ${formatTimestamp(rec.createdAt)}",
                            style = MonoLabelStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
