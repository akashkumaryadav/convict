/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

/** Why a step failed: decides whether trying again can help. */
enum class Failure {
    /** Might work on a second try (screen still loading, app slow to come up, not observed). */
    RECOVERABLE,
    /** Won't change by retrying (contact not found, unknown app). */
    PERMANENT,
    /** A safety refusal (a risky button the goal didn't ask for): never retried, never worked around. */
    REFUSED,
}

/**
 * Bounded retries (FR-04): only [Failure.RECOVERABLE] failures, only on idempotent steps, never on
 * anything that acts in your name (a call or message must never go out twice).
 */
class RetryPolicy(val maxRetries: Int = 2, private val baseBackoffMs: Long = 150) {
    fun shouldRetry(step: PlannedStep, failure: Failure, retries: Int): Boolean =
        failure == Failure.RECOVERABLE && step.idempotent && !step.risk.needsReview && retries < maxRetries

    fun backoffMs(retry: Int): Long = baseBackoffMs shl retry
}
