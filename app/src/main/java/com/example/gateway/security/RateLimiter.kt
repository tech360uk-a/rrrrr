package com.example.gateway.security

/**
 * Thread-safe sliding-window rate limiter with optional lockout, used for:
 *  - local-API authentication throttling (per credential-hash), and
 *  - per-project request limits on the loopback HTTP server.
 *
 * State is in-memory (single-device app): it resets on process restart, which is
 * acceptable as a first line of defence behind the device's own SMS rate limits,
 * and audit events are emitted when a lockout engages (see callers).
 *
 * [clock] is injectable for deterministic tests. Keys must never be raw secrets
 * or full phone numbers — callers pass a SHA-256 prefix / non-sensitive identifier.
 */
class SlidingWindowRateLimiter(
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private data class Window(
        var windowStart: Long,
        var count: Int = 0,
        var lockedUntil: Long = 0L
    )

    private val windows = mutableMapOf<String, Window>()

    /**
     * Records one event for [key] and returns true if the event is *allowed*
     * (count within [maxEvents] per [windowMs]); false when the caller should
     * reject (429 / lockout). When the limit is first exceeded and
     * [lockoutMs] > 0 the key is locked until now+lockoutMs; [onLockoutEngaged]
     * fires exactly once at that transition so callers can audit without flooding.
     */
    @Synchronized
    fun tryAcquire(
        key: String,
        maxEvents: Int,
        windowMs: Long,
        lockoutMs: Long = 0L,
        onLockoutEngaged: (() -> Unit)? = null
    ): Boolean {
        val now = clock()
        val window = windows.getOrPut(key) { Window(windowStart = now) }
        if (window.lockedUntil > now) return false
        if (now - window.windowStart >= windowMs) {
            window.windowStart = now
            window.count = 0
        }
        window.count++
        if (window.count > maxEvents) {
            if (lockoutMs > 0 && window.lockedUntil <= now) {
                window.lockedUntil = now + lockoutMs
                onLockoutEngaged?.invoke()
            }
            return false
        }
        return true
    }

    /** True if [key] is currently locked out or has exhausted its window. */
    @Synchronized
    fun isBlocked(key: String, maxEvents: Int, windowMs: Long): Boolean {
        val window = windows[key] ?: return false
        val now = clock()
        if (window.lockedUntil > now) return true
        if (now - window.windowStart >= windowMs) return false
        return window.count > maxEvents
    }

    /** Milliseconds until [key] may proceed again; 0 when not blocked. */
    @Synchronized
    fun retryAfterMs(key: String, maxEvents: Int, windowMs: Long): Long {
        val window = windows[key] ?: return 0L
        val now = clock()
        if (window.lockedUntil > now) return window.lockedUntil - now
        if (now - window.windowStart >= windowMs) return 0L
        return if (window.count > maxEvents) {
            window.windowStart + windowMs - now
        } else {
            0L
        }
    }

    @Synchronized
    fun reset(key: String) {
        windows.remove(key)
    }

    /** Drops expired windows to bound memory on a long-running device. */
    @Synchronized
    fun prune(maxWindowMs: Long) {
        val now = clock()
        windows.entries.removeAll { (_, w) ->
            w.lockedUntil <= now && now - w.windowStart >= maxWindowMs
        }
    }
}

/** SHA-256 hex prefix for using a secret/phone as a limiter key without retaining it. */
fun rateLimitKeyFor(value: String): String {
    val digest = java.security.MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }.take(32)
}
