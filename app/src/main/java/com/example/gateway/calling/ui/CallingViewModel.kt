package com.example.gateway.calling.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.gateway.calling.data.BoundProjectEntity
import com.example.gateway.calling.data.CallCallbackEntity
import com.example.gateway.calling.data.CallRecordEntity
import com.example.gateway.calling.data.CallTimelineEventEntity
import com.example.gateway.calling.data.CallingRepository
import com.example.gateway.calling.domain.ActiveCallUiState
import com.example.gateway.calling.domain.AloCallingEngine
import com.example.gateway.calling.domain.AudioOutputRoute
import com.example.gateway.calling.domain.CallGovernancePolicy
import com.example.gateway.calling.domain.CallType
import com.example.gateway.calling.domain.CallingRole
import com.example.gateway.calling.domain.CounselorDirectoryItem
import com.example.gateway.calling.domain.CounselorPresence
import com.example.gateway.calling.domain.StudentCallContext
import com.example.gateway.calling.domain.WhatsAppPoolNumber
import com.example.gateway.data.repository.OperationOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.webrtc.EglBase
import org.webrtc.VideoTrack

data class CallingScreenUiState(
    val activeRole: CallingRole = CallingRole.STUDENT,
    val actorId: String = "AE-20260001",
    val actorBranchId: String = "DHK-MAIN",
    val activeCall: ActiveCallUiState = ActiveCallUiState(),
    val counselors: List<CounselorDirectoryItem> = emptyList(),
    val counselorPresence: CounselorPresence = CounselorPresence.AVAILABLE,
    val governancePolicy: CallGovernancePolicy = CallGovernancePolicy(),
    val callHistory: List<CallRecordEntity> = emptyList(),
    val callbacks: List<CallCallbackEntity> = emptyList(),
    val timelineEvents: List<CallTimelineEventEntity> = emptyList(),
    val boundProjects: List<BoundProjectEntity> = emptyList(),
    val revealedProjectKeys: Map<String, String> = emptyMap(),
    val whatsAppPool: List<WhatsAppPoolNumber> = AloCallingEngine.defaultWhatsAppPool(),
    val isDhakaOfficeOpen: Boolean = AloCallingEngine.isWithinDhakaWorkingHours(System.currentTimeMillis()),
    val isBusy: Boolean = false,
    val bannerMessage: String? = null,
    val bannerIsError: Boolean = false
)

private data class CallRecordsBundle(
    val history: List<CallRecordEntity>,
    val callbacks: List<CallCallbackEntity>,
    val timeline: List<CallTimelineEventEntity>,
    val projects: List<BoundProjectEntity>,
    val revealedKeys: Map<String, String>
)

private data class CallControlBundle(
    val activeRole: CallingRole,
    val actorId: String,
    val actorBranchId: String,
    val isBusy: Boolean,
    val banner: Pair<String, Boolean>?
)

class CallingViewModel(
    private val callingRepo: CallingRepository
) : ViewModel() {

    private val roleFlow = MutableStateFlow(CallingRole.STUDENT)
    private val actorIdFlow = MutableStateFlow("AE-20260001")
    private val branchIdFlow = MutableStateFlow("DHK-MAIN")
    private val busyFlow = MutableStateFlow(false)
    private val bannerFlow = MutableStateFlow<Pair<String, Boolean>?>(null)
    private val revealedKeysFlow = MutableStateFlow<Map<String, String>>(emptyMap())

    val localVideoTrackFlow: StateFlow<VideoTrack?> = callingRepo.localVideoTrackFlow
    val remoteVideoTrackFlow: StateFlow<VideoTrack?> = callingRepo.remoteVideoTrackFlow

    fun getEglContext(): EglBase.Context? = callingRepo.webRtcClient.getEglContext()

    private val recordsBundleFlow = combine(
        callingRepo.callHistoryFlow,
        callingRepo.callbacksFlow,
        callingRepo.timelineEventsFlow,
        callingRepo.boundProjectsFlow,
        revealedKeysFlow
    ) { history, callbacks, timeline, projects, keys ->
        CallRecordsBundle(history, callbacks, timeline, projects, keys)
    }

    private val controlsBundleFlow = combine(
        roleFlow,
        actorIdFlow,
        branchIdFlow,
        busyFlow,
        bannerFlow
    ) { role, actorId, branchId, busy, banner ->
        CallControlBundle(role, actorId, branchId, busy, banner)
    }

    val uiState: StateFlow<CallingScreenUiState> = combine(
        controlsBundleFlow,
        callingRepo.activeCall,
        callingRepo.counselors,
        combine(callingRepo.counselorPresence, callingRepo.governancePolicy) { p, g -> p to g },
        recordsBundleFlow
    ) { controls, activeCall, counselors, (presence, policy), records ->
        CallingScreenUiState(
            activeRole = controls.activeRole,
            actorId = controls.actorId,
            actorBranchId = controls.actorBranchId,
            activeCall = activeCall,
            counselors = counselors,
            counselorPresence = presence,
            governancePolicy = policy,
            callHistory = records.history,
            callbacks = records.callbacks,
            timelineEvents = records.timeline,
            boundProjects = records.projects,
            revealedProjectKeys = records.revealedKeys,
            isDhakaOfficeOpen = AloCallingEngine.isWithinDhakaWorkingHours(System.currentTimeMillis(), policy),
            isBusy = controls.isBusy,
            bannerMessage = controls.banner?.first,
            bannerIsError = controls.banner?.second ?: false
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = CallingScreenUiState()
    )

    fun dismissBanner() {
        bannerFlow.value = null
    }

    fun selectRole(role: CallingRole) {
        roleFlow.value = role
        actorIdFlow.value = when (role) {
            CallingRole.STUDENT -> "AE-20260001"
            CallingRole.COUNSELOR -> "CNS-DHK-01"
            CallingRole.BRANCH_MANAGER -> "MGR-DHK-01"
            CallingRole.SUPER_ADMIN -> "ADMIN-HQ"
            CallingRole.OWNER -> "OWNER-CHAIRMAN"
        }
    }

    fun updateActorIdentity(actorId: String, branchId: String) {
        actorIdFlow.value = actorId.trim()
        branchIdFlow.value = branchId.trim()
    }

    // --- Private Multi-Project Bindings ---

    fun bindInternalProject(
        name: String,
        productCode: String,
        baseUrl: String,
        webhookUrl: String,
        senderPhoneLabel: String,
        senderEmailAddress: String,
        smtpHostLabel: String,
        assignedSimSubId: Int?,
        branchScope: String,
        allowedChannelsCsv: String,
        allowPrivateLanHttp: Boolean
    ) {
        viewModelScope.launch {
            busyFlow.value = true
            when (
                val res = callingRepo.bindInternalProject(
                    name = name,
                    productCode = productCode,
                    baseUrl = baseUrl,
                    webhookUrl = webhookUrl,
                    senderPhoneLabel = senderPhoneLabel,
                    senderEmailAddress = senderEmailAddress,
                    smtpHostLabel = smtpHostLabel,
                    assignedSimSubId = assignedSimSubId,
                    branchScope = branchScope,
                    allowedChannelsCsv = allowedChannelsCsv,
                    allowPrivateLanHttp = allowPrivateLanHttp
                )
            ) {
                is OperationOutcome.Success -> {
                    revealedKeysFlow.value = revealedKeysFlow.value + (res.data.first.id to res.data.second)
                    setBanner(res.message, false)
                }
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun toggleRevealProjectKey(projectId: String) {
        viewModelScope.launch {
            val current = revealedKeysFlow.value
            if (current.containsKey(projectId)) {
                revealedKeysFlow.value = current - projectId
            } else {
                val decrypted = callingRepo.decryptProjectApiKey(projectId)
                if (decrypted != null) {
                    revealedKeysFlow.value = current + (projectId to decrypted)
                }
            }
        }
    }

    fun rotateProjectKey(projectId: String) {
        viewModelScope.launch {
            when (val res = callingRepo.rotateProjectApiKey(projectId)) {
                is OperationOutcome.Success -> {
                    revealedKeysFlow.value = revealedKeysFlow.value + (projectId to res.data)
                    setBanner(res.message, false)
                }
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
        }
    }

    fun toggleProjectActive(projectId: String, active: Boolean) {
        viewModelScope.launch {
            callingRepo.toggleProjectActive(projectId, active)
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            callingRepo.deleteProject(projectId)
            revealedKeysFlow.value = revealedKeysFlow.value - projectId
            setBanner("Project connector removed.", false)
        }
    }

    // --- Live Calling & Routing Actions ---

    fun refreshCounselors() {
        viewModelScope.launch {
            busyFlow.value = true
            when (val res = callingRepo.fetchAvailableCounselors(roleFlow.value, branchIdFlow.value)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun setCounselorPresence(presence: CounselorPresence) {
        viewModelScope.launch {
            when (val res = callingRepo.updateCounselorPresence(actorIdFlow.value, branchIdFlow.value, presence)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
        }
    }

    fun startStudentCall(
        studentId: String,
        studentName: String,
        branchId: String,
        preferredCounselorId: String?,
        callType: CallType,
        hasMicPermission: Boolean,
        hasCameraPermission: Boolean
    ) {
        viewModelScope.launch {
            busyFlow.value = true
            val student = StudentCallContext(
                studentId = studentId.trim().uppercase(),
                studentName = studentName.trim().ifBlank { "ALO Student" },
                branchId = branchId.trim().ifBlank { "DHK-MAIN" },
                assignedCounselorId = preferredCounselorId,
                leadStatus = "INQUIRY",
                targetCountry = "UK / Australia",
                previousCommsSummary = "Verified Student Portal consultation request"
            )
            when (
                val res = callingRepo.initiateStudentCall(
                    student = student,
                    preferredCounselorId = preferredCounselorId,
                    callType = callType,
                    hasMicPermission = hasMicPermission,
                    hasCameraPermission = hasCameraPermission
                )
            ) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
            busyFlow.value = false
        }
    }

    fun acceptIncomingCall(hasMicPermission: Boolean, hasCameraPermission: Boolean) {
        viewModelScope.launch {
            when (
                val res = callingRepo.acceptIncomingCall(
                    actorId = actorIdFlow.value,
                    actorRole = roleFlow.value,
                    branchId = branchIdFlow.value,
                    hasMicPermission = hasMicPermission,
                    hasCameraPermission = hasCameraPermission
                )
            ) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
        }
    }

    fun endOrCancelActiveCall(reason: String = "ended_by_user") {
        viewModelScope.launch {
            callingRepo.endOrCancelActiveCall(actorIdFlow.value, roleFlow.value, reason)
        }
    }

    fun toggleMute() = callingRepo.toggleMute()
    fun toggleCamera() = callingRepo.toggleCamera()
    fun switchCamera() = callingRepo.switchCamera()
    fun toggleHold() = callingRepo.toggleHold()
    fun selectAudioRoute(route: AudioOutputRoute) = callingRepo.selectAudioRoute(route)
    fun reconnectIce() = callingRepo.triggerIceReconnect(actorIdFlow.value)
    fun dismissActiveCall() = callingRepo.dismissActiveCallBanner()

    fun transferActiveCall(target: CounselorDirectoryItem) {
        viewModelScope.launch {
            when (val res = callingRepo.transferActiveCall(actorIdFlow.value, roleFlow.value, branchIdFlow.value, target)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
        }
    }

    fun requestCallback(
        studentId: String,
        studentName: String,
        branchId: String,
        preferredChannel: String,
        preferredWindowDhaka: String,
        note: String
    ) {
        viewModelScope.launch {
            when (
                val res = callingRepo.requestCallback(
                    studentId = studentId,
                    studentName = studentName,
                    branchId = branchId,
                    preferredChannel = preferredChannel,
                    preferredWindowDhaka = preferredWindowDhaka,
                    note = note
                )
            ) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
        }
    }

    fun submitFeedback(callId: String, rating: Int, feedback: String) {
        viewModelScope.launch {
            when (val res = callingRepo.submitStudentFeedback(callId, rating, feedback)) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
        }
    }

    fun saveCounselorNotes(
        callId: String,
        studentId: String,
        branchId: String,
        notes: String,
        followUpTaskTitle: String?,
        followUpDayOffset: Int?
    ) {
        viewModelScope.launch {
            when (
                val res = callingRepo.saveCounselorNotesAndFollowUp(
                    callId = callId,
                    studentId = studentId,
                    branchId = branchId,
                    notes = notes,
                    followUpTaskTitle = followUpTaskTitle,
                    followUpDayOffset = followUpDayOffset
                )
            ) {
                is OperationOutcome.Success -> setBanner(res.message, false)
                is OperationOutcome.Failure -> setBanner(res.message, true)
            }
        }
    }

    fun updateGovernancePolicy(updated: CallGovernancePolicy) {
        when (val res = callingRepo.updateGovernancePolicy(roleFlow.value, updated)) {
            is OperationOutcome.Success -> setBanner(res.message, false)
            is OperationOutcome.Failure -> setBanner(res.message, true)
        }
    }

    private fun setBanner(message: String, isError: Boolean) {
        bannerFlow.value = message to isError
    }

    class Factory(private val callingRepository: CallingRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return CallingViewModel(callingRepository) as T
        }
    }
}
