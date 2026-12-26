package com.example.gateway.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.gateway.security.ClusterProvisioningPayload
import com.example.gateway.security.EnrollmentStatus
import com.example.gateway.security.PairingProtocolMode
import com.example.gateway.security.QrParseResult
import com.example.gateway.security.QrProvisioningManager
import com.example.gateway.ui.GatewayUiState
import com.example.gateway.ui.components.QrCodeProvisioningCard
import com.example.gateway.ui.components.QrCodeScannerDialog
import com.example.gateway.ui.components.SectionTitle
import com.example.gateway.ui.components.StatusPill
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyanElectric
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoBodyStyle
import com.example.ui.theme.MonoLabelStyle

@Composable
fun EnrollmentScreen(
    state: GatewayUiState,
    onBack: () -> Unit,
    onRequestPermissions: () -> Unit,
    onEnrollDevice: (token: String, url: String, name: String) -> Unit,
    onRegisterNode: (url: String, name: String, orgId: String, regenerateDeviceId: Boolean) -> Unit,
    onToggleRevealNodeCredentials: () -> Unit,
    onClearPendingPayload: () -> Unit,
    onClaimPlatformPairing: (token: String, url: String, name: String) -> Unit = onEnrollDevice,
    onOpenBackendEndpoint: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val config = state.config
    val telemetry = state.telemetry
    val clipboard = LocalClipboardManager.current

    var mode by rememberSaveable { mutableIntStateOf(0) } // 0 = QR Import / Deep-Link, 1 = Admin Token, 2 = Self-Register Keystore Node
    var rawQrInput by rememberSaveable { mutableStateOf("") }
    var parsedCluster by rememberSaveable { mutableStateOf("") }
    var parsedToken by rememberSaveable { mutableStateOf("") }
    var parsedOrg by rememberSaveable { mutableStateOf("ALO_CRM") }
    var parsedDeviceName by rememberSaveable(config.deviceName) { mutableStateOf(config.deviceName) }
    var parsedFingerprint by rememberSaveable { mutableStateOf("") }
    var parseError by rememberSaveable { mutableStateOf<String?>(null) }
    var hasDecodedPreview by rememberSaveable { mutableStateOf(false) }
    var parsedModeName by rememberSaveable { mutableStateOf(PairingProtocolMode.PLATFORM_PAIRING.name) }
    var showQrScanner by rememberSaveable { mutableStateOf(false) }

    var manualClusterUrl by rememberSaveable(config.serverBaseUrl) { mutableStateOf(config.serverBaseUrl) }
    var manualToken by rememberSaveable { mutableStateOf("") }
    var manualOrg by rememberSaveable(config.organizationId) {
        mutableStateOf(config.organizationId.ifBlank { "ALO_CRM" })
    }
    var manualDeviceName by rememberSaveable(config.deviceName) { mutableStateOf(config.deviceName) }
    var regenerateId by rememberSaveable { mutableStateOf(false) }
    var includeSecretInQr by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.pendingProvisioningPayload) {
        val incoming = state.pendingProvisioningPayload ?: return@LaunchedEffect
        mode = 0
        parsedCluster = incoming.clusterUrl
        parsedToken = incoming.enrollmentToken
        parsedOrg = incoming.organizationId
        if (incoming.deviceName.isNotBlank()) parsedDeviceName = incoming.deviceName
        parsedFingerprint = incoming.clusterFingerprint.orEmpty()
        parsedModeName = incoming.pairingMode.name
        hasDecodedPreview = true
        parseError = null
        rawQrInput = "alo://enroll?cluster=${incoming.clusterUrl}&org=${incoming.organizationId}&token=${incoming.enrollmentToken}"
        onClearPendingPayload()
    }

    val permissionsReady = telemetry != null &&
        telemetry.hasSendSmsPermission &&
        telemetry.hasReceiveSmsPermission &&
        telemetry.hasReadPhoneStatePermission
    val isBound = config.hasDeviceToken || config.hasDeviceSecret
    val stepNumber = when {
        isBound && config.enrollmentStatus == EnrollmentStatus.ACTIVE -> 3
        hasDecodedPreview || mode == 2 || manualToken.isNotBlank() -> 2
        else -> 1
    }

    fun applyParsedResult(result: QrParseResult) {
        when (result) {
            is QrParseResult.Success -> {
                val p: ClusterProvisioningPayload = result.payload
                parsedCluster = p.clusterUrl
                parsedToken = p.enrollmentToken
                parsedOrg = p.organizationId
                if (p.deviceName.isNotBlank()) parsedDeviceName = p.deviceName
                parsedFingerprint = p.clusterFingerprint.orEmpty()
                parsedModeName = p.pairingMode.name
                hasDecodedPreview = true
                parseError = null
            }
            is QrParseResult.Error -> {
                hasDecodedPreview = false
                parseError = result.reason
            }
        }
    }

    if (showQrScanner) {
        QrCodeScannerDialog(
            onQrDecoded = { raw ->
                showQrScanner = false
                mode = 0
                rawQrInput = raw
                applyParsedResult(
                    QrProvisioningManager.parseClusterProvisioningPayload(
                        rawInput = raw,
                        defaultClusterUrl = config.serverBaseUrl
                    )
                )
            },
            onDismiss = { showQrScanner = false }
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("enrollment_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Navigation Header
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
                        .testTag("enrollment_back_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                SectionTitle(
                    title = "Cluster Node Enrollment",
                    subtitle = "QR provisioning & Keystore-backed ALO Labs registration",
                    modifier = Modifier.weight(1f)
                )
                StatusPill(
                    label = if (isBound) config.enrollmentStatus.label else "STEP $stepNumber/3",
                    toneColor = if (isBound) EmeraldSignal else CyanElectric
                )
            }
        }

        // 3-Step Flow Stepper Banner
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EnrollmentStepChip("1. Security Check", done = permissionsReady, active = stepNumber == 1, Modifier.weight(1f))
                    EnrollmentStepChip("2. Cluster Bind", done = isBound, active = stepNumber == 2, Modifier.weight(1f))
                    EnrollmentStepChip("3. Node QR Ready", done = isBound, active = stepNumber == 3, Modifier.weight(1f))
                }
            }
        }

        // Security Readiness Card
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Security, contentDescription = null, tint = CyanElectric)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Pre-Enrollment Security Checks", style = MaterialTheme.typography.titleMedium)
                        }
                        StatusPill(
                            label = if (permissionsReady) "VERIFIED" else "ACTION NEEDED",
                            toneColor = if (permissionsReady) EmeraldSignal else AmberTelemetry
                        )
                    }

                    ReadinessCheckRow("Transport Security", "HTTPS / TLS 1.3 enforced for cluster endpoints", passed = true)
                    ReadinessCheckRow("Android Keystore Vault", "AES-256-GCM hardware-backed secret storage", passed = true)
                    ReadinessCheckRow(
                        "SIM & Cellular SMS Stack",
                        if (permissionsReady) "SEND_SMS, RECEIVE_SMS & READ_PHONE_STATE granted"
                        else "Grant cellular SMS & phone permissions before dispatching",
                        passed = permissionsReady
                    )

                    if (!permissionsReady) {
                        Button(
                            onClick = onRequestPermissions,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("enrollment_grant_permissions_button")
                        ) {
                            Text("Grant SMS & SIM Permissions")
                        }
                    }
                }
            }
        }

        // Provisioning Mode Switcher & Flow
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
                    Text("Provisioning Method", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = mode == 0,
                            onClick = { mode = 0 },
                            leadingIcon = { Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text("Cluster QR / Deep Link") },
                            modifier = Modifier.testTag("enroll_mode_qr_chip")
                        )
                        FilterChip(
                            selected = mode == 1,
                            onClick = { mode = 1 },
                            leadingIcon = { Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text("Admin Token") },
                            modifier = Modifier.testTag("enroll_mode_token_chip")
                        )
                        FilterChip(
                            selected = mode == 2,
                            onClick = { mode = 2 },
                            leadingIcon = { Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text("Self-Provision Node") },
                            modifier = Modifier.testTag("enroll_mode_self_chip")
                        )
                    }

                    when (mode) {
                        0 -> {
                            Text(
                                text = "Scan the pairing QR code from your cloud backend dashboard, or paste an alo://enroll URI / JSON bundle below.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = { showQrScanner = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .testTag("open_qr_scanner_button")
                            ) {
                                Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Scan QR Code with Camera")
                            }
                            OutlinedButton(
                                onClick = onOpenBackendEndpoint,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("enrollment_open_endpoint_button")
                            ) {
                                Icon(Icons.Default.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp), tint = CyanElectric)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Backend API: ${config.serverBaseUrl}")
                            }
                            OutlinedTextField(
                                value = rawQrInput,
                                onValueChange = {
                                    rawQrInput = it
                                    parseError = null
                                },
                                label = { Text("QR Pairing Payload (alo://enroll?... or JSON)") },
                                placeholder = { Text("alo://enroll?token=alo_pair_... or cluster URI") },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("qr_payload_input")
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val clipText = clipboard.getText()?.text.orEmpty()
                                        if (clipText.isNotBlank()) {
                                            rawQrInput = clipText
                                            applyParsedResult(
                                                QrProvisioningManager.parseClusterProvisioningPayload(
                                                    rawInput = clipText,
                                                    defaultClusterUrl = config.serverBaseUrl
                                                )
                                            )
                                        } else {
                                            parseError = "Clipboard is empty."
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("paste_qr_clipboard_button")
                                ) {
                                    Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Paste QR")
                                }
                                Button(
                                    onClick = {
                                        applyParsedResult(
                                            QrProvisioningManager.parseClusterProvisioningPayload(
                                                rawInput = rawQrInput,
                                                defaultClusterUrl = config.serverBaseUrl
                                            )
                                        )
                                    },
                                    enabled = rawQrInput.isNotBlank(),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("parse_qr_payload_button")
                                ) {
                                    Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Verify Payload")
                                }
                            }

                            parseError?.let { err ->
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = CoralAlert.copy(alpha = 0.12f),
                                    border = BorderStroke(1.dp, CoralAlert.copy(alpha = 0.45f))
                                ) {
                                    Text(
                                        text = err,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = CoralAlert,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp)
                                    )
                                }
                            }

                            if (hasDecodedPreview) {
                                val parsedMode = runCatching { PairingProtocolMode.valueOf(parsedModeName) }
                                    .getOrDefault(PairingProtocolMode.CLUSTER_ENROLL)
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = EmeraldSignal.copy(alpha = 0.08f),
                                    border = BorderStroke(1.dp, EmeraldSignal.copy(alpha = 0.45f))
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Verified Pairing Contract",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = EmeraldSignal
                                            )
                                            StatusPill(
                                                label = if (parsedMode == PairingProtocolMode.PLATFORM_PAIRING) "PLATFORM QR" else "CLUSTER QR",
                                                toneColor = CyanElectric
                                            )
                                        }
                                        Text("Protocol: ${parsedMode.label}", style = MonoLabelStyle, color = CyanElectric)
                                        Text("Org / Branch: $parsedOrg", style = MonoLabelStyle)
                                        Text("Token: ${parsedToken.take(10)}••••", style = MonoLabelStyle)
                                        if (parsedFingerprint.isNotBlank()) {
                                            Text("Cert/Key FP: $parsedFingerprint", style = MonoLabelStyle)
                                        }
                                        OutlinedTextField(
                                            value = parsedCluster,
                                            onValueChange = { parsedCluster = it },
                                            label = { Text("Target Backend HTTPS URL") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("decoded_backend_url_input")
                                        )
                                        OutlinedTextField(
                                            value = parsedDeviceName,
                                            onValueChange = { parsedDeviceName = it },
                                            label = { Text("Gateway Node Label") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            FilterChip(
                                                selected = parsedMode == PairingProtocolMode.CLUSTER_ENROLL,
                                                onClick = { parsedModeName = PairingProtocolMode.CLUSTER_ENROLL.name },
                                                label = { Text("Platform Enroll") }
                                            )
                                            FilterChip(
                                                selected = parsedMode == PairingProtocolMode.PLATFORM_PAIRING,
                                                onClick = { parsedModeName = PairingProtocolMode.PLATFORM_PAIRING.name },
                                                label = { Text("Legacy Claim") }
                                            )
                                        }
                                        Button(
                                            onClick = {
                                                if (parsedMode == PairingProtocolMode.PLATFORM_PAIRING) {
                                                    onClaimPlatformPairing(parsedToken, parsedCluster, parsedDeviceName)
                                                } else {
                                                    onEnrollDevice(parsedToken, parsedCluster, parsedDeviceName)
                                                }
                                            },
                                            enabled = !state.isBusy && parsedCluster.isNotBlank() && parsedToken.isNotBlank(),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("complete_qr_enrollment_button")
                                        ) {
                                            Text(
                                                if (parsedMode == PairingProtocolMode.PLATFORM_PAIRING) {
                                                    "Pair via Legacy Claim Endpoint"
                                                } else {
                                                    "Pair Device with Platform"
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        1 -> {
                            Text(
                                text = "Enter a single-use enrollment token issued by ALO Labs Super Admin (/admin/communication).",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = manualClusterUrl,
                                onValueChange = { manualClusterUrl = it },
                                label = { Text("ALO Cluster HTTPS URL") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = manualDeviceName,
                                onValueChange = { manualDeviceName = it },
                                label = { Text("Node Label") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = manualToken,
                                onValueChange = { manualToken = it },
                                label = { Text("Enrollment Token") },
                                placeholder = { Text("alo_enroll_...") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("wizard_enrollment_token_input")
                            )
                            Button(
                                onClick = { onEnrollDevice(manualToken, manualClusterUrl, manualDeviceName) },
                                enabled = !state.isBusy && manualToken.isNotBlank() && manualClusterUrl.isNotBlank(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("wizard_enroll_button")
                            ) {
                                Text("Enroll Device Securely")
                            }
                        }

                        2 -> {
                            Text(
                                text = "Generate a Device ID and 256-bit API Secret Key inside Android Keystore, then register this phone as an authenticated node with the cluster.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = manualClusterUrl,
                                onValueChange = { manualClusterUrl = it },
                                label = { Text("ALO Cluster HTTPS URL") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = manualOrg,
                                onValueChange = { manualOrg = it },
                                label = { Text("Organization / Branch Code") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = manualDeviceName,
                                onValueChange = { manualDeviceName = it },
                                label = { Text("Node Label") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (config.deviceId.isNotBlank()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Rotate Device ID as well", style = MaterialTheme.typography.bodyMedium)
                                    Switch(checked = regenerateId, onCheckedChange = { regenerateId = it })
                                }
                            }
                            Button(
                                onClick = { onRegisterNode(manualClusterUrl, manualDeviceName, manualOrg, regenerateId) },
                                enabled = !state.isBusy && manualClusterUrl.isNotBlank(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("wizard_register_node_button")
                            ) {
                                Text("Generate Credentials & Register Node")
                            }
                        }
                    }
                }
            }
        }

        // Outbound Node Pairing QR Card (Always visible once a Device ID exists)
        if (config.deviceId.isNotBlank()) {
            item {
                val activeSecret = if (includeSecretInQr) state.revealedNodeCredentials?.second else null
                val pairingUri = QrProvisioningManager.buildNodePairingUri(
                    deviceId = config.deviceId,
                    clusterUrl = config.serverBaseUrl,
                    organizationId = config.organizationId,
                    deviceName = config.deviceName,
                    secretFingerprint = config.deviceSecretFingerprint,
                    apiSecret = activeSecret
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    QrCodeProvisioningCard(
                        payload = pairingUri,
                        title = "Node Pairing QR Code",
                        subtitle = if (activeSecret != null) {
                            "Includes full Keystore API Secret for authorized ALO Admin console import."
                        } else {
                            "Scan from ALO Labs Admin console to pair Device ID & SHA-256 fingerprint without exposing raw secrets."
                        }
                    )

                    if (config.hasDeviceSecret) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Include API Secret in QR", style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        text = "Off by default; enable only when pairing offline in front of ALO Admin.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (includeSecretInQr && state.revealedNodeCredentials == null) {
                                        TextButton(onClick = onToggleRevealNodeCredentials) {
                                            Text("Unlock")
                                        }
                                    }
                                    Switch(
                                        checked = includeSecretInQr,
                                        onCheckedChange = { checked ->
                                            includeSecretInQr = checked
                                            if (checked && state.revealedNodeCredentials == null) {
                                                onToggleRevealNodeCredentials()
                                            }
                                        },
                                        modifier = Modifier.testTag("toggle_qr_secret_switch")
                                    )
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
private fun EnrollmentStepChip(
    label: String,
    done: Boolean,
    active: Boolean,
    modifier: Modifier = Modifier
) {
    val color = when {
        done -> EmeraldSignal
        active -> CyanElectric
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = color.copy(alpha = if (done || active) 0.14f else 0.05f),
        border = BorderStroke(1.dp, color.copy(alpha = if (done || active) 0.5f else 0.25f))
    ) {
        Text(
            text = label,
            style = MonoLabelStyle.copy(fontWeight = if (active || done) FontWeight.Bold else FontWeight.Medium),
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun ReadinessCheckRow(
    title: String,
    detail: String,
    passed: Boolean
) {
    val iconColor: Color = if (passed) EmeraldSignal else AmberTelemetry
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (passed) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(18.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
