package com.example.gateway.calling.domain

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

object AloCallingEngine {

    val FOLLOW_UP_DAY_OFFSETS = listOf(3, 7, 14, 21, 25, 30)

    private val DHAKA_ZONE: ZoneId = ZoneId.of("Asia/Dhaka")
    private val STUDENT_ID_REGEX = Regex("^AE-\\d{8}$")
    private val BD_LOCAL_REGEX = Regex("^01[3-9]\\d{8}$")
    private val BD_NO_PLUS_REGEX = Regex("^8801[3-9]\\d{8}$")
    private val E164_REGEX = Regex("^\\+[1-9]\\d{7,14}$")

    /**
     * Validates and normalizes a server-delivered phone number (hotline or main WhatsApp line).
     * Phone numbers must never be hardcoded in client source or APK resources.
     */
    fun validateServerPhoneE164(raw: String?): String? {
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
     * Validates and normalizes a server-delivered urgent support hotline number.
     * Owner/hotline numbers must never be hardcoded in client source or APK resources.
     */
    fun validateUrgentHotlineE164(raw: String?): String? = validateServerPhoneE164(raw)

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
     * Validates a project integration URL using structured URI parsing (never
     * string-prefix matching, which lookalike hosts such as `192.168.evil.com`
     * bypass). Rules:
     *  - scheme must be https, or http only when [allowPrivateLanHttp] is true;
     *  - embedded user-info (`user:pass@host`) is always rejected;
     *  - https accepts any syntactically valid host (DNS/redirect safety is then
     *    enforced by the HTTP client: redirects are disabled on credential-bearing
     *    clients, and TLS hostname verification applies);
     *  - http (dev-only LAN) accepts ONLY `localhost` or an IPv4/IPv6 *literal* in
     *    a private range (10/8, 172.16/12, 192.168/16, fc00::/7). Hostnames are
     *    rejected for http so a public name that merely starts with "10." or
     *    "192.168." can never pass, and no DNS resolution happens here.
     */
    fun isAllowedProjectUrl(url: String, allowPrivateLanHttp: Boolean): Boolean {
        val clean = url.trim()
        if (clean.isEmpty() || clean.any { it.isWhitespace() || it.isISOControl() }) return false
        val uri = runCatching { java.net.URI(clean) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (uri.userInfo != null) return false
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
        if (host.isEmpty()) return false
        val port = uri.port
        if (port != -1 && port !in 1..65535) return false

        return when (scheme) {
            "https" -> isValidHostSyntax(host)
            "http" -> allowPrivateLanHttp && isPrivateHostLiteral(host)
            else -> false
        }
    }

    /** Syntactic host check for HTTPS: DNS name labels or an IP literal. */
    private fun isValidHostSyntax(host: String): Boolean {
        if (parseIpv4Literal(host) != null) return true
        if (host.contains(':')) { // IPv6 literal (URI parser already validated brackets).
            // Syntactic check only — deliberately no InetAddress/DNS resolution here.
            return isValidIpv6Syntax(host)
        }
        if (host.length > 253) return false
        return host.split('.').all { label ->
            label.length in 1..63 &&
                label.first().isLetterOrDigit() &&
                label.last().isLetterOrDigit() &&
                label.all { it.isLetterOrDigit() || it == '-' }
        }
    }

    /** True only for localhost or IP literals inside RFC1918 /ULA ranges. */
    private fun isPrivateHostLiteral(host: String): Boolean {
        if (host == "localhost") return true
        val ipv4 = parseIpv4Literal(host)
        if (ipv4 != null) {
            val (a, b) = ipv4
            return a == 10 ||
                (a == 172 && b in 16..31) ||
                (a == 192 && b == 168)
        }
        if (host.contains(':')) { // IPv6 literal: unique-local fc00::/7 only
            if (!isValidIpv6Syntax(host)) return false
            val firstGroup = host.substringBefore(':')
            if (firstGroup.isEmpty()) return false // "::..." starts at group 0, not ULA
            val firstWord = firstGroup.toIntOrNull(16) ?: return false
            return firstWord in 0xfc00..0xfdff
        }
        return false
    }

    /** Syntactic IPv6 check (groups of 1–4 hex digits, optional single "::"). */
    private fun isValidIpv6Syntax(host: String): Boolean {
        if (host.count { it == ':' } < 2) return false
        val halves = host.split("::")
        if (halves.size > 2) return false
        fun validGroup(g: String): Boolean =
            g.length in 1..4 && g.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        val groups = halves.flatMap { half ->
            if (half.isEmpty()) emptyList() else half.split(':')
        }
        if (halves.size == 1 && groups.size != 8) return false
        if (halves.size == 2 && groups.size > 7) return false
        return groups.all(::validGroup)
    }

    /**
     * Strict dotted-quad parser: exactly 4 decimal octets, each 0–255, no leading
     * zeros (except "0" itself). Returns (first, second) octets, or null when
     * [host] is not an IPv4 literal — including lookalikes like "192.168.evil.com".
     */
    private fun parseIpv4Literal(host: String): Pair<Int, Int>? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val octets = parts.map { part ->
            if (part.isEmpty() || part.length > 3 || !part.all { it.isDigit() }) return null
            if (part.length > 1 && part.startsWith("0")) return null
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) return null
            value
        }
        return octets[0] to octets[1]
    }
}
