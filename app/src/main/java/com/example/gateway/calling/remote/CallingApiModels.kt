package com.example.gateway.calling.remote

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class IceServerDto(
    val urls: List<String> = emptyList(),
    val username: String? = null,
    val credential: String? = null,
    val expiresAtEpochSec: Long? = null
)

@JsonClass(generateAdapter = true)
data class CounselorSummaryDto(
    val counselorId: String,
    val displayName: String,
    val branchId: String,
    val branchName: String,
    val role: String = "COUNSELOR",
    val presence: String = "AVAILABLE",
    val supportsVoice: Boolean = true,
    val supportsVideo: Boolean = true,
    val workingHoursLabel: String = "Sat-Thu 10:00-18:00 Asia/Dhaka",
    val activeQueueCount: Int = 0,
    val isCentralOverflow: Boolean = false
)

@JsonClass(generateAdapter = true)
data class AvailableCounselorsResponse(
    val ok: Boolean = false,
    val counselors: List<CounselorSummaryDto> = emptyList(),
    val estimatedWaitSeconds: Int = 0,
    val urgentHotline: String? = null,
    val mainWhatsApp: String? = null,
    val message: String? = null
)

@JsonClass(generateAdapter = true)
data class InitiateCallRequest(
    val studentId: String,
    val studentName: String,
    val branchId: String,
    val preferredCounselorId: String? = null,
    val callType: String,
    val idempotencyKey: String,
    val sdpOffer: String? = null
)

@JsonClass(generateAdapter = true)
data class InitiateCallResponse(
    val ok: Boolean = false,
    val callId: String? = null,
    val status: String? = null,
    val assignedCounselorId: String? = null,
    val assignedCounselorName: String? = null,
    val signalingWsUrl: String? = null,
    val callToken: String? = null,
    val expiresAtEpochSec: Long? = null,
    val iceServers: List<IceServerDto> = emptyList(),
    val message: String? = null,
    val error: String? = null
)

@JsonClass(generateAdapter = true)
data class CallActionRequest(
    val actorId: String,
    val actorRole: String,
    val branchId: String,
    val sdp: String? = null,
    val reason: String? = null,
    val targetCounselorId: String? = null
)

@JsonClass(generateAdapter = true)
data class CallFeedbackRequest(
    val actorId: String,
    val rating: Int? = null,
    val feedback: String? = null,
    val counselorNotes: String? = null,
    val followUpTaskTitle: String? = null,
    val followUpDayOffset: Int? = null
)

@JsonClass(generateAdapter = true)
data class PresenceUpdateRequest(
    val counselorId: String,
    val branchId: String,
    val presence: String
)

@JsonClass(generateAdapter = true)
data class CallActionResponse(
    val ok: Boolean = false,
    val callId: String? = null,
    val status: String? = null,
    val sdpAnswer: String? = null,
    val iceServers: List<IceServerDto> = emptyList(),
    val message: String? = null,
    val error: String? = null
)

@JsonClass(generateAdapter = true)
data class SignalingSignalFrame(
    val type: String,
    val callId: String? = null,
    val fromUserId: String? = null,
    val fromName: String? = null,
    val studentId: String? = null,
    val branchId: String? = null,
    val callType: String? = null,
    val sdp: String? = null,
    val candidate: String? = null,
    val sdpMid: String? = null,
    val sdpMLineIndex: Int? = null,
    val createdAtMillis: Long? = null,
    val expiresAtMillis: Long? = null,
    val reason: String? = null
)
