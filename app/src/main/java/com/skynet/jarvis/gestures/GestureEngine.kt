/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/** One hand landmark in normalized image coords (x right, y DOWN, 0..1). MediaPipe's 21-point layout. */
data class P(val x: Float, val y: Float, val z: Float = 0f)

sealed interface Gesture {
    /** +1 = knob turned clockwise (from YOUR point of view), -1 = anticlockwise. */
    data class Knob(val step: Int) : Gesture
    /** Direction your hand moved, from your point of view. */
    data class Swipe(val dir: Dir) : Gesture
    data object Armed : Gesture
    data object ThumbsUp : Gesture
    data object Exit : Gesture
}

enum class Dir { LEFT, RIGHT }
enum class Pose { OPEN, FIST, CLAW, THUMBS_UP, OTHER }

data class GestureConfig(
    val armHoldMs: Long = 400,        // hold an open palm this long to arm
    val armedWindowMs: Long = 5000,   // stays armed this long after the last gesture
    val knobStepDeg: Double = 15.0,   // degrees of wrist twist per volume step
    val swipeMinDx: Float = 0.22f,    // fraction of frame width
    val swipeMaxDy: Float = 0.15f,
    val swipeWindowMs: Long = 350,
    val swipeCooldownMs: Long = 700,
    val exitHoldMs: Long = 1200,      // hold a fist this long to leave gesture mode
    val thumbsHoldMs: Long = 500,
    /** true for raw front-camera frames (the camera sees you mirrored). Flip if directions feel reversed. */
    val mirrored: Boolean = true,
    val openRatio: Float = 1.65f,     // fingertip→wrist / knuckle→wrist above this = finger straight
    val curledRatio: Float = 1.25f,   // below this = finger fully curled
)

object Poses {
    private fun d(a: P, b: P): Float {
        val dx = a.x - b.x; val dy = a.y - b.y; val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private val fingers = listOf(8 to 5, 12 to 9, 16 to 13, 20 to 17) // tip to MCP knuckle

    /** How "straight" each finger is: ~2.0 straight, ~1.0 curled into the palm. */
    fun fingerRatios(h: List<P>): List<Float> =
        fingers.map { (tip, mcp) -> d(h[tip], h[0]) / d(h[mcp], h[0]).coerceAtLeast(1e-4f) }

    fun classify(h: List<P>, cfg: GestureConfig = GestureConfig()): Pose {
        if (h.size < 21) return Pose.OTHER
        val r = fingerRatios(h)
        val palm = d(h[0], h[9]).coerceAtLeast(1e-4f)
        val extended = r.count { it > cfg.openRatio }
        val curled = r.count { it < cfg.curledRatio }
        val thumbAway = d(h[4], h[5]) > 0.55f * palm
        val thumbUp = h[4].y < h[3].y && h[3].y < h[2].y && (h[5].y - h[4].y) > 0.5f * palm
        return when {
            extended == 4 -> Pose.OPEN
            curled == 4 && thumbUp -> Pose.THUMBS_UP
            curled == 4 -> Pose.FIST
            // Claw = every finger half-bent, thumb apart (like gripping a knob).
            r.all { it >= cfg.curledRatio && it <= cfg.openRatio + 0.1f } && thumbAway -> Pose.CLAW
            else -> Pose.OTHER
        }
    }

    /** Hand roll angle: index knuckle → pinky knuckle. Stable while fingers curl. */
    fun rollAngle(h: List<P>): Double = atan2((h[17].y - h[5].y).toDouble(), (h[17].x - h[5].x).toDouble())
}

/**
 * Frame-by-frame state machine. Pure Kotlin (no Android) so it can be unit-tested.
 *
 *   open palm (hold)  → ARMED (buzz)
 *   claw + twist      → Knob(+1/-1) per [GestureConfig.knobStepDeg]
 *   open palm + swipe → Swipe(LEFT/RIGHT)
 *   👍 (hold)         → ThumbsUp (confirms a pending action)
 *   fist (hold)       → Exit
 */
/** What the engine "sees" on each frame — shown live in Debug → Gestures. */
data class GestureDiag(
    val handVisible: Boolean,
    val pose: Pose,
    val heldMs: Long,
    val fingerRatios: List<Float>,
    val rollDeg: Double,
    val armedMsLeft: Long,
    val knobAccumDeg: Double,
    val swipeDx: Float,
)

class GestureEngine(
    private val cfg: GestureConfig = GestureConfig(),
    private val onDiag: ((GestureDiag) -> Unit)? = null,
    private val emit: (Gesture) -> Unit,
) {
    private var pose = Pose.OTHER
    private var poseSince = 0L
    private var poseFired = false
    private var armedUntil = 0L

    private var lastAngle: Double? = null
    private var knobAccum = 0.0

    private val track = ArrayDeque<Pair<Long, P>>()
    private var lastSwipe = 0L

    fun onFrame(hand: List<P>?, t: Long) {
        step(hand, t)
        onDiag?.invoke(diag(hand, t))
    }

    private fun diag(hand: List<P>?, t: Long): GestureDiag {
        val ok = hand != null && hand.size >= 21
        val dx = if (track.size >= 2) track.last().second.x - track.first().second.x else 0f
        return GestureDiag(
            handVisible = ok,
            pose = if (ok) pose else Pose.OTHER,
            heldMs = if (ok) t - poseSince else 0,
            fingerRatios = if (ok) Poses.fingerRatios(hand!!) else emptyList(),
            rollDeg = if (ok) Math.toDegrees(Poses.rollAngle(hand!!)) else 0.0,
            armedMsLeft = (armedUntil - t).coerceAtLeast(0),
            knobAccumDeg = Math.toDegrees(knobAccum),
            swipeDx = dx,
        )
    }

    private fun step(hand: List<P>?, t: Long) {
        if (hand == null || hand.size < 21) {
            pose = Pose.OTHER
            lastAngle = null
            track.clear()
            return
        }
        val p = Poses.classify(hand, cfg)
        if (p != pose) {
            pose = p
            poseSince = t
            poseFired = false
        }
        val held = t - poseSince
        val armed = t < armedUntil

        // Deliberate hold-poses work any time.
        when {
            p == Pose.FIST && held >= cfg.exitHoldMs && !poseFired -> { poseFired = true; emit(Gesture.Exit); return }
            p == Pose.THUMBS_UP && held >= cfg.thumbsHoldMs && !poseFired -> { poseFired = true; emit(Gesture.ThumbsUp); return }
            p == Pose.OPEN && !armed && held >= cfg.armHoldMs -> {
                armedUntil = t + cfg.armedWindowMs
                track.clear()
                emit(Gesture.Armed)
                return
            }
        }
        if (!armed) return

        // Knob: twist a claw.
        if (p == Pose.CLAW) {
            val a = Poses.rollAngle(hand)
            lastAngle?.let { prev ->
                var delta = a - prev
                if (delta > PI) delta -= 2 * PI
                if (delta < -PI) delta += 2 * PI
                knobAccum += if (cfg.mirrored) -delta else delta
                val step = Math.toRadians(cfg.knobStepDeg)
                while (abs(knobAccum) >= step) {
                    val dir = if (knobAccum > 0) 1 else -1
                    emit(Gesture.Knob(dir))
                    knobAccum -= dir * step
                    armedUntil = t + cfg.armedWindowMs
                }
            }
            lastAngle = a
        } else {
            lastAngle = null
            knobAccum = 0.0
        }

        // Swipe: fast horizontal move with an open palm.
        if (p == Pose.OPEN) {
            val wrist = hand[0]
            track.addLast(t to wrist)
            while (track.isNotEmpty() && t - track.first().first > cfg.swipeWindowMs) track.removeFirst()
            val start = track.first().second
            val dx = wrist.x - start.x
            val dy = wrist.y - start.y
            if (abs(dx) >= cfg.swipeMinDx && abs(dy) <= cfg.swipeMaxDy && t - lastSwipe > cfg.swipeCooldownMs) {
                val userRight = if (cfg.mirrored) dx < 0 else dx > 0
                emit(Gesture.Swipe(if (userRight) Dir.RIGHT else Dir.LEFT))
                lastSwipe = t
                track.clear()
                armedUntil = t + cfg.armedWindowMs
            }
        } else {
            track.clear()
        }
    }
}
