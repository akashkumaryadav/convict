/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.orb

import com.skynet.jarvis.exec.AssistantState
import kotlin.math.abs
import kotlin.math.exp

/** The orb's four shapes, in [OrbShapes.build] order. Labels match the portfolio's mode pills. */
enum class OrbMode(val label: String) {
    LISTENING("Listening"),
    THINKING("Thinking"),
    GESTURES("Gestures"),
    ON_DEVICE("On-device");

    companion object {
        /**
         * What the orb shows for Skynet's live state: working → thinking, hearing you → listening,
         * idle → gestures if the camera is on, listening if the wake word is on, else on-device.
         */
        fun of(state: AssistantState, wakeWord: Boolean, gestures: Boolean): OrbMode = when (state) {
            AssistantState.WORKING, AssistantState.REVIEW -> THINKING
            AssistantState.LISTENING, AssistantState.NEEDS_INPUT -> LISTENING
            else -> when {
                gestures -> GESTURES
                wakeWord -> LISTENING
                else -> ON_DEVICE
            }
        }
    }
}

/**
 * Morph state, as in scenes.js's morpher(): four weights ease toward the target shape, and a short
 * "burst" scatters particles mid-morph. Pure (no Android), allocation-free per [step].
 */
class OrbMorph(start: OrbMode = OrbMode.LISTENING, private val reduceMotion: Boolean = false) {
    val weights = FloatArray(4).also { it[start.ordinal] = 1f }
    var mode: OrbMode = start
        private set
    /** 0..1, decays; the renderer scatters by burst² · 1.6. */
    var burst = 0f
        private set

    fun to(m: OrbMode) {
        if (m == mode) return
        mode = m
        burst = if (reduceMotion) 0f else 1f
        if (reduceMotion) for (i in 0..3) weights[i] = if (i == m.ordinal) 1f else 0f
    }

    /** Advances by [dt] seconds (clamped to 50 ms, like the website, so a dropped frame doesn't jump). */
    fun step(dt: Float) {
        val d = dt.coerceIn(0f, 0.05f)
        val k = if (reduceMotion) 1f else 1 - exp(-d * 3.2f)
        for (i in 0..3) {
            val t = if (i == mode.ordinal) 1f else 0f
            weights[i] += (t - weights[i]) * k
            if (abs(t - weights[i]) < SNAP) weights[i] = t
        }
        burst *= exp(-d * 3.5f)
        if (burst < SNAP) burst = 0f
    }

    /** Nothing left to animate for the shape itself (the view may then drop to a slow idle spin). */
    val settled: Boolean get() = burst == 0f && weights[mode.ordinal] == 1f

    private companion object { const val SNAP = 0.002f }
}
