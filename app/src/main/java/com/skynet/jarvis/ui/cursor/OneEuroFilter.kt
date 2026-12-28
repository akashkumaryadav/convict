/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.cursor

import kotlin.math.PI
import kotlin.math.abs

/**
 * The 1€ filter (Casiez, Roussel & Vogel, CHI 2012): a first-order low-pass filter whose cutoff
 * rises with speed — heavy smoothing when the hand is still (no jitter), almost none when it
 * moves fast (no lag).
 *
 *     cutoff = minCutoff + beta · |dx/dt|   (the derivative itself low-passed at dCutoff)
 *
 * Defaults (the paper's recommended starting point, checked for screen pixels from ~30 fps hand
 * landmarks in OneEuroFilterTest): minCutoff 1 Hz — ~6 px landmark jitter loses >75% of its
 * frame-to-frame wobble; beta 0.007 — a 2000 px/s flick trails by ~18 px; dCutoff 1 Hz.
 * One axis; allocation-free; time in milliseconds.
 */
class OneEuroFilter(
    private val minCutoff: Double = MIN_CUTOFF,
    private val beta: Double = BETA,
    private val dCutoff: Double = D_CUTOFF,
) {
    private var has = false
    private var x = 0.0
    private var dx = 0.0
    private var lastT = 0L

    fun filter(value: Float, tMs: Long): Float {
        if (!has) { has = true; x = value.toDouble(); dx = 0.0; lastT = tMs; return value }
        if (tMs <= lastT) return x.toFloat()
        val dt = (tMs - lastT) / 1000.0
        lastT = tMs
        val rawDx = (value - x) / dt
        dx += alpha(dCutoff, dt) * (rawDx - dx)
        val cutoff = minCutoff + beta * abs(dx)
        x += alpha(cutoff, dt) * (value - x)
        return x.toFloat()
    }

    val value: Float get() = x.toFloat()

    fun reset() { has = false }

    private fun alpha(cutoff: Double, dt: Double): Double {
        val tau = 1.0 / (2 * PI * cutoff)
        return 1.0 / (1.0 + tau / dt)
    }

    companion object {
        const val MIN_CUTOFF = 1.0
        const val BETA = 0.007
        const val D_CUTOFF = 1.0
    }
}

/** A 1€ filter per axis for a screen point. */
class OneEuro2D(minCutoff: Double = OneEuroFilter.MIN_CUTOFF, beta: Double = OneEuroFilter.BETA, dCutoff: Double = OneEuroFilter.D_CUTOFF) {
    private val fx = OneEuroFilter(minCutoff, beta, dCutoff)
    private val fy = OneEuroFilter(minCutoff, beta, dCutoff)
    var x = 0f; private set
    var y = 0f; private set

    fun filter(px: Float, py: Float, tMs: Long) { x = fx.filter(px, tMs); y = fy.filter(py, tMs) }

    fun reset() { fx.reset(); fy.reset() }
}
