package com.example.gateway.calling.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.gateway.calling.domain.AloCallingEngine
import com.example.gateway.calling.domain.CallType
import com.example.gateway.calling.domain.CallingRole
import com.example.gateway.calling.domain.CounselorPresence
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

@Composable
fun CallingScreen(
    viewModel: CallingViewModel,
    onNavigateToFallbackChat: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val localVideo by viewModel.localVideoTrackFlow.collectAsStateWithLifecycle()
    val remoteVideo by viewModel.remoteVideoTrackFlow.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var hasMic by rememberSaveable {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasCamera by rememberSaveable {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }

    val mediaPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        hasMic = result[Manifest.permission.RECORD_AUDIO]
            ?: (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        hasCamera = result[Manifest.permission.CAMERA]
            ?: (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }

    var studentId by rememberSaveable { mutableStateOf("AE-20260001") }
    var studentName by rememberSaveable { mutableStateOf("Student Applicant") }
    var branchId by rememberSaveable { mutableStateOf("DHK-MAIN") }
    var callbackNote by rememberSaveable { mutableStateOf("") }
    var feedbackNote by rememberSaveable { mutableStateOf("") }
    var feedbackRating by rememberSaveable { mutableIntStateOf(5) }
    var counselorNotes by rememberSaveable { mutableStateOf("") }
    var followUpTask by rememberSaveable { mutableStateOf("") }
    var followUpDay by rememberSaveable { mutableIntStateOf(3) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionTitle(
                title = "ALO Calling & Comms Desk",
                subtitle = "WebRTC voice/video consultations, branch presence & WhatsApp/SLA governance"
            )
        }

        if (state.isBusy) {
            item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
        }

        if (!state.bannerMessage.isNullOrBlank()) {
            item {
                val tone = if (state.bannerIsError) CoralAlert else EmeraldSignal
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = tone.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, tone.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = state.bannerMessage.orEmpty(),
                        style = MonoBodyStyle,
                        color = tone,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp)
                    )
                }
            }
        }

        // Role Switcher
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.activeRole == CallingRole.STUDENT,
                    onClick = { viewModel.selectRole(CallingRole.STUDENT) },
                    leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Student Portal") },
                    modifier = Modifier.testTag("role_student_chip")
                )
                FilterChip(
                    selected = state.activeRole == CallingRole.COUNSELOR || state.activeRole == CallingRole.BRANCH_MANAGER,
                    onClick = { viewModel.selectRole(CallingRole.COUNSELOR) },
                    leadingIcon = { Icon(Icons.Default.SupportAgent, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Counselor Desk") },
                    modifier = Modifier.testTag("role_counselor_chip")
                )
                FilterChip(
                    selected = state.activeRole == CallingRole.SUPER_ADMIN || state.activeRole == CallingRole.OWNER,
                    onClick = { viewModel.selectRole(CallingRole.SUPER_ADMIN) },
                    leadingIcon = { Icon(Icons.Default.AdminPanelSettings, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Admin & Pool") },
                    modifier = Modifier.testTag("role_admin_chip")
                )
            }
        }

        // Active Call Overlay (WebRTC PeerConnection + Controls)
        item {
            ActiveCallOverlay(
                call = state.activeCall,
                activeRole = state.activeRole,
                eglContext = viewModel.getEglContext(),
                localVideoTrack = localVideo,
                remoteVideoTrack = remoteVideo,
                counselors = state.counselors,
                onAccept = { viewModel.acceptIncomingCall(hasMic, hasCamera) },
                onReject = { viewModel.endOrCancelActiveCall("rejected") },
                onEndCall = { viewModel.endOrCancelActiveCall("ended_by_user") },
                onToggleMute = viewModel::toggleMute,
                onToggleCamera = viewModel::toggleCamera,
                onSwitchCamera = viewModel::switchCamera,
                onToggleHold = viewModel::toggleHold,
                onSelectAudioRoute = viewModel::selectAudioRoute,
                onReconnectIce = viewModel::reconnectIce,
                onTransfer = viewModel::transferActiveCall,
                onDismiss = viewModel::dismissActiveCall
            )
        }

        // Permission & Fallback Banner
        if (!hasMic || !hasCamera) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = AmberTelemetry.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, AmberTelemetry.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = AmberTelemetry)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (!hasMic) "Mic & Camera Permissions Needed" else "Camera Permission Disabled (Voice Ready)",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        Text(
                            text = if (!hasMic) {
                                "Allow Microphone for ALO Voice Calls and Camera for Video Consultations. If denied, schedule a Callback or use SMS/Text Desk below."
                            } else {
                                "Microphone is active for Voice Calls; allow Camera anytime for Video Consultations."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    mediaPermissionLauncher.launch(
                                        arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("request_call_permissions_button")
                            ) { Text("Allow Audio/Video") }
                            OutlinedButton(
                                onClick = onNavigateToFallbackChat,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) { Text("Text / SMS Hub") }
                        }
                    }
                }
            }
        }

        when (state.activeRole) {
            CallingRole.STUDENT -> {
                item {
                    StudentCallPortalCard(
                        studentId = studentId,
                        studentName = studentName,
                        branchId = branchId,
                        isDhakaOpen = state.isDhakaOfficeOpen,
                        hasMic = hasMic,
                        hasCamera = hasCamera,
                        urgentHotline = state.governancePolicy.urgentHotlineE164,
                        counselors = state.counselors,
                        onStudentIdChange = { studentId = it },
                        onStudentNameChange = { studentName = it },
                        onBranchChange = {
                            branchId = it
                            viewModel.updateActorIdentity(studentId, it)
                        },
                        onRefreshCounselors = viewModel::refreshCounselors,
                        onCallCounselor = { cId, type ->
                            viewModel.startStudentCall(studentId, studentName, branchId, cId, type, hasMic, hasCamera)
                        }
                    )
                }

                item {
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
                            Text("Request Callback (Voice / WhatsApp / SMS)", style = MaterialTheme.typography.titleMedium)
                            OutlinedTextField(
                                value = callbackNote,
                                onValueChange = { callbackNote = it },
                                label = { Text("Preferred topic or question") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = {
                                    viewModel.requestCallback(
                                        studentId = studentId,
                                        studentName = studentName,
                                        branchId = branchId,
                                        preferredChannel = "VOICE",
                                        preferredWindowDhaka = "Next available Dhaka slot",
                                        note = callbackNote.ifBlank { "Consultation callback requested" }
                                    )
                                    callbackNote = ""
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("request_callback_button")
                            ) {
                                Icon(Icons.Default.Schedule, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Schedule Counselor Callback")
                            }
                        }
                    }
                }
            }

            CallingRole.COUNSELOR, CallingRole.BRANCH_MANAGER -> {
                item {
                    CounselorDeskCard(
                        actorId = state.actorId,
                        branchId = state.actorBranchId,
                        presence = state.counselorPresence,
                        notes = counselorNotes,
                        followUpTask = followUpTask,
                        followUpDay = followUpDay,
                        latestCallId = state.callHistory.firstOrNull()?.callId ?: "manual-log",
                        onPresenceChange = viewModel::setCounselorPresence,
                        onNotesChange = { counselorNotes = it },
                        onTaskChange = { followUpTask = it },
                        onDayChange = { followUpDay = it },
                        onSaveNotes = {
                            viewModel.saveCounselorNotes(
                                callId = state.callHistory.firstOrNull()?.callId ?: "manual-log",
                                studentId = studentId,
                                branchId = state.actorBranchId,
                                notes = counselorNotes,
                                followUpTaskTitle = followUpTask.takeIf { it.isNotBlank() },
                                followUpDayOffset = followUpDay
                            )
                            counselorNotes = ""
                            followUpTask = ""
                        }
                    )
                }
            }

            CallingRole.SUPER_ADMIN, CallingRole.OWNER -> {
                item {
                    AdminGovernanceAndPoolCard(
                        state = state,
                        onSwitchOwner = { isOwner ->
                            viewModel.selectRole(if (isOwner) CallingRole.OWNER else CallingRole.SUPER_ADMIN)
                        },
                        onUpdatePolicy = viewModel::updateGovernancePolicy
                    )
                }
            }
        }

        // Call History & Feedback
        if (state.callHistory.isNotEmpty()) {
            item {
                Text("Call History & Post-Call Feedback", style = MaterialTheme.typography.titleMedium)
            }
            items(state.callHistory.take(10), key = { it.callId }) { rec ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("${rec.counselorName} • ${rec.callType}", style = MaterialTheme.typography.titleSmall)
                            StatusPill(label = rec.status, toneColor = statusToneColor(rec.status))
                        }
                        Text(
                            text = "${rec.studentId} • ${rec.branchId} • ${rec.durationSeconds}s • ${formatTimestamp(rec.startedAt)}",
                            style = MonoLabelStyle,
                            color = CyanElectric
                        )
                        if (rec.rating == null && state.activeRole == CallingRole.STUDENT) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = feedbackNote,
                                    onValueChange = { feedbackNote = it },
                                    label = { Text("Feedback ($feedbackRating★)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = {
                                        viewModel.submitFeedback(rec.callId, feedbackRating, feedbackNote)
                                        feedbackNote = ""
                                    },
                                    modifier = Modifier.height(48.dp)
                                ) { Text("Rate") }
                            }
                        }
                    }
                }
            }
        }

        if (state.timelineEvents.isNotEmpty()) {
            item {
                Text("CRM Communication Timeline", style = MaterialTheme.typography.titleMedium)
            }
            items(state.timelineEvents.take(10), key = { it.id }) { evt ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp)
                    ) {
                        Text("${evt.eventType} • ${evt.studentId}", style = MonoBodyStyle, color = CyanElectric)
                        Text(evt.summary, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "${evt.actorRole} • ${evt.branchId} • ${formatTimestamp(evt.createdAt)}",
                            style = MonoLabelStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StudentCallPortalCard(
    studentId: String,
    studentName: String,
    branchId: String,
    isDhakaOpen: Boolean,
    hasMic: Boolean,
    hasCamera: Boolean,
    urgentHotline: String?,
    counselors: List<com.example.gateway.calling.domain.CounselorDirectoryItem>,
    onStudentIdChange: (String) -> Unit,
    onStudentNameChange: (String) -> Unit,
    onBranchChange: (String) -> Unit,
    onRefreshCounselors: () -> Unit,
    onCallCounselor: (String?, CallType) -> Unit
) {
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
                Text("Call ALO Counselor", style = MaterialTheme.typography.titleMedium)
                StatusPill(
                    label = if (isDhakaOpen) "DHAKA OPEN" else "AFTER HOURS",
                    toneColor = if (isDhakaOpen) EmeraldSignal else AmberTelemetry
                )
            }
            Text(
                text = "Hours: Sat-Thu 10:00-18:00 Asia/Dhaka (Fri closed). 24/7 Urgent Line: ${urgentHotline ?: "Available after server sync"}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = studentId,
                onValueChange = onStudentIdChange,
                label = { Text("Verified Student ID (AE-YYYYNNNN)") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("student_id_input")
            )
            OutlinedTextField(
                value = studentName,
                onValueChange = onStudentNameChange,
                label = { Text("Student Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("DHK-MAIN", "CTG-BR", "SYL-BR").forEach { br ->
                    FilterChip(
                        selected = branchId == br,
                        onClick = { onBranchChange(br) },
                        label = { Text(br) }
                    )
                }
            }

            OutlinedButton(
                onClick = onRefreshCounselors,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("refresh_counselors_button")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text("Check Live Counselor Availability")
            }

            if (counselors.isNotEmpty()) {
                counselors.take(4).forEach { c ->
                    Text(
                        text = "• ${c.displayName} (${c.branchName}) — ${c.presence.label}",
                        style = MonoLabelStyle,
                        color = CyanElectric
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { onCallCounselor(counselors.firstOrNull()?.counselorId, CallType.VOICE) },
                    enabled = hasMic,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("start_voice_call_button")
                ) {
                    Icon(Icons.Default.Call, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Voice Call")
                }
                Button(
                    onClick = { onCallCounselor(counselors.firstOrNull()?.counselorId, CallType.VIDEO) },
                    enabled = hasMic && hasCamera,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("start_video_call_button")
                ) {
                    Icon(Icons.Default.Videocam, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Video Call")
                }
            }
        }
    }
}

@Composable
private fun CounselorDeskCard(
    actorId: String,
    branchId: String,
    presence: CounselorPresence,
    notes: String,
    followUpTask: String,
    followUpDay: Int,
    latestCallId: String,
    onPresenceChange: (CounselorPresence) -> Unit,
    onNotesChange: (String) -> Unit,
    onTaskChange: (String) -> Unit,
    onDayChange: (Int) -> Unit,
    onSaveNotes: () -> Unit
) {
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
                Column {
                    Text("Counselor Desk • $actorId", style = MaterialTheme.typography.titleMedium)
                    Text("Authorized Branch Lock: $branchId", style = MonoLabelStyle, color = CyanElectric)
                }
                StatusPill(label = presence.label, toneColor = if (presence.isRoutable) EmeraldSignal else AmberTelemetry)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    CounselorPresence.AVAILABLE,
                    CounselorPresence.BUSY,
                    CounselorPresence.AWAY,
                    CounselorPresence.BREAK,
                    CounselorPresence.DO_NOT_DISTURB,
                    CounselorPresence.OFFLINE
                ).forEach { st ->
                    FilterChip(
                        selected = presence == st,
                        onClick = { onPresenceChange(st) },
                        label = { Text(st.label) }
                    )
                }
            }

            Text("Post-Call CRM Notes & Automated Follow-Up ($latestCallId)", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = notes,
                onValueChange = onNotesChange,
                label = { Text("Consultation summary & passport/document checklist") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = followUpTask,
                onValueChange = onTaskChange,
                label = { Text("Follow-up task title") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AloCallingEngine.FOLLOW_UP_DAY_OFFSETS.forEach { d ->
                    FilterChip(
                        selected = followUpDay == d,
                        onClick = { onDayChange(d) },
                        label = { Text("Day $d") }
                    )
                }
            }
            Button(
                onClick = onSaveNotes,
                enabled = notes.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Save Timeline Entry & Follow-Up")
            }
        }
    }
}

@Composable
private fun AdminGovernanceAndPoolCard(
    state: CallingScreenUiState,
    onSwitchOwner: (Boolean) -> Unit,
    onUpdatePolicy: (com.example.gateway.calling.domain.CallGovernancePolicy) -> Unit
) {
    val policy = state.governancePolicy
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                    Text("Chairman / OWNER Elevation", style = MaterialTheme.typography.titleMedium)
                    Switch(
                        checked = state.activeRole == CallingRole.OWNER,
                        onCheckedChange = onSwitchOwner
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Calling Enabled (App-to-App WebRTC)", modifier = Modifier.weight(1f))
                    Switch(
                        checked = policy.callingEnabled,
                        onCheckedChange = { onUpdatePolicy(policy.copy(callingEnabled = it)) }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Allow Video Calls", modifier = Modifier.weight(1f))
                    Switch(
                        checked = policy.allowVideoCalls,
                        onCheckedChange = { onUpdatePolicy(policy.copy(allowVideoCalls = it)) }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Call Recording Enabled (OWNER Lock)", modifier = Modifier.weight(1f))
                    Switch(
                        checked = policy.recordingEnabled,
                        onCheckedChange = { onUpdatePolicy(policy.copy(recordingEnabled = it)) }
                    )
                }
            }
        }

        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("WhatsApp Pool & SLA Rules", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Main: ${state.governancePolicy.mainWhatsAppE164 ?: "Server-configured"} • Urgent Line: ${state.governancePolicy.urgentHotlineE164 ?: "Server-configured"} • Pool Lines Loaded: ${state.whatsAppPool.size}",
                    style = MonoLabelStyle,
                    color = CyanElectric
                )
                Text(
                    text = "SLA Ladder: 30m -> Branch Manager -> +20m -> CEO/Super Admin -> +10m -> Global Alarm. AI replies never clear human SLA.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
