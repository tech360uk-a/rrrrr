package com.example.gateway.calling.domain

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

object AloCallingEngine {

    const val ALO_MAIN_WHATSAPP_LOCAL = "01805020100"
    const val ALO_MAIN_WHATSAPP_E164 = "+8801805020100"
    val FOLLOW_UP_DAY_OFFSETS = listOf(3, 7, 14, 21, 25, 30)

    private val DHAKA_ZONE: ZoneId = ZoneId.of("Asia/Dhaka")
    private val STUDENT_ID_REGEX = Regex("^AE-\\d{8}$")
    private val BD_LOCAL_REGEX = Regex("^01[3-9]\\d{8}$")
    private val BD_NO_PLUS_REGEX = Regex("^8801[3-9]\\d{8}$")
    private val E164_REGEX = Regex("^\\+[1-9]\\d{7,14}$")

    /**
     * Validates and normalizes a server-delivered urgent support hotline number.
     * Owner/hotline numbers must never be hardcoded in client source or APK resources.
     */
    fun validateUrgentHotlineE164(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim().replace(Regex("[\\s\\-()]"), "")
        return when {
            BD_LOCAL_REGEX.matches(cleaned) -> "+880${cleaned.substring(1)}"
            BD_NO_PLUS_REGEX.matches(cleaned) -> "+$cleaned"
            E164_REGEX.matches(cleaned) -> cleaned
            else -> null
        }
    }

    /**
     * Validates that calling governance is enabled and carries a properly formatted
     * server-delivered urgent hotline number when required.
     */
    fun isCallingConfigValid(policy: CallGovernancePolicy): Boolean {
        return policy.callingEnabled && validateUrgentHotlineE164(policy.urgentHotlineE164) != null
    }

    /**
     * WhatsApp pool lines must be loaded from authenticated server configuration.
     * Returns an empty list by default so no owner phone numbers are bundled in the APK.
     */
    fun defaultWhatsAppPool(): List<WhatsAppPoolNumber> = emptyList()

    fun selectOutboundPoolNumber(
        pool: List<WhatsAppPoolNumber>,
        branchId: String,
        isUrgentAfterHours: Boolean,
        preferredLocal: String? = null
    ): WhatsAppPoolNumber? {
        if (isUrgentAfterHours) {
            pool.firstOrNull { it.role == PoolNumberRole.COO_URGENT_24_7 && it.isConnected }?.let { return it }
        }
        if (!preferredLocal.isNullOrBlank()) {
            pool.firstOrNull { it.localNumber == preferredLocal && it.isConnected }?.let { return it }
        }
        return pool
            .filter { it.isConnected && it.assignedBranchId == branchId && it.role == PoolNumberRole.EMPLOYEE_POOL }
            .minByOrNull { it.dailySentCount }
            ?: pool.firstOrNull { it.isConnected && it.role == PoolNumberRole.MAIN_BRAND }
            ?: pool.filter { it.isConnected }.minByOrNull { it.dailySentCount }
    }

    fun isValidStudentId(studentId: String): Boolean {
        return STUDENT_ID_REGEX.matches(studentId.trim().uppercase())
    }

    fun isWithinDhakaWorkingHours(
        epochMillis: Long,
        policy: CallGovernancePolicy = CallGovernancePolicy()
    ): Boolean {
        val zdt: ZonedDateTime = Instant.ofEpochMilli(epochMillis).atZone(DHAKA_ZONE)
        if (policy.fridayClosed && zdt.dayOfWeek == DayOfWeek.FRIDAY) {
            return false
        }
        val hour = zdt.hour
        return hour in policy.dhakaOpenHour until policy.dhakaCloseHour
    }

    /**
     * Evaluates human SLA escalation stages (30m -> Branch Manager, +20m -> CEO/Super Admin, +10m -> Global Alarm).
     * AI auto-replies must never clear human SLA until a human responds (`humanResponded == true`).
     */
    fun evaluateHumanSlaStage(
        inboundAtMillis: Long,
        nowMillis: Long,
        humanResponded: Boolean,
        isWithinWorkingHours: Boolean
    ): SlaStage {
        if (humanResponded || !isWithinWorkingHours) return SlaStage.NORMAL
        val elapsedMinutes = ((nowMillis - inboundAtMillis).coerceAtLeast(0L)) / 60_000L
        return when {
            elapsedMinutes >= 60L -> SlaStage.GLOBAL_ALARM
            elapsedMinutes >= 50L -> SlaStage.CEO_ESCALATED
            elapsedMinutes >= 30L -> SlaStage.MANAGER_ESCALATED
            else -> SlaStage.NORMAL
        }
    }

    /**
     * Routes a student call cleanly:
     * 1. Check governance toggle & call-type permission
     * 2. Prefer assigned counselor if AVAILABLE and matches callType
     * 3. Fallback to AVAILABLE counselor in the student's authorized branch
     * 4. Fallback to AVAILABLE central overflow counselor
     * 5. Otherwise return Queued (with server-delivered urgent hotline if configured and after hours)
     */
    fun routeStudentCall(
        student: StudentCallContext,
        callType: CallType,
        counselors: List<CounselorDirectoryItem>,
        policy: CallGovernancePolicy,
        nowMillis: Long
    ): RoutingDecision {
        if (!policy.callingEnabled) {
            return RoutingDecision.Blocked("App-to-app calling is currently disabled by Super Admin policy.")
        }
        if (callType == CallType.VIDEO && !policy.allowVideoCalls) {
            return RoutingDecision.Blocked("Video calls are disabled by policy; use Voice Call or Chat.")
        }
        if (callType == CallType.VOICE && !policy.allowVoiceCalls) {
            return RoutingDecision.Blocked("Voice calls are disabled by policy.")
        }

        val capable = counselors.filter { c ->
            c.presence == CounselorPresence.AVAILABLE &&
                ((callType == CallType.VOICE && c.supportsVoice) ||
                    (callType == CallType.VIDEO && c.supportsVideo))
        }

        val assigned = capable.firstOrNull {
            !student.assignedCounselorId.isNullOrBlank() &&
                it.counselorId == student.assignedCounselorId &&
                it.branchId == student.branchId
        }
        if (assigned != null) {
            return RoutingDecision.Routed(
                counselor = assigned,
                routeReason = "Assigned branch counselor available",
                estimatedWaitSeconds = 5
            )
        }

        val branchMatch = capable
            .filter { it.branchId == student.branchId }
            .minByOrNull { it.activeQueueCount }
        if (branchMatch != null) {
            return RoutingDecision.Routed(
                counselor = branchMatch,
                routeReason = "Same-branch available counselor (${branchMatch.branchName})",
                estimatedWaitSeconds = 12 + (branchMatch.activeQueueCount * 15)
            )
        }

        val centralOverflow = capable
            .filter { it.isCentralOverflow || it.branchId == "HQ" }
            .minByOrNull { it.activeQueueCount }
        if (centralOverflow != null) {
            return RoutingDecision.Routed(
                counselor = centralOverflow,
                routeReason = "Central overflow desk",
                estimatedWaitSeconds = 25 + (centralOverflow.activeQueueCount * 20)
            )
        }

        val isOpen = isWithinDhakaWorkingHours(nowMillis, policy)
        val queueDepth = counselors.count {
            it.branchId == student.branchId &&
                (it.presence == CounselorPresence.IN_CALL || it.presence == CounselorPresence.BUSY)
        }.coerceAtLeast(1)

        val validatedHotline = validateUrgentHotlineE164(policy.urgentHotlineE164)
        return RoutingDecision.Queued(
            branchId = student.branchId,
            queuePosition = queueDepth,
            estimatedWaitSeconds = if (isOpen) queueDepth * 90 else policy.maxQueueWaitSeconds,
            urgentAfterHours = !isOpen,
            urgentHotlineNumber = validatedHotline,
            reason = if (isOpen) {
                "All branch counselors busy; placed in callback/live queue."
            } else if (validatedHotline != null) {
                "Outside Asia/Dhaka office hours (Sat-Thu 10:00-18:00, Fri closed). Urgent line: $validatedHotline."
            } else {
                "Outside Asia/Dhaka office hours (Sat-Thu 10:00-18:00, Fri closed). Urgent hotline available after authenticated server sync."
            }
        )
    }

    /**
     * Enforces strict branch and role isolation so counselors cannot access students outside
     * their authorized branch or trigger OWNER-only production changes.
     */
    fun canAccessStudentRecord(
        actorRole: CallingRole,
        actorBranchId: String,
        studentBranchId: String
    ): Boolean {
        return when (actorRole) {
            CallingRole.OWNER, CallingRole.SUPER_ADMIN -> true
            CallingRole.BRANCH_MANAGER, CallingRole.COUNSELOR ->
                actorBranchId.isNotBlank() && actorBranchId == studentBranchId
            CallingRole.STUDENT -> false
        }
    }

    fun canTransferCall(
        actorRole: CallingRole,
        actorBranchId: String,
        targetCounselor: CounselorDirectoryItem
    ): Boolean {
        if (!targetCounselor.presence.isRoutable && targetCounselor.presence != CounselorPresence.AVAILABLE) {
            return false
        }
        return when (actorRole) {
            CallingRole.OWNER, CallingRole.SUPER_ADMIN -> true
            CallingRole.BRANCH_MANAGER, CallingRole.COUNSELOR ->
                targetCounselor.branchId == actorBranchId || targetCounselor.isCentralOverflow || targetCounselor.branchId == "HQ"
            CallingRole.STUDENT -> false
        }
    }

    fun canModifySensitiveGovernance(actorRole: CallingRole): Boolean {
        return actorRole == CallingRole.OWNER
    }

    /**
     * Guards against duplicate or expired signaling invites (stale ring protection).
     */
    fun isInviteValid(
        callId: String,
        inviteCreatedAtMillis: Long,
        expiresAtMillis: Long?,
        nowMillis: Long,
        ringTimeoutSeconds: Int,
        seenCallIds: Set<String>
    ): Boolean {
        if (callId.isBlank() || callId in seenCallIds) return false
        if (expiresAtMillis != null && nowMillis > expiresAtMillis) return false
        val maxWindowMs = ringTimeoutSeconds.coerceIn(10, 120) * 1000L
        return (nowMillis - inviteCreatedAtMillis) <= maxWindowMs
    }

    fun hasValidTurnCredentials(server: TurnIceServerConfig, nowEpochSec: Long): Boolean {
        if (server.urls.isEmpty()) return false
        val isTurn = server.urls.any { it.startsWith("turn:", ignoreCase = true) || it.startsWith("turns:", ignoreCase = true) }
        if (!isTurn) return true // STUN-only entry does not need credentials
        if (server.username.isNullOrBlank() || server.credential.isNullOrBlank()) return false
        if (server.expiresAtEpochSec != null && nowEpochSec >= server.expiresAtEpochSec) return false
        return true
    }

    fun classifyNetworkQuality(rttMs: Int?, packetLossPercent: Double?): NetworkQuality {
        if (rttMs == null && packetLossPercent == null) return NetworkQuality.UNKNOWN
        val rtt = rttMs ?: 100
        val loss = packetLossPercent ?: 0.0
        return when {
            rtt <= 120 && loss < 1.0 -> NetworkQuality.EXCELLENT
            rtt <= 250 && loss < 3.0 -> NetworkQuality.GOOD
            rtt <= 450 && loss < 7.0 -> NetworkQuality.FAIR
            else -> NetworkQuality.POOR
        }
    }

    /**
     * Validates a project integration URL for private multi-project httpSMS-style binding.
     * Allows HTTPS domains globally and private RFC1918 LAN HTTP URLs only when explicitly marked internal.
     */
    fun isAllowedProjectUrl(url: String, allowPrivateLanHttp: Boolean): Boolean {
        val clean = url.trim().lowercase()
        if (clean.startsWith("https://")) return clean.length > 8
        if (!allowPrivateLanHttp || !clean.startsWith("http://")) return false
        val host = clean.removePrefix("http://").substringBefore('/').substringBefore(':')
        return host == "localhost" ||
            host.startsWith("10.") ||
            host.startsWith("192.168.") ||
            Regex("^172\\.(1[6-9]|2\\d|3[0-1])\\..*").matches(host)
    }
}
