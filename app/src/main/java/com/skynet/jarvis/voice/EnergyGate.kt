/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Cheap energy-based voice-activity gate for the wake word. Computing a frame's loudness costs a
 * few hundred multiply-adds; running the Vosk decoder on it costs orders of magnitude more. Most
 * of the day the room is quiet, so frames below an adaptive noise floor never reach Vosk.
 *
 * - Adaptive noise floor: follows quiet frames quickly downwards, slowly upwards, and creeps very
 *   slowly during sustained sound (a fan or TV) — capped so speech in a loud room still passes.
 * - Pre-roll: the last few quiet frames are replayed when speech starts, so the start of
 *   "con-vict" isn't clipped.
 * - Hangover: keeps feeding a little after the sound stops, so the end of the word isn't clipped.
 *
 * Pure Kotlin — unit-tested in EnergyGateTest.
 */
class EnergyGate(
    private val marginDb: Float = 8f,
    private val minThresholdDb: Float = -58f,
    private val maxFloorDb: Float = -40f,
    val preRollFrames: Int = 6,      // 6 × 50 ms = 300 ms
    private val hangoverFrames: Int = 16, // 16 × 50 ms = 800 ms
    initialFloorDb: Float = -60f,
) {
    enum class Decision {
        /** Quiet: don't feed. */ SKIP,
        /** Speech just started: feed the pre-roll frames, then this one. */ START,
        /** Inside speech (or hangover): feed. */ FEED,
        /** Speech segment just ended: finish the utterance (final result), don't feed. */ END,
    }

    var noiseFloorDb: Float = initialFloorDb
        private set
    private var hang = 0
    private var active = false

    val thresholdDb: Float get() = max(noiseFloorDb + marginDb, minThresholdDb)

    fun offer(levelDb: Float): Decision {
        val loud = levelDb > thresholdDb
        // Noise-floor tracking
        noiseFloorDb = when {
            !loud && levelDb < noiseFloorDb -> noiseFloorDb + (levelDb - noiseFloorDb) * 0.3f
            !loud -> noiseFloorDb + (levelDb - noiseFloorDb) * 0.05f
            else -> noiseFloorDb + (levelDb - noiseFloorDb) * 0.0005f
        }.let { min(it, maxFloorDb) }

        return if (loud) {
            hang = hangoverFrames
            if (active) Decision.FEED else { active = true; Decision.START }
        } else if (active && hang > 0) {
            hang--
            Decision.FEED
        } else if (active) {
            active = false
            Decision.END
        } else Decision.SKIP
    }

    fun reset() { hang = 0; active = false }

    companion object {
        /** Frame loudness in dBFS (0 = full scale, quiet room ≈ −65). */
        fun levelDb(buf: ShortArray, n: Int): Float {
            if (n <= 0) return -120f
            var sum = 0.0
            for (i in 0 until n) { val v = buf[i].toDouble(); sum += v * v }
            val rms = sqrt(sum / n)
            return if (rms < 1.0) -120f else (20 * log10(rms / 32768.0)).toFloat()
        }
    }
}
