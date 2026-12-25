package com.example.gateway.calling.domain

enum class CallingRole(val label: String) {
    STUDENT("Student Portal"),
    COUNSELOR("Counselor Desk"),
    BRANCH_MANAGER("Branch Manager"),
    SUPER_ADMIN("Super Admin"),
    OWNER("Chairman / OWNER")
}

enum class CounselorPresence(val label: String, val isRoutable: Boolean) {
    AVAILABLE("Available", true),
    BUSY("Busy", false),
    RINGING("Ringing", false),
    IN_CALL("In Call", false),
    AWAY("Away", false),
    OFFLINE("Offline", false),
    BREAK("Break", false),
    DO_NOT_DISTURB("Do Not Disturb", false)
}

enum class CallType(val label: String, val apiValue: String) {
    VOICE("Voice Call", "voice"),
    VIDEO("Video Call", "video")
}

enum class CallSessionState(val label: String) {
    IDLE("Idle"),
    DIALING("Dialing"),
    RINGING_OUTGOING("Ringing Counselor"),
    RINGING_INCOMING("Incoming Call"),
    CONNECTING("Negotiating WebRTC"),
    CONNECTED("Connected"),
    ON_HOLD("On Hold"),
    RECONNECTING("Reconnecting ICE"),
    ENDED("Ended"),
    FAILED("Failed")
}

enum class AudioOutputRoute(val label: String) {
    EARPIECE("Earpiece"),
    SPEAKER("Speaker"),
    BLUETOOTH("Bluetooth"),
    WIRED_HEADSET("Wired Headset")
}

enum class NetworkQuality(val label: String) {
    EXCELLENT("Excellent"),
    GOOD("Good"),
    FAIR("Fair"),
    POOR("Poor"),
    UNKNOWN("Checking")
}

enum class SlaStage(val label: String, val escalationTarget: String) {
    NORMAL("Within SLA (<30m)", "Assigned Counselor"),
    MANAGER_ESCALATED("30m Breach -> Branch Manager", "Branch Manager"),
    CEO_ESCALATED("50m Breach -> CEO / Super Admin", "CEO / Super Admin"),
    GLOBAL_ALARM("60m+ Critical -> Global Alarm", "Chairman / COO / Global Desk")
}

enum class PoolNumberRole {
    MAIN_BRAND,
    COO_URGENT_24_7,
    EMPLOYEE_POOL
}

data class WhatsAppPoolNumber(
    val e164: String,
    val localNumber: String,
    val role: PoolNumberRole,
    val label: String,
    val assignedBranchId: String,
    val isConnected: Boolean = true,
    val dailySentCount: Int = 0
)

data class CounselorDirectoryItem(
    val counselorId: String,
    val displayName: String,
    val branchId: String,
    val branchName: String,
    val role: CallingRole,
    val presence: CounselorPresence,
    val supportsVoice: Boolean = true,
    val supportsVideo: Boolean = true,
    val workingHoursLabel: String = "Sat-Thu 10:00-18:00 Asia/Dhaka",
    val activeQueueCount: Int = 0,
    val isCentralOverflow: Boolean = false
)

data class StudentCallContext(
    val studentId: String,
    val studentName: String,
    val branchId: String,
    val assignedCounselorId: String?,
    val leadStatus: String,
    val targetCountry: String,
    val languagePreference: String = "Bangla / English",
    val previousCommsSummary: String
)

data class TurnIceServerConfig(
    val urls: List<String>,
    val username: String? = null,
    val credential: String? = null,
    val expiresAtEpochSec: Long? = null
)

data class CallGovernancePolicy(
    val callingEnabled: Boolean = true,
    val allowVideoCalls: Boolean = true,
    val allowVoiceCalls: Boolean = true,
    val ringTimeoutSeconds: Int = 45,
    val maxQueueWaitSeconds: Int = 180,
    val recordingEnabled: Boolean = false,
    val privateInternalModeOnly: Boolean = true,
    val dhakaOpenHour: Int = 10,
    val dhakaCloseHour: Int = 18,
    val fridayClosed: Boolean = true,
    val requireOwnerApprovalForSensitiveChanges: Boolean = true,
    val urgentHotlineE164: String? = null,
    val mainWhatsAppE164: String? = null
)

data class CallQualitySnapshot(
    val quality: NetworkQuality = NetworkQuality.UNKNOWN,
    val rttMs: Int? = null,
    val packetLossPercent: Double? = null,
    val jitterMs: Int? = null,
    val usingTurnRelay: Boolean = false
)

sealed class RoutingDecision {
    data class Routed(
        val counselor: CounselorDirectoryItem,
        val routeReason: String,
        val estimatedWaitSeconds: Int
    ) : RoutingDecision()

    data class Queued(
        val branchId: String,
        val queuePosition: Int,
        val estimatedWaitSeconds: Int,
        val urgentAfterHours: Boolean,
        val urgentHotlineNumber: String? = null,
        val reason: String
    ) : RoutingDecision()

    data class Blocked(
        val reason: String
    ) : RoutingDecision()
}

data class ActiveCallUiState(
    val callId: String = "",
    val sessionState: CallSessionState = CallSessionState.IDLE,
    val callType: CallType = CallType.VOICE,
    val isOutgoing: Boolean = true,
    val peerName: String = "",
    val peerSubtitle: String = "",
    val studentId: String = "",
    val branchId: String = "",
    val isMuted: Boolean = false,
    val isCameraEnabled: Boolean = false,
    val isFrontCamera: Boolean = true,
    val isOnHold: Boolean = false,
    val audioRoute: AudioOutputRoute = AudioOutputRoute.EARPIECE,
    val availableAudioRoutes: List<AudioOutputRoute> = listOf(AudioOutputRoute.EARPIECE, AudioOutputRoute.SPEAKER),
    val startedAtMillis: Long = 0L,
    val connectedAtMillis: Long = 0L,
    val quality: CallQualitySnapshot = CallQualitySnapshot(),
    val statusBanner: String? = null,
    val hasMicPermission: Boolean = false,
    val hasCameraPermission: Boolean = false,
    val signalingConnected: Boolean = false,
    val usingRemoteIceServers: Boolean = false
)
