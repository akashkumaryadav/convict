/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.WindowManager
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.exec.Source
import com.skynet.jarvis.ui.cursor.CursorOverlay

/**
 * The air cursor on the phone (FR-34, opt-in): map "Air cursor" to a gesture (Setup's switch maps
 * ☝ Point), then, armed, hold ☝ still to start it. The [AirPointer] reads each camera frame (camera
 * thread, at the camera's normal rate); the [CursorOverlay] draws the predicted pointer every vsync
 * (≈60 fps) only while your hand is in view; presses go through the accessibility service like any
 * synthetic touch (marked as our own, past the task card) and through the Coordinator's fast path
 * (logged; dropped right after a stop).
 *
 * Precedence while it is on: GestureService feeds frames ONLY to the air cursor, so swipes, air
 * circles, the knob, thumbs and recorded gestures are suspended; ✊ (300 ms) leaves the air cursor
 * (not gesture mode), as does losing your hand for 3 s. Back in gesture mode the engine is disarmed,
 * so an open palm must arm again.
 */
class AirCursor(
    private val ctx: Context,
    private val mirrored: Boolean,
    /** Display rotation (degrees) when the camera's frames were made upright. */
    private val cameraRotation: Int,
    private val onExit: () -> Unit,
) {
    private val main = Handler.createAsync(Looper.getMainLooper())
    @Volatile private var air: AirPointer? = null
    private var stroke: GestureDescription.StrokeDescription? = null
    private var lastX = 0f; private var lastY = 0f

    val active: Boolean get() = air != null

    /** Main thread. False without Skynet's accessibility service (nothing could be pressed). */
    fun start(): Boolean {
        val svc = JarvisAccessibilityService.instance ?: return false
        val b = svc.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
        val turn = (displayRotationDeg(ctx) - cameraRotation + 360) % 360
        val a = AirPointer(PointerMapper(b.width(), b.height(), mirrored = mirrored, rotationDeg = turn)) { e -> main.post { handle(e) } }
        if (!CursorOverlay.beginAir(a)) return false
        air = a
        DebugLog.log("AIR", "air cursor on (${b.width()}×${b.height()}, turn $turn°)")
        return true
    }

    /** Camera thread. */
    fun onFrame(hand: List<P>?, t: Long) {
        val a = air ?: return
        a.onFrame(hand, t)
        if (a.visible) CursorOverlay.airWake()
    }

    /** Main thread. */
    fun stop() {
        if (air == null) return
        air = null
        stroke?.let { s -> end(s, lastX, lastY) }
        stroke = null
        CursorOverlay.endAir()
        DebugLog.log("AIR", "air cursor off")
    }

    private fun handle(e: AirEvent) {
        if (air == null && e !is AirEvent.Exit) return
        val svc = JarvisAccessibilityService.instance ?: return
        if (e !is AirEvent.Exit && e !is AirEvent.DragMove && e !is AirEvent.DragEnd && !allowedHere(svc)) return
        val co = JarvisApp.graph.coordinator
        when (e) {
            is AirEvent.Tap -> co.fast(Source.GESTURE, "Air tap") { svc.tapAt(e.x, e.y) }
            is AirEvent.LongPress -> co.fast(Source.GESTURE, "Air long-press") { press(svc, e.x, e.y, LONG_PRESS_MS) }
            is AirEvent.Scroll -> co.fast(Source.GESTURE, "Air scroll ${e.dir.name.lowercase()}") {
                val h = svc.resources.displayMetrics.heightPixels.toFloat()
                val w = svc.resources.displayMetrics.widthPixels.toFloat()
                val fx = (e.x / w).coerceIn(0.1f, 0.9f)
                // Your two fingers moved up → swipe up (see more below), like a real finger.
                if (e.dir == Dir.UP) svc.swipe(fx, 0.70f, fx, 0.40f, SCROLL_MS) else svc.swipe(fx, 0.40f, fx, 0.70f, SCROLL_MS)
            }
            is AirEvent.DragStart -> co.fast(Source.GESTURE, "Air drag") {
                // Long-press-drag holds first so the app picks the item up.
                val s = GestureDescription.StrokeDescription(line(e.x, e.y, e.x, e.y), 0, if (e.afterHold) DRAG_HOLD_MS else SEGMENT_MS, true)
                stroke = s; lastX = e.x; lastY = e.y
                svc.dispatch(GestureDescription.Builder().addStroke(s).build(), if (e.afterHold) DRAG_HOLD_MS else SEGMENT_MS)
            }
            is AirEvent.DragMove -> {
                val s = stroke ?: return
                if (kotlin.math.hypot(e.x - lastX, e.y - lastY) < MIN_SEGMENT_PX) return
                val next = s.continueStroke(line(lastX, lastY, e.x, e.y), 0, SEGMENT_MS, true)
                stroke = next; lastX = e.x; lastY = e.y
                svc.dispatch(GestureDescription.Builder().addStroke(next).build(), SEGMENT_MS)
            }
            is AirEvent.DragEnd -> { stroke?.let { end(it, e.x, e.y) }; stroke = null }
            AirEvent.Exit -> { stop(); onExit() }
        }
    }

    private fun end(s: GestureDescription.StrokeDescription, x: Float, y: Float) {
        val svc = JarvisAccessibilityService.instance ?: return
        val last = s.continueStroke(line(lastX, lastY, x, y), 0, SEGMENT_MS, false)
        svc.dispatch(GestureDescription.Builder().addStroke(last).build(), SEGMENT_MS)
    }

    private fun press(svc: JarvisAccessibilityService, x: Float, y: Float, ms: Long) {
        svc.dispatch(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(line(x, y, x, y), 0, ms)).build(), ms)
    }

    private fun line(x0: Float, y0: Float, x1: Float, y1: Float) = Path().apply { moveTo(x0, y0); lineTo(x1, y1) }

    /**
     * The one gate for every air press.
     * TODO(WS1 FR-27/28): when `safety.ProtectedApps` lands, return
     * `!ProtectedApps.isProtected(svc.foregroundPackage)` (and say why once), exactly like Preflight
     * does for agent steps. Until then every app is allowed.
     */
    @Suppress("UNUSED_PARAMETER", "SameReturnValue")
    private fun allowedHere(svc: JarvisAccessibilityService): Boolean = true

    private companion object {
        const val LONG_PRESS_MS = 650L
        const val DRAG_HOLD_MS = 550L
        const val SEGMENT_MS = 40L
        const val SCROLL_MS = 220L
        const val MIN_SEGMENT_PX = 4f
    }
}

/** Display rotation in degrees (for [AirCursor]'s camera-rotation baseline). */
fun displayRotationDeg(ctx: Context): Int =
    (ctx.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: 0) * 90
