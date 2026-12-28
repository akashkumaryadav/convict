/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.cursor

import kotlin.math.ln

/**
 * Cursor travel time by Fitts's law (Fitts 1954), Shannon formulation (MacKenzie 1992):
 * `T = a + b·log2(D/W + 1)`, clamped to [MIN_MS]..[MAX_MS] so the agent never waits longer than
 * the motion budget. The phone's animator duration scale is applied last (0 = jump, no delay; a
 * slower setting is still capped at [MAX_MS]).
 */
object Fitts {
    const val A_MS = 80.0
    const val B_MS = 50.0
    const val MIN_MS = 120L
    const val MAX_MS = 260L

    private val LN2 = ln(2.0)

    fun durationMs(distancePx: Float, targetPx: Float, animatorScale: Float = 1f): Long {
        if (animatorScale <= 0f) return 0
        val d = distancePx.coerceAtLeast(0f).toDouble()
        val w = targetPx.coerceAtLeast(1f).toDouble()
        val t = (A_MS + B_MS * ln(d / w + 1.0) / LN2).toLong().coerceIn(MIN_MS, MAX_MS)
        return (t * animatorScale).toLong().coerceAtMost(MAX_MS)
    }
}
