package com.chmouel.liseur.mywebnovel

import kotlin.math.roundToLong

internal sealed interface BackoffDecision {
    data class RetryAfterDelay(val delayMs: Long) : BackoffDecision
    data object PauseRecommended : BackoffDecision
}

/**
 * Pure adaptive throttling policy for offline downloads.
 *
 * When [smartEnabled] is true:
 * - Normal intervals jitter by ±25% around (baseDelayMs + extraPenaltyMs).
 * - Failures (429/503/403/timeout/errors) trigger exponential randomized backoff up to
 *   [MAX_ATTEMPTS] retries, honoring server `Retry-After` if larger, and raise `extraPenaltyMs`
 *   for subsequent chapters.
 * - After [SUCCESS_STREAK_TO_RECOVER] clean chapters, `extraPenaltyMs` decays step by step.
 * - [MAX_CONSECUTIVE_FAILED_CHAPTERS] chapters failing in a row recommend pausing safely.
 */
internal class SmartThrottlePolicy(
    private val baseDelayMs: Long,
    private val smartEnabled: Boolean,
    private val randomDouble: () -> Double = { Math.random() },
) {
    var extraPenaltyMs: Long = 0L
        private set

    var consecutiveSuccesses: Int = 0
        private set

    var consecutiveFailedChapters: Int = 0
        private set

    fun nextNormalDelayMs(): Long {
        if (!smartEnabled) return baseDelayMs.coerceAtLeast(0L)
        val effective = (baseDelayMs.coerceAtLeast(0L) + extraPenaltyMs).coerceAtMost(MAX_TOTAL_DELAY_MS)
        if (effective <= 0L) return 0L
        // Jitter ±25%: multiplier in [0.75, 1.25].
        val factor = 0.75 + randomDouble().coerceIn(0.0, 1.0) * 0.50
        return (effective * factor).roundToLong().coerceAtLeast(MIN_POSITIVE_DELAY_MS)
    }

    fun onRetryableAttemptFailure(attempt: Int, retryAfterSeconds: Long?): BackoffDecision? {
        if (attempt >= MAX_ATTEMPTS) return null
        if (!smartEnabled) {
            val serverMs = retryAfterSeconds?.times(1000L) ?: 2_000L
            return BackoffDecision.RetryAfterDelay(serverMs.coerceAtMost(MAX_RETRY_DELAY_MS))
        }
        consecutiveSuccesses = 0
        val penaltyBoost = randomBetween(2_000L, 5_000L)
        extraPenaltyMs = (extraPenaltyMs + penaltyBoost).coerceAtMost(MAX_EXTRA_PENALTY_MS)

        val baseBackoff = when (attempt) {
            1 -> randomBetween(5_000L, 10_000L)
            2 -> randomBetween(12_000L, 20_000L)
            else -> randomBetween(25_000L, 40_000L)
        }
        val serverWait = retryAfterSeconds?.let { it * 1000L + randomBetween(300L, 1_500L) } ?: 0L
        return BackoffDecision.RetryAfterDelay(maxOf(baseBackoff, serverWait).coerceAtMost(MAX_RETRY_DELAY_MS))
    }

    fun onChapterFailed(): BackoffDecision {
        consecutiveSuccesses = 0
        consecutiveFailedChapters++
        return if (smartEnabled && consecutiveFailedChapters >= MAX_CONSECUTIVE_FAILED_CHAPTERS) {
            BackoffDecision.PauseRecommended
        } else {
            BackoffDecision.RetryAfterDelay(0L)
        }
    }

    fun onChapterSucceeded() {
        consecutiveFailedChapters = 0
        if (!smartEnabled) return
        consecutiveSuccesses++
        if (consecutiveSuccesses >= SUCCESS_STREAK_TO_RECOVER && extraPenaltyMs > 0L) {
            extraPenaltyMs = (extraPenaltyMs - PENALTY_DECAY_STEP_MS).coerceAtLeast(0L)
            consecutiveSuccesses = 0
        }
    }

    private fun randomBetween(minMs: Long, maxMs: Long): Long {
        val ratio = randomDouble().coerceIn(0.0, 1.0)
        return minMs + ((maxMs - minMs) * ratio).roundToLong()
    }

    companion object {
        const val MAX_ATTEMPTS = 3
        const val MAX_CONSECUTIVE_FAILED_CHAPTERS = 3
        const val SUCCESS_STREAK_TO_RECOVER = 10
        private const val MIN_POSITIVE_DELAY_MS = 150L
        private const val MAX_EXTRA_PENALTY_MS = 30_000L
        private const val MAX_TOTAL_DELAY_MS = 60_000L
        private const val MAX_RETRY_DELAY_MS = 60_000L
        private const val PENALTY_DECAY_STEP_MS = 2_000L
    }
}
