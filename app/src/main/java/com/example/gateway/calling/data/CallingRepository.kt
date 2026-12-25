package com.example.gateway.calling.data

import com.example.gateway.calling.domain.ActiveCallUiState
import com.example.gateway.calling.domain.AloCallingEngine
import com.example.gateway.calling.domain.AudioOutputRoute
import com.example.gateway.calling.domain.CallGovernancePolicy
import com.example.gateway.calling.domain.CallSessionState
import com.example.gateway.calling.domain.CallType
import com.example.gateway.calling.domain.CallingRole
import com.example.gateway.calling.domain.CounselorDirectoryItem
import com.example.gateway.calling.domain.CounselorPresence
import com.example.gateway.calling.domain.RoutingDecision
import com.example.gateway.calling.domain.StudentCallContext
import com.example.gateway.calling.domain.TurnIceServerConfig
import com.example.gateway.calling.remote.CallActionRequest
import com.example.gateway.calling.remote.CallFeedbackRequest
import com.example.gateway.calling.remote.InitiateCallRequest
import com.example.gateway.calling.remote.PresenceUpdateRequest
import com.example.gateway.calling.remote.SignalingSignalFrame
import com.example.gateway.calling.webrtc.AloAudioRouter
import com.example.gateway.calling.webrtc.AloSignalingSocketClient
import com.example.gateway.calling.webrtc.AloWebRtcClient
import com.example.gateway.calling.webrtc.WebRtcCallbacks
import com.example.gateway.data.local.AloGatewayDatabase
import com.example.gateway.data.local.AuditLogEntity
import com.example.gateway.data.local.AuditSeverity
import com.example.gateway.data.remote.AloNetworkClient
import com.example.gateway.data.repository.OperationOutcome
import com.example.gateway.security.GatewayPreferencesStore
import com.example.gateway.security.KeystoreCryptoManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack
import java.security.SecureRandom
import java.util.UUID

class CallingRepository(
    val database: AloGatewayDatabase,
    private val networkClient: AloNetworkClient,
    private val prefsStore: GatewayPreferencesStore,
    private val crypto: KeystoreCryptoManager,
    val webRtcClient: AloWebRtcClient,
    val signalingClient: AloSignalingSocketClient,
    val audioRouter: AloAudioRouter
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val seenInviteIds = mutableSetOf<String>()
    private var statsJob: Job? = null
    private var lastOfferSdp: String? = null

    val boundProjectsFlow: Flow<List<BoundProjectEntity>> = database.boundProjectDao().observeProjects()
    val callHistoryFlow: Flow<List<CallRecordEntity>> = database.callDao().observeRecentCalls()
    val callbacksFlow: Flow<List<CallCallbackEntity>> = database.callDao().observeCallbacks()
    val timelineEventsFlow: Flow<List<CallTimelineEventEntity>> = database.callDao().observeTimelineEvents()

    private val _activeCall = MutableStateFlow(ActiveCallUiState())
    val activeCall: StateFlow<ActiveCallUiState> = _activeCall.asStateFlow()

    private val _counselors = MutableStateFlow<List<CounselorDirectoryItem>>(emptyList())
    val counselors: StateFlow<List<CounselorDirectoryItem>> = _counselors.asStateFlow()

    private val _counselorPresence = MutableStateFlow(CounselorPresence.AVAILABLE)
    val counselorPresence: StateFlow<CounselorPresence> = _counselorPresence.asStateFlow()

    private val _governancePolicy = MutableStateFlow(CallGovernancePolicy())
    val governancePolicy: StateFlow<CallGovernancePolicy> = _governancePolicy.asStateFlow()

    val localVideoTrackFlow = webRtcClient.localVideoTrackFlow
    val remoteVideoTrackFlow = webRtcClient.remoteVideoTrackFlow

    init {
        scope.launch {
            signalingClient.connected.collect { connected ->
                _activeCall.update { it.copy(signalingConnected = connected) }
            }
        }
        scope.launch {
            webRtcClient.qualityFlow.collect { quality ->
                _activeCall.update { it.copy(quality = quality) }
            }
        }
        scope.launch {
            signalingClient.incomingFrames.collect { frame ->
                handleIncomingSignalFrame(frame)
            }
        }
    }

    // --- Private Multi-Project httpSMS-Style Binding (Zero Public Exposure) ---

    suspend fun bindInternalProject(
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
    ): OperationOutcome<Pair<BoundProjectEntity, String>> {
        if (name.isBlank()) {
            return OperationOutcome.Failure("Project name is required.")
        }
        // The UI toggle can only widen acceptance in debug builds; production
        // project/webhook URLs carrying credentials must be HTTPS regardless.
        val lanHttpAllowed = allowPrivateLanHttp && com.example.BuildConfig.DEBUG
        if (!AloCallingEngine.isAllowedProjectUrl(baseUrl, lanHttpAllowed)) {
            return OperationOutcome.Failure("Project URL must use HTTPS (RFC1918 LAN HTTP is a debug-build-only allowance).")
        }
        if (webhookUrl.isNotBlank() && !AloCallingEngine.isAllowedProjectUrl(webhookUrl, lanHttpAllowed)) {
            return OperationOutcome.Failure("Webhook URL must use HTTPS (RFC1918 LAN HTTP is a debug-build-only allowance).")
        }

        val rawKey = generateProjectKey()
        val id = "prj-${productCode.lowercase().replace('_', '-')}-${UUID.randomUUID().toString().take(6)}"
        val entity = BoundProjectEntity(
            id = id,
            name = name.trim(),
            productCode = productCode.trim().uppercase(),
            baseUrl = baseUrl.trim().trimEnd('/'),
            webhookUrl = webhookUrl.trim(),
            encryptedApiKey = crypto.encrypt(rawKey),
            keyPrefix = crypto.maskCredential(rawKey),
            assignedSimSubscriptionId = assignedSimSubId,
            senderPhoneLabel = senderPhoneLabel.trim(),
            senderEmailAddress = senderEmailAddress.trim(),
            smtpHostLabel = smtpHostLabel.trim(),
            allowedChannelsCsv = allowedChannelsCsv.ifBlank { "SMS,EMAIL,OTP,CALLING,WEBHOOK" },
            branchScope = branchScope.trim().ifBlank { "ALL" },
            isActive = true,
            isPrivateLocked = true
        )
        database.boundProjectDao().upsert(entity)
        database.auditLogDao().insert(
            AuditLogEntity(
                category = "PRIVATE_PROJECT",
                severity = AuditSeverity.INFO.name,
                title = "Internal project bound: ${entity.name}",
                detail = "Scoped key ${entity.keyPrefix} created (private lock active, zero public signup)."
            )
        )
        return OperationOutcome.Success(entity to rawKey, "Private connector created for ${entity.name}.")
    }

    suspend fun rotateProjectApiKey(projectId: String): OperationOutcome<String> {
        val existing = database.boundProjectDao().getById(projectId)
            ?: return OperationOutcome.Failure("Project not found.")
        val newKey = generateProjectKey()
        database.boundProjectDao().upsert(
            existing.copy(
                encryptedApiKey = crypto.encrypt(newKey),
                keyPrefix = crypto.maskCredential(newKey)
            )
        )
        database.auditLogDao().insert(
            AuditLogEntity(
                category = "PRIVATE_PROJECT",
                severity = AuditSeverity.INFO.name,
                title = "Project API key rotated",
                detail = "${existing.name} rotated to ${crypto.maskCredential(newKey)}"
            )
        )
        return OperationOutcome.Success(newKey, "New private project key generated.")
    }

    suspend fun decryptProjectApiKey(projectId: String): String? {
        val existing = database.boundProjectDao().getById(projectId) ?: return null
        return crypto.decrypt(existing.encryptedApiKey).takeIf { it.isNotBlank() }
    }

    suspend fun toggleProjectActive(projectId: String, active: Boolean) {
        database.boundProjectDao().setActive(projectId, active)
    }

    suspend fun deleteProject(projectId: String) {
        database.boundProjectDao().delete(projectId)
    }

    private fun generateProjectKey(): String {
        val bytes = ByteArray(20).also { SecureRandom().nextBytes(it) }
        return "alo_prj_" + bytes.joinToString("") { "%02x".format(it) }
    }

    // --- Counselor Availability & Presence ---

    suspend fun fetchAvailableCounselors(
        actorRole: CallingRole,
        branchId: String
    ): OperationOutcome<List<CounselorDirectoryItem>> {
        val config = prefsStore.configFlow.first()
        val token = prefsStore.getDecryptedPublicApiKey().ifBlank { prefsStore.getDecryptedDeviceToken() }
        if (token.isBlank()) {
            return OperationOutcome.Failure("Configure an ALO API Key or Device Token to query live counselor presence from ${config.serverBaseUrl}.")
        }
        return runCatching {
            val res = networkClient.callingApiFor(prefsStore.configFlow.first().serverBaseUrl).getAvailableCounselors(
                bearerToken = "Bearer $token",
                actorRole = actorRole.name,
                branchId = branchId,
                requestId = UUID.randomUUID().toString()
            )
            val body = res.body()
            if (res.isSuccessful && body != null && body.ok) {
                val mapped = body.counselors.map { dto ->
                    CounselorDirectoryItem(
                        counselorId = dto.counselorId,
                        displayName = dto.displayName,
                        branchId = dto.branchId,
                        branchName = dto.branchName,
                        role = runCatching { CallingRole.valueOf(dto.role) }.getOrDefault(CallingRole.COUNSELOR),
                        presence = runCatching { CounselorPresence.valueOf(dto.presence) }.getOrDefault(CounselorPresence.OFFLINE),
                        supportsVoice = dto.supportsVoice,
                        supportsVideo = dto.supportsVideo,
                        workingHoursLabel = dto.workingHoursLabel,
                        activeQueueCount = dto.activeQueueCount,
                        isCentralOverflow = dto.isCentralOverflow
                    )
                }
                _counselors.value = mapped
                val validatedHotline = AloCallingEngine.validateServerPhoneE164(body.urgentHotline)
                val validatedMainWhatsApp = AloCallingEngine.validateServerPhoneE164(body.mainWhatsApp)
                _governancePolicy.update {
                    it.copy(
                        urgentHotlineE164 = validatedHotline,
                        mainWhatsAppE164 = validatedMainWhatsApp
                    )
                }
                OperationOutcome.Success(mapped, "Loaded ${mapped.size} live counselor(s) from server.")
            } else {
                OperationOutcome.Failure(body?.message ?: "Backend returned HTTP ${res.code()} for /api/calls/counselors/availability", res.code())
            }
        }.getOrElse { ex ->
            OperationOutcome.Failure("Calling backend unreachable at ${config.serverBaseUrl}: ${ex.message}")
        }
    }

    suspend fun updateCounselorPresence(
        counselorId: String,
        branchId: String,
        presence: CounselorPresence
    ): OperationOutcome<CounselorPresence> {
        _counselorPresence.value = presence
        val config = prefsStore.configFlow.first()
        val token = prefsStore.getDecryptedPublicApiKey().ifBlank { prefsStore.getDecryptedDeviceToken() }
        if (token.isBlank()) {
            return OperationOutcome.Failure("Local presence set to ${presence.label}; configure API token to sync with server.")
        }
        return runCatching {
            val res = networkClient.callingApiFor(prefsStore.configFlow.first().serverBaseUrl).updateCounselorPresence(
                bearerToken = "Bearer $token",
                requestId = UUID.randomUUID().toString(),
                body = PresenceUpdateRequest(counselorId = counselorId, branchId = branchId, presence = presence.name)
            )
            if (res.isSuccessful) {
                OperationOutcome.Success(presence, "Presence synced: ${presence.label}")
            } else {
                OperationOutcome.Failure("Presence updated locally; server returned HTTP ${res.code()}", res.code())
            }
        }.getOrElse { ex ->
            OperationOutcome.Failure("Presence updated locally; server sync error: ${ex.message}")
        }
    }

    // --- Live WebRTC Call Lifecycle ---

    suspend fun initiateStudentCall(
        student: StudentCallContext,
        preferredCounselorId: String?,
        callType: CallType,
        hasMicPermission: Boolean,
        hasCameraPermission: Boolean
    ): OperationOutcome<String> {
        if (!AloCallingEngine.isValidStudentId(student.studentId)) {
            return OperationOutcome.Failure("Verified Student ID (format AE-YYYYNNNN) is required.")
        }
        if (!hasMicPermission) {
            return OperationOutcome.Failure("Microphone permission is required for WebRTC voice/video calls. Use Callback or Text Chat below.")
        }
        val effectiveCallType = if (callType == CallType.VIDEO && !hasCameraPermission) CallType.VOICE else callType

        val policy = _governancePolicy.value
        val routing = AloCallingEngine.routeStudentCall(
            student = student,
            callType = effectiveCallType,
            counselors = _counselors.value,
            policy = policy,
            nowMillis = System.currentTimeMillis()
        )
        if (routing is RoutingDecision.Blocked) {
            return OperationOutcome.Failure(routing.reason)
        }

        val config = prefsStore.configFlow.first()
        val token = prefsStore.getDecryptedPublicApiKey().ifBlank { prefsStore.getDecryptedDeviceToken() }
        if (token.isBlank()) {
            return OperationOutcome.Failure("Signaling requires an ALO API Key or Device Token configured in Security/Projects.")
        }

        val pendingCallId = "call-${UUID.randomUUID().toString().take(12)}"
        _activeCall.value = ActiveCallUiState(
            callId = pendingCallId,
            sessionState = CallSessionState.DIALING,
            callType = effectiveCallType,
            isOutgoing = true,
            peerName = (routing as? RoutingDecision.Routed)?.counselor?.displayName ?: "ALO Counselor Queue",
            peerSubtitle = "${student.branchId} • ${effectiveCallType.label}",
            studentId = student.studentId,
            branchId = student.branchId,
            isCameraEnabled = effectiveCallType == CallType.VIDEO && hasCameraPermission,
            audioRoute = if (effectiveCallType == CallType.VIDEO) AudioOutputRoute.SPEAKER else AudioOutputRoute.EARPIECE,
            availableAudioRoutes = audioRouter.availableRoutes(),
            startedAtMillis = System.currentTimeMillis(),
            hasMicPermission = hasMicPermission,
            hasCameraPermission = hasCameraPermission,
            statusBanner = if (callType == CallType.VIDEO && !hasCameraPermission) {
                "Camera permission denied — automatically stepped down to Voice Call."
            } else {
                "Contacting ALO signaling endpoint..."
            }
        )

        return runCatching {
            val res = networkClient.callingApiFor(prefsStore.configFlow.first().serverBaseUrl).initiateCall(
                bearerToken = "Bearer $token",
                requestId = UUID.randomUUID().toString(),
                body = InitiateCallRequest(
                    studentId = student.studentId,
                    studentName = student.studentName,
                    branchId = student.branchId,
                    preferredCounselorId = preferredCounselorId ?: (routing as? RoutingDecision.Routed)?.counselor?.counselorId,
                    callType = effectiveCallType.apiValue,
                    idempotencyKey = pendingCallId
                )
            )
            val body = res.body()
            if (res.isSuccessful && body != null && body.ok && !body.callId.isNullOrBlank()) {
                val resolvedCallId = body.callId
                val iceConfigs = body.iceServers.map {
                    TurnIceServerConfig(it.urls, it.username, it.credential, it.expiresAtEpochSec)
                }.ifEmpty {
                    listOf(TurnIceServerConfig(listOf("stun:stun.l.google.com:19302")))
                }
                val validTurnCount = iceConfigs.count {
                    AloCallingEngine.hasValidTurnCredentials(it, System.currentTimeMillis() / 1000L) &&
                        it.urls.any { u -> u.startsWith("turn", ignoreCase = true) }
                }

                body.signalingWsUrl?.let { wsUrl ->
                    signalingClient.connect(
                        wssUrl = wsUrl,
                        bearerToken = body.callToken ?: token,
                        actorId = student.studentId,
                        actorRole = CallingRole.STUDENT.name,
                        branchId = student.branchId
                    )
                }

                startWebRtcAndOffer(
                    callId = resolvedCallId,
                    iceConfigs = iceConfigs,
                    enableVideo = effectiveCallType == CallType.VIDEO && hasCameraPermission,
                    hasMicPermission = hasMicPermission,
                    hasCameraPermission = hasCameraPermission,
                    actorId = student.studentId
                )

                _activeCall.update {
                    it.copy(
                        callId = resolvedCallId,
                        sessionState = CallSessionState.RINGING_OUTGOING,
                        peerName = body.assignedCounselorName ?: it.peerName,
                        usingRemoteIceServers = validTurnCount > 0,
                        statusBanner = "Ringing counselor via encrypted DTLS-SRTP..."
                    )
                }
                persistCallRecord(
                    callId = resolvedCallId,
                    student = student,
                    counselorId = body.assignedCounselorId ?: "queue",
                    counselorName = body.assignedCounselorName ?: "ALO Counselor",
                    callType = effectiveCallType,
                    direction = "OUTBOUND",
                    status = CallSessionState.RINGING_OUTGOING.name
                )
                OperationOutcome.Success(resolvedCallId, "Call ringing counselor.")
            } else {
                val err = body?.error ?: body?.message ?: "Backend returned HTTP ${res.code()} for POST /api/calls"
                _activeCall.update { it.copy(sessionState = CallSessionState.FAILED, statusBanner = err) }
                OperationOutcome.Failure(err, res.code())
            }
        }.getOrElse { ex ->
            val msg = "Signaling backend unavailable at ${config.serverBaseUrl}: ${ex.message}"
            _activeCall.update { it.copy(sessionState = CallSessionState.FAILED, statusBanner = msg) }
            OperationOutcome.Failure(msg)
        }
    }

    private fun startWebRtcAndOffer(
        callId: String,
        iceConfigs: List<TurnIceServerConfig>,
        enableVideo: Boolean,
        hasMicPermission: Boolean,
        hasCameraPermission: Boolean,
        actorId: String
    ) {
        audioRouter.acquireCallAudio(preferSpeaker = enableVideo)
        val callbacks = createCallbacks(callId, actorId)
        webRtcClient.startPeerSession(iceConfigs, enableVideo, hasMicPermission, hasCameraPermission, callbacks)
        webRtcClient.createOffer(callbacks, iceRestart = false)
        startStatsPolling()
    }

    private fun createCallbacks(callId: String, actorId: String): WebRtcCallbacks = object : WebRtcCallbacks {
        override fun onLocalSdpCreated(sdp: SessionDescription) {
            if (sdp.type == SessionDescription.Type.OFFER) {
                lastOfferSdp = sdp.description
            }
            signalingClient.sendFrame(
                SignalingSignalFrame(
                    type = if (sdp.type == SessionDescription.Type.OFFER) "call.offer" else "call.answer",
                    callId = callId,
                    fromUserId = actorId,
                    sdp = sdp.description
                )
            )
        }

        override fun onIceCandidateGenerated(candidate: IceCandidate) {
            signalingClient.sendFrame(
                SignalingSignalFrame(
                    type = "call.ice",
                    callId = callId,
                    fromUserId = actorId,
                    candidate = candidate.sdp,
                    sdpMid = candidate.sdpMid,
                    sdpMLineIndex = candidate.sdpMLineIndex
                )
            )
        }

        override fun onPeerConnectionStateChanged(newState: PeerConnection.PeerConnectionState) {
            when (newState) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    val now = System.currentTimeMillis()
                    _activeCall.update {
                        it.copy(
                            sessionState = CallSessionState.CONNECTED,
                            connectedAtMillis = if (it.connectedAtMillis == 0L) now else it.connectedAtMillis,
                            statusBanner = "Connected (DTLS-SRTP)"
                        )
                    }
                }
                PeerConnection.PeerConnectionState.DISCONNECTED -> {
                    _activeCall.update {
                        it.copy(
                            sessionState = CallSessionState.RECONNECTING,
                            statusBanner = "Network interruption — restarting ICE..."
                        )
                    }
                    webRtcClient.createOffer(this, iceRestart = true)
                }
                PeerConnection.PeerConnectionState.FAILED -> {
                    _activeCall.update {
                        it.copy(
                            sessionState = CallSessionState.FAILED,
                            statusBanner = "WebRTC media connection failed (check TURN/network)."
                        )
                    }
                }
                PeerConnection.PeerConnectionState.CLOSED -> {
                    _activeCall.update { it.copy(sessionState = CallSessionState.ENDED) }
                }
                else -> Unit
            }
        }

        override fun onRemoteVideoTrackReceived(track: VideoTrack?) = Unit

        override fun onError(message: String) {
            _activeCall.update { it.copy(statusBanner = message) }
        }
    }

    private suspend fun handleIncomingSignalFrame(frame: SignalingSignalFrame) {
        val current = _activeCall.value
        val callId = frame.callId ?: return
        when (frame.type) {
            "call.invite" -> {
                val createdAt = frame.createdAtMillis ?: System.currentTimeMillis()
                val valid = AloCallingEngine.isInviteValid(
                    callId = callId,
                    inviteCreatedAtMillis = createdAt,
                    expiresAtMillis = frame.expiresAtMillis,
                    nowMillis = System.currentTimeMillis(),
                    ringTimeoutSeconds = _governancePolicy.value.ringTimeoutSeconds,
                    seenCallIds = seenInviteIds
                )
                if (!valid) return
                seenInviteIds += callId
                lastOfferSdp = frame.sdp
                _activeCall.value = ActiveCallUiState(
                    callId = callId,
                    sessionState = CallSessionState.RINGING_INCOMING,
                    callType = if (frame.callType.equals("video", true)) CallType.VIDEO else CallType.VOICE,
                    isOutgoing = false,
                    peerName = frame.fromName ?: "Student",
                    peerSubtitle = "ID: ${frame.studentId ?: "--"} • Branch: ${frame.branchId ?: "--"}",
                    studentId = frame.studentId.orEmpty(),
                    branchId = frame.branchId.orEmpty(),
                    startedAtMillis = System.currentTimeMillis(),
                    statusBanner = "Incoming ALO consultation call"
                )
            }
            "call.answer" -> {
                if (callId == current.callId && !frame.sdp.isNullOrBlank()) {
                    _activeCall.update { it.copy(sessionState = CallSessionState.CONNECTING) }
                    webRtcClient.applyRemoteAnswer(frame.sdp, createCallbacks(callId, current.studentId))
                }
            }
            "call.offer" -> {
                if (callId == current.callId && !frame.sdp.isNullOrBlank()) {
                    lastOfferSdp = frame.sdp
                    webRtcClient.applyRemoteOfferAndCreateAnswer(frame.sdp, createCallbacks(callId, current.studentId))
                }
            }
            "call.ice" -> {
                if (callId == current.callId && !frame.candidate.isNullOrBlank()) {
                    webRtcClient.addRemoteIceCandidate(
                        sdpMid = frame.sdpMid ?: "0",
                        sdpMLineIndex = frame.sdpMLineIndex ?: 0,
                        candidate = frame.candidate
                    )
                }
            }
            "call.end", "call.reject" -> {
                if (callId == current.callId) {
                    finalizeCallLocally(frame.reason ?: "Ended by remote party")
                }
            }
        }
    }

    suspend fun acceptIncomingCall(
        actorId: String,
        actorRole: CallingRole,
        branchId: String,
        hasMicPermission: Boolean,
        hasCameraPermission: Boolean
    ): OperationOutcome<Unit> {
        val current = _activeCall.value
        if (current.callId.isBlank()) return OperationOutcome.Failure("No incoming call to accept.")
        if (!hasMicPermission) return OperationOutcome.Failure("Grant microphone permission before accepting audio/video call.")

        val config = prefsStore.configFlow.first()
        val token = prefsStore.getDecryptedPublicApiKey().ifBlank { prefsStore.getDecryptedDeviceToken() }

        return runCatching {
            val res = networkClient.callingApiFor(prefsStore.configFlow.first().serverBaseUrl).acceptCall(
                callId = current.callId,
                bearerToken = "Bearer $token",
                requestId = UUID.randomUUID().toString(),
                body = CallActionRequest(actorId = actorId, actorRole = actorRole.name, branchId = branchId)
            )
            val body = res.body()
            if (res.isSuccessful && body != null && body.ok) {
                val ice = body.iceServers.map { TurnIceServerConfig(it.urls, it.username, it.credential, it.expiresAtEpochSec) }
                    .ifEmpty { listOf(TurnIceServerConfig(listOf("stun:stun.l.google.com:19302"))) }
                val enableVideo = current.callType == CallType.VIDEO && hasCameraPermission
                audioRouter.acquireCallAudio(preferSpeaker = enableVideo)
                val callbacks = createCallbacks(current.callId, actorId)
                webRtcClient.startPeerSession(ice, enableVideo, hasMicPermission, hasCameraPermission, callbacks)
                lastOfferSdp?.let { offerSdp ->
                    webRtcClient.applyRemoteOfferAndCreateAnswer(offerSdp, callbacks)
                }
                startStatsPolling()
                _activeCall.update {
                    it.copy(
                        sessionState = CallSessionState.CONNECTING,
                        isCameraEnabled = enableVideo,
                        hasMicPermission = hasMicPermission,
                        hasCameraPermission = hasCameraPermission,
                        statusBanner = "Negotiating WebRTC peer connection..."
                    )
                }
                OperationOutcome.Success(Unit, "Call accepted.")
            } else {
                OperationOutcome.Failure(body?.error ?: "HTTP ${res.code()}", res.code())
            }
        }.getOrElse { ex ->
            OperationOutcome.Failure("Failed to accept call: ${ex.message}")
        }
    }

    suspend fun endOrCancelActiveCall(actorId: String, actorRole: CallingRole, reason: String = "ended_by_user") {
        val current = _activeCall.value
        val callId = current.callId
        if (callId.isNotBlank()) {
            signalingClient.sendFrame(
                SignalingSignalFrame(type = "call.end", callId = callId, fromUserId = actorId, reason = reason)
            )
            val token = prefsStore.getDecryptedPublicApiKey().ifBlank { prefsStore.getDecryptedDeviceToken() }
            if (token.isNotBlank()) {
                runCatching {
                    networkClient.callingApiFor(prefsStore.configFlow.first().serverBaseUrl).endCall(
                        callId = callId,
                        bearerToken = "Bearer $token",
                        requestId = UUID.randomUUID().toString(),
                        body = CallActionRequest(actorId = actorId, actorRole = actorRole.name, branchId = current.branchId, reason = reason)
                    )
                }
            }
        }
        finalizeCallLocally(reason)
    }

    suspend fun transferActiveCall(
        actorId: String,
        actorRole: CallingRole,
        actorBranchId: String,
        target: CounselorDirectoryItem
    ): OperationOutcome<Unit> {
        val current = _activeCall.value
        if (current.callId.isBlank()) return OperationOutcome.Failure("No active call to transfer.")
        if (!AloCallingEngine.canTransferCall(actorRole, actorBranchId, target)) {
            return OperationOutcome.Failure("Branch policy blocks transferring to ${target.branchName} (${target.presence.label}).")
        }
        val token = prefsStore.getDecryptedPublicApiKey().ifBlank { prefsStore.getDecryptedDeviceToken() }
        return runCatching {
            val res = networkClient.callingApiFor(prefsStore.configFlow.first().serverBaseUrl).transferCall(
                callId = current.callId,
                bearerToken = "Bearer $token",
                requestId = UUID.randomUUID().toString(),
                body = CallActionRequest(
                    actorId = actorId,
                    actorRole = actorRole.name,
                    branchId = actorBranchId,
                    targetCounselorId = target.counselorId
                )
            )
            if (res.isSuccessful) {
                database.callDao().insertTimelineEvent(
                    CallTimelineEventEntity(
                        id = "evt-${UUID.randomUUID().toString().take(8)}",
                        callId = current.callId,
                        studentId = current.studentId,
                        branchId = current.branchId,
                        actorRole = actorRole.name,
                        eventType = "CALL_TRANSFERRED",
                        summary = "Transferred to ${target.displayName} (${target.branchName})"
                    )
                )
                OperationOutcome.Success(Unit, "Transfer requested to ${target.displayName}.")
            } else {
                OperationOutcome.Failure("Transfer failed: HTTP ${res.code()}", res.code())
            }
        }.getOrElse { ex ->
            OperationOutcome.Failure("Transfer failed: ${ex.message}")
        }
    }

    fun toggleMute() {
        val next = !_activeCall.value.isMuted
        webRtcClient.setMicMuted(next)
        _activeCall.update { it.copy(isMuted = next) }
    }

    fun toggleCamera() {
        val current = _activeCall.value
        if (!current.hasCameraPermission) return
        val next = !current.isCameraEnabled
        webRtcClient.setCameraEnabled(next)
        _activeCall.update { it.copy(isCameraEnabled = next) }
    }

    fun switchCamera() {
        webRtcClient.switchCamera { isFront ->
            _activeCall.update { it.copy(isFrontCamera = isFront) }
        }
    }

    fun toggleHold() {
        val current = _activeCall.value
        val nextHold = !current.isOnHold
        webRtcClient.setHoldState(nextHold, current.isMuted, current.isCameraEnabled)
        _activeCall.update {
            it.copy(
                isOnHold = nextHold,
                sessionState = if (nextHold) CallSessionState.ON_HOLD else CallSessionState.CONNECTED,
                statusBanner = if (nextHold) "Call placed on hold" else "Call resumed"
            )
        }
    }

    fun selectAudioRoute(route: AudioOutputRoute) {
        audioRouter.selectRoute(route)
        _activeCall.update { it.copy(audioRoute = route) }
    }

    fun triggerIceReconnect(actorId: String) {
        val current = _activeCall.value
        if (current.callId.isBlank()) return
        _activeCall.update { it.copy(sessionState = CallSessionState.RECONNECTING, statusBanner = "Manual ICE restart requested...") }
        webRtcClient.createOffer(createCallbacks(current.callId, actorId), iceRestart = true)
    }

    fun dismissActiveCallBanner() {
        _activeCall.update { ActiveCallUiState() }
    }

    suspend fun requestCallback(
        studentId: String,
        studentName: String,
        branchId: String,
        preferredChannel: String,
        preferredWindowDhaka: String,
        note: String
    ): OperationOutcome<CallCallbackEntity> {
        if (!AloCallingEngine.isValidStudentId(studentId)) {
            return OperationOutcome.Failure("Enter a valid Student ID (e.g. AE-20230000).")
        }
        val entity = CallCallbackEntity(
            id = "cb-${UUID.randomUUID().toString().take(8)}",
            studentId = studentId.trim().uppercase(),
            studentName = studentName.trim().ifBlank { "ALO Student" },
            branchId = branchId,
            preferredChannel = preferredChannel,
            preferredWindowDhaka = preferredWindowDhaka,
            note = note.trim()
        )
        database.callDao().upsertCallback(entity)
        database.callDao().insertTimelineEvent(
            CallTimelineEventEntity(
                id = "evt-${UUID.randomUUID().toString().take(8)}",
                callId = entity.id,
                studentId = entity.studentId,
                branchId = branchId,
                actorRole = "STUDENT",
                eventType = "CALLBACK_REQUESTED",
                summary = "Callback ($preferredChannel) requested for $preferredWindowDhaka"
            )
        )
        return OperationOutcome.Success(entity, "Callback scheduled in CRM queue.")
    }

    suspend fun submitStudentFeedback(callId: String, rating: Int, feedback: String): OperationOutcome<Unit> {
        val cleanRating = rating.coerceIn(1, 5)
        database.callDao().updateStudentFeedback(callId, cleanRating, feedback.trim())
        val token = prefsStore.getDecryptedPublicApiKey().ifBlank { prefsStore.getDecryptedDeviceToken() }
        if (token.isNotBlank()) {
            runCatching {
                networkClient.callingApiFor(prefsStore.configFlow.first().serverBaseUrl).submitFeedback(
                    callId = callId,
                    bearerToken = "Bearer $token",
                    requestId = UUID.randomUUID().toString(),
                    body = CallFeedbackRequest(actorId = "student", rating = cleanRating, feedback = feedback.trim())
                )
            }
        }
        return OperationOutcome.Success(Unit, "Post-call feedback recorded.")
    }

    suspend fun saveCounselorNotesAndFollowUp(
        callId: String,
        studentId: String,
        branchId: String,
        notes: String,
        followUpTaskTitle: String?,
        followUpDayOffset: Int?
    ): OperationOutcome<Unit> {
        database.callDao().updateCounselorNotes(callId, notes.trim(), followUpTaskTitle?.trim(), followUpDayOffset)
        database.callDao().insertTimelineEvent(
            CallTimelineEventEntity(
                id = "evt-${UUID.randomUUID().toString().take(8)}",
                callId = callId,
                studentId = studentId,
                branchId = branchId,
                actorRole = "COUNSELOR",
                eventType = "COUNSELOR_NOTES_FOLLOWUP",
                summary = buildString {
                    append("Notes saved")
                    if (!followUpTaskTitle.isNullOrBlank()) {
                        append(" • Task: $followUpTaskTitle")
                    }
                    if (followUpDayOffset != null) {
                        append(" (Day $followUpDayOffset)")
                    }
                }
            )
        )
        return OperationOutcome.Success(Unit, "Counselor notes & Day ${followUpDayOffset ?: "-"} follow-up saved.")
    }

    fun updateGovernancePolicy(actorRole: CallingRole, updated: CallGovernancePolicy): OperationOutcome<CallGovernancePolicy> {
        if (updated.recordingEnabled != _governancePolicy.value.recordingEnabled ||
            updated.privateInternalModeOnly != _governancePolicy.value.privateInternalModeOnly
        ) {
            if (!AloCallingEngine.canModifySensitiveGovernance(actorRole)) {
                return OperationOutcome.Failure("OWNER / Chairman approval is required to alter recording or private network locks.")
            }
        }
        _governancePolicy.value = updated
        return OperationOutcome.Success(updated, "Calling governance policy updated.")
    }

    private suspend fun persistCallRecord(
        callId: String,
        student: StudentCallContext,
        counselorId: String,
        counselorName: String,
        callType: CallType,
        direction: String,
        status: String
    ) {
        database.callDao().upsertCall(
            CallRecordEntity(
                callId = callId,
                studentId = student.studentId,
                studentName = student.studentName,
                counselorId = counselorId,
                counselorName = counselorName,
                branchId = student.branchId,
                callType = callType.name,
                direction = direction,
                status = status
            )
        )
        database.callDao().insertTimelineEvent(
            CallTimelineEventEntity(
                id = "evt-${UUID.randomUUID().toString().take(8)}",
                callId = callId,
                studentId = student.studentId,
                branchId = student.branchId,
                actorRole = "SYSTEM",
                eventType = "CALL_${callType.name}_INITIATED",
                summary = "${callType.label} started with $counselorName ($direction)"
            )
        )
    }

    private fun finalizeCallLocally(reason: String) {
        statsJob?.cancel()
        statsJob = null
        val current = _activeCall.value
        val durationSec = if (current.connectedAtMillis > 0L) {
            ((System.currentTimeMillis() - current.connectedAtMillis) / 1000L).toInt().coerceAtLeast(1)
        } else {
            0
        }
        if (current.callId.isNotBlank()) {
            scope.launch {
                val existing = database.callDao().getCallById(current.callId)
                if (existing != null) {
                    database.callDao().upsertCall(
                        existing.copy(
                            status = if (durationSec > 0) "ENDED" else "MISSED",
                            endedAt = System.currentTimeMillis(),
                            durationSeconds = durationSec,
                            networkQuality = current.quality.quality.name,
                            endedReason = reason
                        )
                    )
                }
            }
        }
        webRtcClient.closeSession()
        signalingClient.disconnect()
        audioRouter.releaseCallAudio()
        _activeCall.update {
            it.copy(
                sessionState = CallSessionState.ENDED,
                statusBanner = reason
            )
        }
    }

    private fun startStatsPolling() {
        statsJob?.cancel()
        statsJob = scope.launch {
            while (isActive) {
                webRtcClient.sampleConnectionQuality()
                delay(3000)
            }
        }
    }
}
