/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.cursor

import kotlin.math.hypot

/** What the agent is about to do at the target (picks the cursor's after-effect). */
enum class ActKind {
    TAP, LONG_PRESS, TYPE, SUBMIT, SCROLL_UP, SCROLL_DOWN, SCROLL_LEFT, SCROLL_RIGHT, DRAG;

    /** A finger stroke (the cursor travels it, leaving a trail) rather than a press. */
    val stroke: Boolean get() = this == SCROLL_UP || this == SCROLL_DOWN || this == SCROLL_LEFT || this == SCROLL_RIGHT || this == DRAG
}

enum class CursorState { HIDDEN, MOVING, LABEL, ACTING, RIPPLE, IDLE, HIDING }

/**
 * The agent cursor's state machine (FR-31), pure Kotlin so it is JVM-tested; the overlay just draws
 * [x]/[y]/[alpha]/[label]… and asks for frames only while [needsFrames].
 *
 *     HIDDEN → MOVING (Fitts glide) → LABEL (arrived, label shown) → ACTING → RIPPLE (tap ripple /
 *     stroke trail) → IDLE (static: no frames, one wake-up) → HIDING (fade) → HIDDEN (detached)
 *
 * With the animator scale at 0 everything jumps: no travel delay, no ripple, no fade.
 * Allocation-free: every call only writes fields.
 */
class CursorController(
    var screenW: Int,
    var screenH: Int,
    private val animatorScale: AnimatorScale = AnimatorScale { 1f },
) {
    var state = CursorState.HIDDEN; private set
    var x = 0f; private set
    var y = 0f; private set
    var alpha = 0f; private set
    var label: String = ""; private set
    var kind = ActKind.TAP; private set
    var failed = false; private set
    /** Label pill to the left of the pointer (near the right edge). */
    var labelOnLeft = false; private set
    /** 0..1 through the ripple / stroke after-effect. */
    var effect = 0f; private set
    /** Bumped whenever what the pointer looks like changes (label, kind, result): the view redraws. */
    var look = 0; private set
    /** Air cursor: follows [place] and never hides by itself. */
    var pinned = false
    /** Pinned pointer is pressed (pinch held). */
    var pressed = false
        set(v) { if (field != v) { field = v; look++ } }
    /** 0..1 hold progress shown as a ring while pressed (long-press feedback). */
    var hold = 0f

    // Stroke trail: last [TRAIL] positions, oldest first.
    val trail = FloatArray(TRAIL * 2)
    var trailCount = 0; private set

    private var animOn = true
    private var fromX = 0f; private var fromY = 0f; private var fromAlpha = 0f
    private var toX = 0f; private var toY = 0f
    private var phaseAt = 0L
    private var travelMs = 0L
    private var idleSince = 0L

    val attached: Boolean get() = state != CursorState.HIDDEN

    /** An animation is running: draw every vsync. Static states (LABEL, ACTING, IDLE) need none. */
    val needsFrames: Boolean get() = state == CursorState.MOVING || state == CursorState.RIPPLE || state == CursorState.HIDING

    /** When a static cursor must be looked at again (the idle hide), or null. */
    fun nextWakeAt(): Long? = if (state == CursorState.IDLE && !pinned) idleSince + IDLE_HIDE_MS else null

    /**
     * Glide to ([tx], [ty]) — a target [targetPx] across — showing [label]. Returns the travel time
     * (Fitts), which the caller waits before acting (0 = act now).
     */
    fun moveTo(tx: Float, ty: Float, targetPx: Float, label: String, kind: ActKind, now: Long): Long {
        animOn = animatorScale.get() > 0f
        if (state == CursorState.HIDDEN) {
            x = screenW / 2f; y = screenH * ENTRY_Y; alpha = 0f
        }
        fromX = x; fromY = y; fromAlpha = alpha
        toX = tx; toY = ty
        if (this.label !== label || this.kind != kind || failed) look++
        this.label = label; this.kind = kind; failed = false
        labelOnLeft = tx > screenW * 0.6f
        trailCount = 0; effect = 0f
        travelMs = Fitts.durationMs(hypot(tx - x, ty - y), targetPx, animatorScale.get())
        phaseAt = now
        if (!animOn || travelMs == 0L) arrive() else state = CursorState.MOVING
        return travelMs
    }

    /** The act is being dispatched now. */
    fun act(now: Long) {
        if (state == CursorState.MOVING) arrive()
        if (state == CursorState.LABEL) { state = CursorState.ACTING; phaseAt = now }
    }

    /** The act finished: ripple (or trail), then idle. */
    fun done(ok: Boolean, now: Long) {
        if (state == CursorState.MOVING) arrive()
        if (state != CursorState.LABEL && state != CursorState.ACTING) return
        if (!ok) { failed = true; look++ }
        phaseAt = now
        if (animOn) {
            state = CursorState.RIPPLE; effect = 0f
            if (kind.stroke) { trailCount = 0; pushTrail(x, y) }
        } else toIdle(now)
    }

    /** Air cursor: put the pointer at ([px], [py]) right now (rendered every vsync by the caller). */
    fun place(px: Float, py: Float, now: Long) {
        if (state == CursorState.HIDDEN || state == CursorState.HIDING) { alpha = 1f; if (label.isNotEmpty()) { label = ""; look++ } }
        x = px; y = py
        if (pressed && kind == ActKind.DRAG) pushTrail(px, py)
        state = CursorState.IDLE
        idleSince = now
    }

    /** Start / clear the air cursor's drag trail. */
    fun dragging(on: Boolean) {
        kind = if (on) ActKind.DRAG else ActKind.TAP
        trailCount = 0
        look++
    }

    /** Remove at once (kill switch, service gone, stop). */
    fun hideNow() {
        state = CursorState.HIDDEN; alpha = 0f; trailCount = 0; pinned = false; pressed = false; hold = 0f
    }

    /** Advance to [now]; returns [needsFrames]. */
    fun frame(now: Long): Boolean {
        val dt = now - phaseAt
        when (state) {
            CursorState.MOVING -> if (dt >= travelMs) arrive() else {
                val u = Ease.standard(dt.toFloat() / travelMs)
                x = fromX + (toX - fromX) * u
                y = fromY + (toY - fromY) * u
                alpha = fromAlpha + (1f - fromAlpha) * (dt.toFloat() / (travelMs * FADE_IN_SHARE)).coerceAtMost(1f)
            }
            CursorState.RIPPLE -> {
                effect = (dt.toFloat() / RIPPLE_MS).coerceIn(0f, 1f)
                if (kind.stroke) {
                    val u = Ease.standard(effect)
                    x = toX + strokeDx() * u
                    y = toY + strokeDy() * u
                    pushTrail(x, y)
                }
                if (dt >= RIPPLE_MS) toIdle(now)
            }
            CursorState.IDLE -> if (!pinned && now - idleSince >= IDLE_HIDE_MS) {
                if (animOn) { state = CursorState.HIDING; phaseAt = now; fromAlpha = alpha } else hideNow()
            }
            CursorState.HIDING -> if (dt >= HIDE_MS) hideNow() else alpha = fromAlpha * (1f - dt.toFloat() / HIDE_MS)
            else -> Unit
        }
        return needsFrames
    }

    private fun arrive() {
        x = toX; y = toY; alpha = 1f
        state = CursorState.LABEL
    }

    private fun toIdle(now: Long) {
        state = CursorState.IDLE
        idleSince = now
        effect = 1f
    }

    /** The finger's travel for a stroke: "scroll down" (see more below) drags the content up. */
    private fun strokeDx(): Float = when (kind) {
        ActKind.SCROLL_LEFT -> -screenW * STROKE_SHARE
        ActKind.SCROLL_RIGHT -> screenW * STROKE_SHARE
        else -> 0f
    }.let { (toX + it).coerceIn(0f, screenW - 1f) - toX }

    private fun strokeDy(): Float = when (kind) {
        ActKind.SCROLL_DOWN -> -screenH * STROKE_SHARE
        ActKind.SCROLL_UP -> screenH * STROKE_SHARE
        else -> 0f
    }.let { (toY + it).coerceIn(0f, screenH - 1f) - toY }

    private fun pushTrail(px: Float, py: Float) {
        if (trailCount == TRAIL) { System.arraycopy(trail, 2, trail, 0, (TRAIL - 1) * 2); trailCount-- }
        trail[trailCount * 2] = px; trail[trailCount * 2 + 1] = py
        trailCount++
    }

    companion object {
        const val RIPPLE_MS = 320L
        const val IDLE_HIDE_MS = 1_200L
        const val HIDE_MS = 160L
        const val TRAIL = 14
        /** Where a fresh cursor comes from: just above Skynet's task card. */
        const val ENTRY_Y = 0.86f
        private const val FADE_IN_SHARE = 0.4f
        private const val STROKE_SHARE = 0.22f
    }
}

/** The phone's animator duration scale (0 = animations off). A fun interface: no boxing per read. */
fun interface AnimatorScale { fun get(): Float }

/** Skynet's standard easing (cubic-bezier 0.2, 0, 0, 1 — the same curve as Motion.EASE), allocation-free. */
object Ease {
    fun standard(t: Float): Float = bezier(t.coerceIn(0f, 1f), 0.2f, 0f, 0f, 1f)

    /** y for x = [t] on a cubic bezier from (0,0) to (1,1) with control points (x1,y1), (x2,y2). */
    fun bezier(t: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
        if (t <= 0f) return 0f
        if (t >= 1f) return 1f
        var s = t
        repeat(8) { // Newton on x(s) = t
            val x = curve(s, x1, x2) - t
            val dx = slope(s, x1, x2)
            if (kotlin.math.abs(x) < 1e-4f) return curve(s, y1, y2)
            if (kotlin.math.abs(dx) < 1e-6f) return@repeat
            s = (s - x / dx).coerceIn(0f, 1f)
        }
        return curve(s, y1, y2)
    }

    private fun curve(s: Float, p1: Float, p2: Float): Float {
        val u = 1f - s
        return 3f * u * u * s * p1 + 3f * u * s * s * p2 + s * s * s
    }

    private fun slope(s: Float, p1: Float, p2: Float): Float {
        val u = 1f - s
        return 3f * u * u * p1 + 6f * u * s * (p2 - p1) + 3f * s * s * (1f - p2)
    }
}
