/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import com.skynet.jarvis.ui.cursor.AirSource
import com.skynet.jarvis.ui.cursor.OneEuro2D
import com.skynet.jarvis.ui.cursor.PointerPredictor
import kotlin.math.abs
import kotlin.math.hypot

/** What the air cursor asks the phone to do, in screen pixels. */
sealed interface AirEvent {
    data class Tap(val x: Float, val y: Float) : AirEvent
    data class LongPress(val x: Float, val y: Float) : AirEvent
    /** [afterHold]: the pinch was held still first (long-press-drag: move an icon, select text). */
    data class DragStart(val x: Float, val y: Float, val afterHold: Boolean) : AirEvent
    data class DragMove(val x: Float, val y: Float) : AirEvent
    data class DragEnd(val x: Float, val y: Float) : AirEvent
    /** Two fingers moved [dir] (the screen is swiped the same way). */
    data class Scroll(val dir: Dir, val x: Float, val y: Float) : AirEvent
    data object Exit : AirEvent
}

data class AirConfig(
    /** Thumb tip ↔ index tip closer than this × palm = pinched… */
    val pinchOn: Float = 0.25f,
    /** …and released only beyond this (hysteresis: jitter never double-taps). */
    val pinchOff: Float = 0.42f,
    val longPressMs: Long = 400,
    /** Pinched pointer must move this share of the shorter screen side to become a drag. */
    val dragSlop: Float = 0.03f,
    /** Two-finger travel per scroll step, as a share of the screen height. */
    val scrollStep: Float = 0.12f,
    val fistExitMs: Long = 300,
    /** No hand for this long leaves the air cursor. */
    val lostExitMs: Long = 3_000,
    /** A pinch taps where the pointer was this long before the fingers met (pinching drags the tip). */
    val tapLookbackMs: Long = 100,
)

/**
 * The air cursor's hand reader (FR-34). Pure Kotlin, camera thread, a few µs per frame:
 *
 *     ☝ index fingertip      → pointer (PointerMapper → 1€ filter → PointerPredictor for 60 fps)
 *     pinch, release < 400 ms → Tap at the pointer (where it was just before the fingers met)
 *     pinch held ≥ 400 ms     → LongPress on release
 *     pinch and move          → DragStart / DragMove… / DragEnd (afterHold = long-press-drag)
 *     ✌ moved up / down       → Scroll per [AirConfig.scrollStep] (pointer frozen)
 *     ✊ held 300 ms           → Exit (also after [AirConfig.lostExitMs] without a hand)
 *
 * Finger states reuse [Poses.fingerRatios] with the gesture engine's open / curled thresholds.
 */
class AirPointer(
    private val mapper: PointerMapper,
    private val cfg: AirConfig = AirConfig(),
    private val gesture: GestureConfig = GestureConfig(),
    override val predictor: PointerPredictor = PointerPredictor(),
    private val emit: (AirEvent) -> Unit,
) : AirSource {
    private val filter = OneEuro2D()
    private val slopPx = cfg.dragSlop * minOf(mapper.screenW, mapper.screenH)
    private val stepPx = cfg.scrollStep * mapper.screenH

    var x = mapper.screenW / 2f; private set
    var y = mapper.screenH / 2f; private set
    @Volatile override var visible = false; private set
    @Volatile override var pressed = false; private set
    @Volatile override var dragging = false; private set
    /** 0..1 towards a long-press while pinched (the cursor draws it as a ring). */
    @Volatile override var holdProgress = 0f; private set
    var exited = false; private set

    private var lostSince = NONE
    private var fistSince = NONE
    private var pressAt = 0L
    private var pressX = 0f; private var pressY = 0f
    private var originX = 0f; private var originY = 0f
    private var scrollAnchor = Float.NaN

    // Recent pointer positions for the tap look-back (ring buffer).
    private val histT = LongArray(HISTORY)
    private val histX = FloatArray(HISTORY)
    private val histY = FloatArray(HISTORY)
    private var histN = 0
    private var histHead = 0

    fun reset() {
        filter.reset(); predictor.reset()
        visible = false; pressed = false; dragging = false; holdProgress = 0f; exited = false
        lostSince = NONE; fistSince = NONE; scrollAnchor = Float.NaN; histN = 0
    }

    fun onFrame(hand: List<P>?, t: Long) {
        if (exited) return
        if (hand == null || hand.size < 21) { lost(t); return }
        lostSince = NONE
        visible = true
        val r = Poses.fingerRatios(hand)
        val open = gesture.openRatio
        val curl = gesture.curledRatio

        if (r[0] < curl && r[1] < curl && r[2] < curl && r[3] < curl) { // ✊
            if (fistSince == NONE) fistSince = t
            if (t - fistSince >= cfg.fistExitMs) exit()
            return
        }
        fistSince = NONE

        val two = r[0] > open && r[1] > open && r[2] < curl && r[3] < curl
        if (two && !pressed) { scroll(hand); return }
        scrollAnchor = Float.NaN

        val palm = CustomMath.dist(hand[0], hand[9]).coerceAtLeast(1e-4f)
        val gap = CustomMath.dist(hand[4], hand[8]) / palm
        val pinched = if (pressed) gap < cfg.pinchOff else gap < cfg.pinchOn

        mapper.map(hand[8].x, hand[8].y)
        filter.filter(mapper.x, mapper.y, t)
        val fx = filter.x; val fy = filter.y

        when {
            !pressed && pinched -> {
                pressed = true; dragging = false; pressAt = t
                lookBack(t - cfg.tapLookbackMs)
                originX = fx; originY = fy
                x = pressX; y = pressY
            }
            pressed && pinched -> {
                val dx = fx - originX; val dy = fy - originY
                if (!dragging && hypot(dx, dy) > slopPx) {
                    dragging = true
                    emit(AirEvent.DragStart(pressX, pressY, afterHold = t - pressAt >= cfg.longPressMs))
                }
                if (dragging) {
                    x = (pressX + dx).coerceIn(0f, mapper.screenW - 1f)
                    y = (pressY + dy).coerceIn(0f, mapper.screenH - 1f)
                    emit(AirEvent.DragMove(x, y))
                }
                holdProgress = if (dragging) 0f else ((t - pressAt).toFloat() / cfg.longPressMs).coerceAtMost(1f)
            }
            pressed -> { // released
                when {
                    dragging -> emit(AirEvent.DragEnd(x, y))
                    t - pressAt >= cfg.longPressMs -> emit(AirEvent.LongPress(pressX, pressY))
                    else -> emit(AirEvent.Tap(pressX, pressY))
                }
                pressed = false; dragging = false; holdProgress = 0f
                // Re-anchor the filter at the pointer so it doesn't jump after a drag.
                x = fx; y = fy
            }
            else -> { x = fx; y = fy; remember(t, fx, fy) }
        }
        predictor.add(t, x, y)
    }

    private fun scroll(hand: List<P>) {
        mapper.map((hand[8].x + hand[12].x) / 2f, (hand[8].y + hand[12].y) / 2f)
        val my = mapper.y
        if (scrollAnchor.isNaN()) { scrollAnchor = my; return }
        var d = my - scrollAnchor
        while (abs(d) >= stepPx) {
            val up = d < 0
            emit(AirEvent.Scroll(if (up) Dir.UP else Dir.DOWN, x, y))
            scrollAnchor += if (up) -stepPx else stepPx
            d = my - scrollAnchor
        }
    }

    private fun lost(t: Long) {
        visible = false
        if (pressed) { // the hand left mid-pinch: finish what it was doing, never leave a finger down
            if (dragging) emit(AirEvent.DragEnd(x, y))
            pressed = false; dragging = false; holdProgress = 0f
        }
        scrollAnchor = Float.NaN
        filter.reset()
        if (lostSince == NONE) lostSince = t
        if (t - lostSince >= cfg.lostExitMs) exit()
    }

    private fun exit() {
        if (exited) return
        if (pressed && dragging) emit(AirEvent.DragEnd(x, y))
        pressed = false; dragging = false; holdProgress = 0f
        exited = true
        emit(AirEvent.Exit)
    }

    private fun remember(t: Long, px: Float, py: Float) {
        histT[histHead] = t; histX[histHead] = px; histY[histHead] = py
        histHead = (histHead + 1) % HISTORY
        if (histN < HISTORY) histN++
    }

    /** Newest remembered position at or before [at] (else the oldest one, else the current pointer). */
    private fun lookBack(at: Long) {
        pressX = x; pressY = y
        for (k in 1..histN) {
            val i = (histHead - k + HISTORY) % HISTORY
            pressX = histX[i]; pressY = histY[i]
            if (histT[i] <= at) return
        }
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
        const val HISTORY = 8
    }
}
