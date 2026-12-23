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
    /** Air circle drawn with the index fingertip: +1 = one clockwise step (YOUR view), -1 = anticlockwise. */
    data class Circle(val step: Int) : Gesture
    /** Direction your hand moved, from your point of view. */
    data class Swipe(val dir: Dir) : Gesture
    data object Armed : Gesture
    data object ThumbsUp : Gesture
    data object ThumbsDown : Gesture
    /** Thumb tip taps the index tip (other fingers relaxed). */
    data object Pinch : Gesture
    /** Index finger only. */
    data object Point : Gesture
    /** Index + middle (V / peace sign). */
    data object Victory : Gesture
    /** Fist held. */
    data object Exit : Gesture
    /** A gesture you recorded yourself (see [CustomGesture]); mapped by [id]. */
    data class Custom(val id: String, val name: String, val motion: Boolean) : Gesture
}

enum class Dir { LEFT, RIGHT, UP, DOWN }
enum class Pose { OPEN, FIST, CLAW, THUMBS_UP, THUMBS_DOWN, PINCH, POINT, V_SIGN, OTHER }

/**
 * The mappable gestures — the keys of [GestureMapping]. [Gesture.Armed] is not mappable: it is the
 * safety catch that makes every armed-only gesture deliberate.
 */
enum class GestureKind(val label: String, val emoji: String, val how: String, val needsArm: Boolean) {
    SWIPE_LEFT("Swipe left", "👈", "Open palm, move your hand left", true),
    SWIPE_RIGHT("Swipe right", "👉", "Open palm, move your hand right", true),
    SWIPE_UP("Swipe up", "👆", "Open palm, move your hand up", true),
    SWIPE_DOWN("Swipe down", "👇", "Open palm, move your hand down", true),
    KNOB_CW("Knob clockwise", "↻", "Claw (grip a knob), twist clockwise — repeats per step", true),
    KNOB_CCW("Knob anticlockwise", "↺", "Claw (grip a knob), twist anticlockwise — repeats per step", true),
    CIRCLE_CW("Air circle clockwise", "⟳", "Point with your index finger and draw circles clockwise — one step per circle", true),
    CIRCLE_CCW("Air circle anticlockwise", "⟲", "Point with your index finger and draw circles anticlockwise — one step per circle", true),
    PINCH("Pinch", "🤏", "Tap thumb tip to index tip, other fingers relaxed", true),
    POINT("Point", "☝", "Index finger only, hold briefly", true),
    V_SIGN("V sign", "✌", "Index + middle up, hold briefly", true),
    THUMBS_UP("Thumbs up", "👍", "Hold — works without arming", false),
    THUMBS_DOWN("Thumbs down", "👎", "Hold — works without arming", false),
    FIST("Fist", "✊", "Hold — works without arming", false);

    companion object {
        /** The gesture a held pose would produce (Debug's "would run" readout). */
        fun forPose(p: Pose): GestureKind? = when (p) {
            Pose.FIST -> FIST
            Pose.THUMBS_UP -> THUMBS_UP
            Pose.THUMBS_DOWN -> THUMBS_DOWN
            Pose.PINCH -> PINCH
            Pose.POINT -> POINT
            Pose.V_SIGN -> V_SIGN
            else -> null
        }
    }
}

/** Mapping key for a recognised gesture; null for [Gesture.Armed]. */
val Gesture.kind: GestureKind?
    get() = when (this) {
        is Gesture.Knob -> if (step > 0) GestureKind.KNOB_CW else GestureKind.KNOB_CCW
        is Gesture.Circle -> if (step > 0) GestureKind.CIRCLE_CW else GestureKind.CIRCLE_CCW
        is Gesture.Swipe -> when (dir) {
            Dir.LEFT -> GestureKind.SWIPE_LEFT
            Dir.RIGHT -> GestureKind.SWIPE_RIGHT
            Dir.UP -> GestureKind.SWIPE_UP
            Dir.DOWN -> GestureKind.SWIPE_DOWN
        }
        Gesture.Armed -> null
        Gesture.ThumbsUp -> GestureKind.THUMBS_UP
        Gesture.ThumbsDown -> GestureKind.THUMBS_DOWN
        Gesture.Pinch -> GestureKind.PINCH
        Gesture.Point -> GestureKind.POINT
        Gesture.Victory -> GestureKind.V_SIGN
        Gesture.Exit -> GestureKind.FIST
        is Gesture.Custom -> null
    }

/** Display name of any gesture (built-in label, your own name for a custom one). */
val Gesture.displayName: String
    get() = when (this) {
        is Gesture.Custom -> name
        else -> kind?.let { "${it.emoji} ${it.label}" } ?: "Armed"
    }

data class GestureConfig(
    val armHoldMs: Long = 400,        // hold an open palm this long to arm
    val armMaxDrift: Float = 0.12f,   // …while the wrist stays within this (raising your hand doesn't arm)
    val armedWindowMs: Long = 5000,   // stays armed this long after the last gesture
    val knobStepDeg: Double = 15.0,   // degrees of wrist twist per volume step
    val swipeMinDx: Float = 0.22f,    // fraction of frame width
    val swipeMaxDy: Float = 0.15f,
    val verticalSwipes: Boolean = true,
    val swipeMinDy: Float = 0.20f,    // fraction of frame height (frame is 3:4 portrait)
    val swipeMaxDx: Float = 0.15f,
    val swipeWindowMs: Long = 350,
    val swipeCooldownMs: Long = 700,
    val swipeArmGuardMs: Long = 150,  // ignore motion right after arming
    val exitHoldMs: Long = 1200,      // hold a fist this long to leave gesture mode
    val thumbsHoldMs: Long = 500,
    val pinchHoldMs: Long = 120,      // fingers touching this long = one tap (release to tap again)
    val pinchRatio: Float = 0.25f,    // thumb tip ↔ index tip closer than this × palm size = touching
    val pointHoldMs: Long = 450,
    val vSignHoldMs: Long = 450,
    /** Point / V / pinch only count while armed (keeps everyday hand movement from triggering). */
    val requireArmForPoses: Boolean = true,
    /** true for raw front-camera frames (the camera sees you mirrored). Flip if directions feel reversed. */
    val mirrored: Boolean = true,
    val openRatio: Float = 1.65f,     // fingertip→wrist / knuckle→wrist above this = finger straight
    val curledRatio: Float = 1.25f,   // below this = finger fully curled
    val customHoldMs: Long = 400,     // hold a recorded pose this long to fire it
    val customCooldownMs: Long = 1000, // …then not again (any custom pose) for this long
    val customMaxDrift: Float = 0.08f, // a recorded pose must be held still (not mid-motion)
    val customSwipeWaitMs: Long = 1200, // with recorded motions, a swipe waits ≤ this for its stroke to end
    val circleStepDeg: Float = 300f,  // air circle: one step per this much fingertip rotation
    val circleSwipeWaitMs: Long = 400, // a swipe waits ≤ this while an air circle is turning
    val seqCooldownMs: Long = 1200,   // after a recorded sequence fires
    val seqDeferMs: Long = 600,       // a built-in that may be part of a sequence waits ≤ this
) {
    companion object {
        /** 0 = strict (fewer accidents), 1 = normal, 2 = relaxed (snappier, easier to trigger). */
        fun forSensitivity(level: Int, mirrored: Boolean): GestureConfig = when (level) {
            0 -> GestureConfig(
                mirrored = mirrored, armHoldMs = 550, swipeMinDx = 0.28f, swipeMinDy = 0.26f,
                pinchHoldMs = 180, pointHoldMs = 650, vSignHoldMs = 650, thumbsHoldMs = 700, exitHoldMs = 1500,
                customHoldMs = 550,
            )
            2 -> GestureConfig(
                mirrored = mirrored, armHoldMs = 300, swipeMinDx = 0.17f, swipeMinDy = 0.16f, swipeMaxDy = 0.18f,
                swipeMaxDx = 0.18f, pinchHoldMs = 80, pointHoldMs = 300, vSignHoldMs = 300, thumbsHoldMs = 380,
                knobStepDeg = 12.0, swipeCooldownMs = 500, customHoldMs = 300,
            )
            else -> GestureConfig(mirrored = mirrored)
        }
    }
}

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
        val open = cfg.openRatio
        val curl = cfg.curledRatio
        val extended = r.count { it > open }
        val curled = r.count { it < curl }
        val thumbAway = d(h[4], h[5]) > 0.55f * palm
        val thumbUp = h[4].y < h[3].y && h[3].y < h[2].y && (h[5].y - h[4].y) > 0.5f * palm
        val thumbDown = h[4].y > h[3].y && h[3].y > h[2].y && (h[4].y - h[5].y) > 0.5f * palm
        // Touching tips, with middle/ring/pinky NOT curled (rules out a fist, where the thumb lies on the index).
        val pinch = d(h[4], h[8]) < cfg.pinchRatio * palm && r[1] >= curl && r[2] >= curl && r[3] >= curl
        return when {
            pinch -> Pose.PINCH
            extended == 4 -> Pose.OPEN
            curled == 4 && thumbUp -> Pose.THUMBS_UP
            curled == 4 && thumbDown -> Pose.THUMBS_DOWN
            curled == 4 -> Pose.FIST
            r[0] > open && r[1] < curl && r[2] < curl && r[3] < curl -> Pose.POINT
            r[0] > open && r[1] > open && r[2] < curl && r[3] < curl -> Pose.V_SIGN
            // Claw = every finger half-bent, thumb apart (like gripping a knob).
            r.all { it >= curl && it <= open + 0.1f } && thumbAway -> Pose.CLAW
            else -> Pose.OTHER
        }
    }

    /** Hand roll angle: index knuckle → pinky knuckle. Stable while fingers curl. */
    fun rollAngle(h: List<P>): Double = atan2((h[17].y - h[5].y).toDouble(), (h[17].x - h[5].x).toDouble())
}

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
    val swipeDy: Float = 0f,
    /** Closest recorded pose this frame (null when none recorded / no hand). */
    val customPose: CustomPoseMatch? = null,
    /** Why the closest recorded pose can't fire right now (built-in pose wins, needs arming…), or null. */
    val customBlocked: String? = null,
    val customHeldMs: Long = 0,
    /** Last finished stroke's best recorded motion (sticky until the next stroke). */
    val customMotion: CustomMotionMatch? = null,
    val strokeActive: Boolean = false,
    /** Recorded sequences (null when none exist). */
    val sequence: SeqDiag? = null,
    /** Air circle: accumulated rotation (+ = clockwise for you), radius vs minimum, steps so far. */
    val dialDeg: Float = 0f,
    val dialRadius: Float = 0f,
    val dialMinRadius: Float = 0f,
    val dialSteps: Int = 0,
)

/** Debug readout for recorded sequences: last check's best match and the matcher's cost. */
data class SeqDiag(
    val best: String?,
    val distance: Float,
    val threshold: Float,
    /** Runner-up score / best score − 1 (scores = distance / own threshold); +∞ with one candidate. */
    val margin: Float,
    val bufferFrames: Int,
    val bufferMs: Long,
    val checks: Long,
    val checkNanos: Long,
    val maxCheckNanos: Long,
    val deferred: String?,
    val lastFired: String?,
)

/**
 * Frame-by-frame state machine. Pure Kotlin (no Android, no allocation-heavy work, no I/O) so it
 * can be unit-tested and runs in well under a millisecond on the camera thread.
 *
 *   open palm (hold, still) → ARMED (buzz)
 *   claw + twist            → Knob(+1/-1) per [GestureConfig.knobStepDeg]          (armed)
 *   open palm + swipe       → Swipe(LEFT/RIGHT/UP/DOWN)                             (armed)
 *   pinch tap / ☝ / ✌      → Pinch / Point / Victory                               (armed)
 *   👍 / 👎 (hold)          → ThumbsUp / ThumbsDown                                 (any time)
 *   fist (hold)             → Exit                                                  (any time)
 *   ☝ + draw circles        → Circle(+1/-1) per [GestureConfig.circleStepDeg]        (armed)
 *   recorded sequence       → Custom (beats the built-ins it contains; see [SequenceMatcher])
 */
class GestureEngine(
    private val cfg: GestureConfig = GestureConfig(),
    private val onDiag: ((GestureDiag) -> Unit)? = null,
    /** Your recorded gestures; read every frame so edits apply live. Empty = zero extra work. */
    private val customs: () -> CustomLibrary = { CustomLibrary.EMPTY },
    private val emit: (Gesture) -> Unit,
) {
    private var pose = Pose.OTHER
    private var poseSince = 0L
    private var poseFired = false
    private var poseAnchor: P? = null
    private var armedUntil = 0L
    private var armedAt = 0L

    private var lastAngle: Double? = null
    private var knobAccum = 0.0

    private val track = ArrayDeque<Pair<Long, P>>()
    private var lastSwipe = 0L

    @Volatile private var disarmRequested = false

    // Custom poses
    private var lib: CustomLibrary = CustomLibrary.EMPTY
    private var cMatch: CustomPoseMatch? = null
    private var cBlocked: String? = null
    private var cId: String? = null
    private var cSince = 0L
    private var cSeen = 0L
    private var cFired = false
    private var cAnchor: P? = null
    private var cLastFire = -1_000_000L
    // Custom motions
    private val strokes = StrokeTracker()
    private var pendingSwipe: Dir? = null
    private var pendingAt = 0L
    private var lastMotion: CustomMotionMatch? = null
    private var tipAnchor: P? = null
    private var strokeSpoiled = false
    private var pendingWaitMs = 0L
    // Air circle
    private val dial = AirDial(mirrored = cfg.mirrored, stepDeg = cfg.circleStepDeg)
    private var lastPointAt = Long.MIN_VALUE / 2
    private var dialPending = 0
    private var dialPendingAt = 0L
    private var dialStrokeSteps = 0
    // Recorded sequences (matcher exists only while at least one sequence is saved)
    private var seq: SequenceMatcher? = null
    private var deferred: Gesture? = null
    private var deferredUntil = 0L
    private var lastSeq: String? = null
    private var seqFiredAt = Long.MIN_VALUE / 2

    /** Thread-safe: drops the armed state on the next frame (a mapped "Disarm" target calls this). */
    fun disarm() { disarmRequested = true }

    fun onFrame(hand: List<P>?, t: Long) {
        step(hand, t)
        onDiag?.invoke(diag(hand, t))
    }

    private fun diag(hand: List<P>?, t: Long): GestureDiag {
        val ok = hand != null && hand.size >= 21
        val two = track.size >= 2
        return GestureDiag(
            handVisible = ok,
            pose = if (ok) pose else Pose.OTHER,
            heldMs = if (ok) t - poseSince else 0,
            fingerRatios = if (ok) Poses.fingerRatios(hand!!) else emptyList(),
            rollDeg = if (ok) Math.toDegrees(Poses.rollAngle(hand!!)) else 0.0,
            armedMsLeft = (armedUntil - t).coerceAtLeast(0),
            knobAccumDeg = Math.toDegrees(knobAccum),
            swipeDx = if (two) track.last().second.x - track.first().second.x else 0f,
            swipeDy = if (two) track.last().second.y - track.first().second.y else 0f,
            customPose = if (ok) cMatch else null,
            customBlocked = if (ok) cBlocked else null,
            customHeldMs = if (ok && cId != null) t - cSince else 0,
            customMotion = lastMotion,
            strokeActive = strokes.moving,
            sequence = seq?.let { m ->
                SeqDiag(m.best?.name, m.bestDistance, m.bestThreshold, m.bestMargin, m.size, m.spanMs,
                    m.checks, m.checkNanos, m.maxCheckNanos, deferred?.displayName, lastSeq)
            },
            dialDeg = dial.accumDeg,
            dialRadius = dial.radius,
            dialMinRadius = dial.minRadius,
            dialSteps = dial.steps,
        )
    }

    private fun fire(g: Gesture, t: Long, keepArmed: Boolean) {
        poseFired = true
        if (keepArmed) armedUntil = t + cfg.armedWindowMs
        out(g, t)
    }

    /**
     * Emit a built-in discrete gesture — unless a recorded sequence is plausibly in progress (its
     * first part matches the recent frames): then hold it ≤ [GestureConfig.seqDeferMs], dropped if
     * the sequence fires (the fist at the end of a pump must not also exit gesture mode).
     */
    private fun out(g: Gesture, t: Long) {
        val m = seq
        deferred?.let { emit(it); deferred = null } // an older deferred one goes first
        if (m != null && m.plausible(t, t < armedUntil, lib.sequences)) {
            deferred = g; deferredUntil = t + cfg.seqDeferMs
        } else emit(g)
    }

    private fun flushDeferred(t: Long) {
        val d = deferred ?: return
        if (t >= deferredUntil) { deferred = null; emit(d) }
    }

    /** Feed the sequence matcher; true if a recorded sequence fired (the frame is consumed). */
    private fun sequences(hand: List<P>?, t: Long): Boolean {
        if (!lib.hasSequences) { if (seq != null) { seq = null; deferred?.let { emit(it) }; deferred = null }; return false }
        val m = seq ?: SequenceMatcher(cooldownMs = cfg.seqCooldownMs).also { seq = it }
        m.feed(hand, t)
        val hit = m.check(t, t < armedUntil, lib.sequences) ?: return false
        deferred = null
        pendingSwipe = null
        track.clear()
        poseFired = true // the pose you ended on doesn't also fire (fist → exit, open palm → arm)
        strokes.reset(); strokeSpoiled = false
        cFired = true; cLastFire = t
        dial.reset(); dialPending = 0; dialStrokeSteps = 0
        if (t < armedUntil) armedUntil = t + cfg.armedWindowMs
        lastSeq = hit.gesture.name
        seqFiredAt = t
        emit(Gesture.Custom(hit.gesture.id, hit.gesture.name, motion = true))
        return true
    }

    private fun step(hand: List<P>?, t: Long) {
        if (disarmRequested) {
            disarmRequested = false
            armedUntil = 0
            poseSince = t // an open palm must be held again to re-arm
            poseFired = false
            track.clear()
            strokes.reset()
            strokeSpoiled = false
            pendingSwipe = null
            dial.reset(); dialPending = 0; dialStrokeSteps = 0
        }
        lib = customs()
        if (sequences(hand, t)) return
        flushDeferred(t)
        if (dialPending != 0 && t - dialPendingAt > DIAL_PENDING_MS) flushDial()
        if (hand == null || hand.size < 21) {
            pose = Pose.OTHER
            lastAngle = null
            track.clear()
            cMatch = null; cId = null; cBlocked = null
            dial.reset()
            // A swipe often ends with the hand leaving the frame: that also ends its stroke.
            val s = strokes.feed(t, null)
            if (s != null) strokeEnded(s, t) else flushSwipe(t)
            return
        }
        val p = Poses.classify(hand, cfg)
        val wrist = hand[0]
        if (p != pose) {
            pose = p
            poseSince = t
            // The pose you settle into right after a recorded sequence is part of it (no fist → exit).
            poseFired = t - seqFiredAt < SEQ_SETTLE_MS
            poseAnchor = wrist
            tipAnchor = hand[8]
        }
        val armed = t < armedUntil

        // Arming needs a still palm: re-anchor the hold timer if the wrist drifts (raising your hand).
        if (p == Pose.OPEN && !armed) {
            val a = poseAnchor
            if (a == null || abs(wrist.x - a.x) > cfg.armMaxDrift || abs(wrist.y - a.y) > cfg.armMaxDrift) {
                poseAnchor = wrist
                poseSince = t
            }
        }
        // ☝ must be held still (drawing an air circle doesn't fire it); with recorded motions, ✌ / pinch too.
        if (armed && (p == Pose.POINT || (lib.hasMotions && (p == Pose.V_SIGN || p == Pose.PINCH)))) {
            val a = tipAnchor
            if (a == null || CustomMath.dist(a, hand[8]) > cfg.customMaxDrift) { tipAnchor = hand[8]; poseSince = t }
        }
        val held = t - poseSince

        // Deliberate hold-poses work any time.
        if (!poseFired) when {
            p == Pose.FIST && held >= cfg.exitHoldMs -> { fire(Gesture.Exit, t, false); return }
            p == Pose.THUMBS_UP && held >= cfg.thumbsHoldMs -> { fire(Gesture.ThumbsUp, t, armed); return }
            p == Pose.THUMBS_DOWN && held >= cfg.thumbsHoldMs -> { fire(Gesture.ThumbsDown, t, armed); return }
            p == Pose.OPEN && !armed && held >= cfg.armHoldMs -> {
                armedUntil = t + cfg.armedWindowMs
                armedAt = t
                track.clear()
                emit(Gesture.Armed)
                return
            }
        }
        val posesOk = armed || !cfg.requireArmForPoses
        if (posesOk && !poseFired) when {
            p == Pose.PINCH && held >= cfg.pinchHoldMs -> { fire(Gesture.Pinch, t, true); spoilStroke(); return }
            p == Pose.POINT && held >= cfg.pointHoldMs -> { fire(Gesture.Point, t, true); spoilStroke(); return }
            p == Pose.V_SIGN && held >= cfg.vSignHoldMs -> { fire(Gesture.Victory, t, true); spoilStroke(); return }
        }
        if (lib.hasPoses && customPose(hand, p, armed, t)) return
        else if (!lib.hasPoses) { cMatch = null; cId = null; cBlocked = null }
        if (lib.hasMotions && armed && t - armedAt >= cfg.swipeArmGuardMs) {
            strokeEnded(strokes.feed(t, hand[8]), t)
        } else if (!armed) {
            strokes.reset(); strokeSpoiled = false; flushSwipe(t)
        }
        if (pendingSwipe != null && t - pendingAt > pendingWaitMs) flushSwipe(t)
        if (!armed) { dial.reset(); flushDial(); dialStrokeSteps = 0; return }

        // Air circle: point and draw circles with the fingertip (a short pose flicker doesn't reset it).
        if (p == Pose.POINT) {
            lastPointAt = t
            val step = dial.feed(hand[8], CustomMath.dist(hand[0], hand[9]), t)
            if (step != 0) circleStep(step, t)
        } else if (t - lastPointAt > DIAL_GRACE_MS) {
            dial.reset(); dialStrokeSteps = 0
        }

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
                    spoilStroke() // a twist is not a drawn shape
                    knobAccum -= dir * step
                    armedUntil = t + cfg.armedWindowMs
                }
            }
            lastAngle = a
        } else {
            lastAngle = null
            knobAccum = 0.0
        }

        // Swipe: fast move with an open palm.
        if (p == Pose.OPEN && t - armedAt >= cfg.swipeArmGuardMs) {
            track.addLast(t to wrist)
            while (track.isNotEmpty() && t - track.first().first > cfg.swipeWindowMs) track.removeFirst()
            val start = track.first().second
            val dx = wrist.x - start.x
            val dy = wrist.y - start.y
            if (t - lastSwipe > cfg.swipeCooldownMs) {
                val dir = when {
                    abs(dx) >= cfg.swipeMinDx && abs(dy) <= cfg.swipeMaxDy -> {
                        val userRight = if (cfg.mirrored) dx < 0 else dx > 0
                        if (userRight) Dir.RIGHT else Dir.LEFT
                    }
                    cfg.verticalSwipes && abs(dy) >= cfg.swipeMinDy && abs(dx) <= cfg.swipeMaxDx ->
                        if (dy < 0) Dir.UP else Dir.DOWN // image y grows downward; mirroring doesn't flip y
                    else -> null
                }
                if (dir != null) {
                    // With recorded motions, wait for the stroke to finish: a custom shape that
                    // matches beats the swipe (a circle contains swipe-like segments). Likewise
                    // while an air circle is turning.
                    val circling = dial.busy(t)
                    if (lib.hasMotions || circling) {
                        if (pendingSwipe == null) {
                            pendingSwipe = dir; pendingAt = t
                            pendingWaitMs = if (lib.hasMotions) cfg.customSwipeWaitMs else cfg.circleSwipeWaitMs
                        }
                    } else out(Gesture.Swipe(dir), t)
                    lastSwipe = t
                    track.clear()
                    armedUntil = t + cfg.armedWindowMs
                }
            }
        } else {
            track.clear()
        }
    }

    /**
     * Recorded static poses. Only considered when the frame is not a built-in pose (built-ins keep
     * priority: open palm arms, fist exits, …) — and a claw only while disarmed (armed claw = knob).
     * Hold [GestureConfig.customHoldMs] still, fires once per hold, then a cooldown.
     * @return true if it fired (the frame is consumed).
     */
    private fun customPose(hand: List<P>, p: Pose, armed: Boolean, t: Long): Boolean {
        val m = lib.matchPose(hand)
        cMatch = m
        val builtIn = p != Pose.OTHER && !(p == Pose.CLAW && !armed)
        // Hysteresis: once a pose is being held, allow a little more slack so jitter doesn't reset it.
        val limit = if (m != null && m.gesture.id == cId) m.threshold * 1.15f else m?.threshold ?: 0f
        val hit = m != null && !builtIn && m.distance <= limit
        cBlocked = when {
            m == null || m.distance > limit -> null
            builtIn -> "built-in ${p.name} wins"
            m.gesture.needsArm && !armed -> "needs arming"
            else -> null
        }
        if (!hit) {
            if (t - cSeen > CUSTOM_DROPOUT_MS) { cId = null; cFired = false }
            return false
        }
        val g = m!!.gesture
        val wrist = hand[0]
        if (g.id != cId) {
            cId = g.id; cSince = t; cFired = false; cAnchor = wrist
        } else {
            val a = cAnchor
            if (a == null || CustomMath.dist(a, wrist) > cfg.customMaxDrift) { cAnchor = wrist; cSince = t }
        }
        cSeen = t
        if (cFired || t - cSince < cfg.customHoldMs || t - cLastFire < cfg.customCooldownMs) return false
        if (g.needsArm && !armed) return false
        cFired = true
        cLastFire = t
        if (armed) armedUntil = t + cfg.armedWindowMs
        emit(Gesture.Custom(g.id, g.name, motion = false))
        return true
    }

    /** A fingertip stroke finished (or the hand left): recorded motion beats a pending swipe. */
    private fun strokeEnded(s: Stroke?, t: Long) {
        if (s == null) return
        val spoiled = strokeSpoiled
        strokeSpoiled = false
        val m = if (spoiled) null else lib.matchMotion(s)
        if (m != null) lastMotion = m
        if (m != null && m.matches) {
            pendingSwipe = null
            dialPending = 0 // your recorded shape beats the built-in air circle step
            poseFired = true // holding the finger still afterwards doesn't also fire ☝
            armedUntil = t + cfg.armedWindowMs
            emit(Gesture.Custom(m.gesture.id, m.gesture.name, motion = true))
        } else { flushDial(); flushSwipe(t) }
        dialStrokeSteps = 0
    }

    /**
     * One air-circle step. With recorded motions, the first step of a stroke waits for the stroke to
     * end (a recorded circle that matches wins); a second step proves it's the dial and flushes both.
     */
    private fun circleStep(step: Int, t: Long) {
        armedUntil = t + cfg.armedWindowMs
        poseFired = true // stopping on ☝ after circling doesn't also fire Point
        pendingSwipe = null // a circle is not a swipe
        track.clear()
        if (lib.hasMotions && dialStrokeSteps == 0 && dialPending == 0) {
            dialPending = step; dialPendingAt = t; dialStrokeSteps = 1
            return
        }
        flushDial()
        dialStrokeSteps++
        spoilStroke()
        emit(Gesture.Circle(step))
    }

    private fun flushDial() {
        val d = dialPending
        if (d == 0) return
        dialPending = 0
        emit(Gesture.Circle(d))
    }

    private fun spoilStroke() { if (strokes.moving) strokeSpoiled = true }

    private fun flushSwipe(t: Long) {
        val d = pendingSwipe ?: return
        pendingSwipe = null
        out(Gesture.Swipe(d), t)
        if (t < armedUntil) armedUntil = t + cfg.armedWindowMs
    }

    private companion object {
        const val CUSTOM_DROPOUT_MS = 150L
        const val DIAL_GRACE_MS = 150L
        const val SEQ_SETTLE_MS = 500L
        const val DIAL_PENDING_MS = 1_200L
    }
}
