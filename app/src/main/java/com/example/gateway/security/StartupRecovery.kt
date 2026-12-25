package com.example.gateway.security

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One-shot gate that dispatch paths await so startup recovery (legacy-credential
 * purge, interrupted-submission marking) finishes before any SMS is sent, without
 * blocking the main thread. Completing is idempotent; awaiting an already-open
 * gate returns immediately (the default for tests / non-app constructions).
 */
class StartupRecoveryGate {
    private val deferred = CompletableDeferred<Unit>()

    suspend fun await() {
        deferred.await()
    }

    fun complete() {
        deferred.complete(Unit)
    }

    val isCompleted: Boolean get() = deferred.isCompleted

    companion object {
        /** A gate that is already open (no waiting). */
        fun open(): StartupRecoveryGate = StartupRecoveryGate().also { it.complete() }
    }
}

enum class StartupRecoveryStatus {
    NOT_STARTED,
    RUNNING,
    COMPLETED,
    COMPLETED_WITH_FAILURES
}

data class StartupRecoveryState(
    val status: StartupRecoveryStatus = StartupRecoveryStatus.NOT_STARTED,
    val failedSteps: List<String> = emptyList()
)

/**
 * Runs independent recovery [steps] fail-soft: each step is attempted up to
 * [maxAttempts] times with a per-attempt timeout of [perStepTimeoutMs]. A failing
 * step never prevents later steps from running and never throws to the caller
 * (except coroutine cancellation). Returns the names of steps that ultimately failed.
 *
 * Idempotence/duplicate-execution prevention is the caller's responsibility
 * (see AloGatewayApp, which guards with an AtomicBoolean).
 */
internal suspend fun runStartupRecoverySteps(
    steps: List<Pair<String, suspend () -> Unit>>,
    perStepTimeoutMs: Long = 10_000L,
    maxAttempts: Int = 2,
    retryDelayMs: Long = 250L,
    onStepFailed: (step: String, attempt: Int, error: Throwable) -> Unit = { _, _, _ -> }
): List<String> {
    require(perStepTimeoutMs > 0) { "perStepTimeoutMs must be positive" }
    require(maxAttempts >= 1) { "maxAttempts must be >= 1" }
    val failed = mutableListOf<String>()
    for ((name, step) in steps) {
        var succeeded = false
        var lastError: Throwable? = null
        for (attempt in 1..maxAttempts) {
            try {
                val finished = withTimeoutOrNull(perStepTimeoutMs) {
                    step()
                    true
                }
                if (finished == true) {
                    succeeded = true
                    break
                }
                lastError = IllegalStateException(
                    "step '$name' exceeded ${perStepTimeoutMs}ms"
                )
            } catch (ex: kotlinx.coroutines.CancellationException) {
                throw ex
            } catch (ex: Exception) {
                lastError = ex
            }
            onStepFailed(name, attempt, lastError ?: IllegalStateException("unknown failure"))
            if (attempt < maxAttempts) delay(retryDelayMs)
        }
        if (!succeeded) failed += name
    }
    return failed
}
