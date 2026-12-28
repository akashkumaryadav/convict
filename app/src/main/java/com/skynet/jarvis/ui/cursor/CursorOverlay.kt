/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.cursor

import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Choreographer
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.ui.neo.Neo

/** What the overlay reads each vsync while the air cursor is on (FR-34): written on the camera thread. */
interface AirSource {
    val predictor: PointerPredictor
    val visible: Boolean
    val pressed: Boolean
    val dragging: Boolean
    val holdProgress: Float
}

/**
 * The cursor's window (FR-31, FR-34): an accessibility overlay through the connected
 * [JarvisAccessibilityService] — NOT_TOUCHABLE and NOT_FOCUSABLE, so every real and synthetic touch
 * goes straight through and screen snapshots never see it. Added on first use, removed right after
 * the hide animation: when idle there is no window, no view and no animator (zero cost).
 *
 * Frames: a Choreographer callback only while [CursorController.needsFrames] (a glide, a ripple, a
 * fade) or the air cursor's hand is in view (capped at ~60 fps on 120 Hz panels); otherwise at most
 * one delayed wake-up for the idle hide. Gliding uses a hardware layer (the content doesn't change,
 * only its translation). Main thread only.
 */
object CursorOverlay {
    private val main = Handler(Looper.getMainLooper())
    val controller = CursorController(1, 1) { scale }

    private var scale = 1f
    private var wm: WindowManager? = null
    private var owner: JarvisAccessibilityService? = null
    private var root: FrameLayout? = null
    private var view: CursorView? = null
    private var looping = false
    private var lastRender = 0L
    private var air: AirSource? = null
    private var airDragging = false

    private val frame = Choreographer.FrameCallback { nanos -> com.skynet.jarvis.ui.FrameMonitor.cursorFrame(nanos); onFrame(nanos / 1_000_000) }
    private val wake = Runnable { onFrame(SystemClock.uptimeMillis()) }

    val showing: Boolean get() = root != null

    /** Glide to [bounds] (null = mid-screen) with [label]. Returns the travel time to wait before acting; 0 if no cursor. */
    fun moveTo(bounds: Rect?, label: String, kind: ActKind): Long {
        if (air != null) return 0 // the air cursor owns the pointer
        val v = attach() ?: return 0
        scale = animatorScale(v)
        val c = controller
        val tx = bounds?.exactCenterX() ?: (c.screenW / 2f)
        val ty = bounds?.exactCenterY() ?: (c.screenH / 2f)
        val size = bounds?.let { minOf(it.width(), it.height()).toFloat() } ?: Neo.dp(v.context, 48).toFloat()
        val travel = c.moveTo(tx, ty, size, label, kind, SystemClock.uptimeMillis())
        render()
        return travel
    }

    fun act() { controller.act(SystemClock.uptimeMillis()); render() }

    fun done(ok: Boolean) { controller.done(ok, SystemClock.uptimeMillis()); render() }

    // ── air cursor ──

    fun beginAir(src: AirSource): Boolean {
        val v = attach() ?: return false
        scale = animatorScale(v)
        air = src
        controller.pinned = true
        controller.place(controller.screenW / 2f, controller.screenH / 2f, SystemClock.uptimeMillis())
        render()
        return true
    }

    fun endAir() {
        if (air == null) return
        air = null
        controller.pressed = false; controller.hold = 0f
        if (airDragging) { controller.dragging(false); airDragging = false }
        controller.pinned = false
        render()
    }

    /** Thread-safe: a camera frame arrived; make sure the vsync loop runs. */
    fun airWake() { if (!looping) main.post { if (air != null) render() } }

    /** Kill switch / stop / service gone: no window, immediately. */
    fun removeNow() {
        air = null
        controller.hideNow()
        detach()
    }

    // ── internals ──

    private fun onFrame(now: Long) {
        looping = false
        val src = air
        if (src != null) {
            if (now - lastRender < MIN_FRAME_MS && src.visible) { schedule(); return } // 60 fps cap
            lastRender = now
            if (src.predictor.at(now)) controller.place(src.predictor.x, src.predictor.y, now)
            controller.pressed = src.pressed
            controller.hold = src.holdProgress
            if (src.dragging != airDragging) { airDragging = src.dragging; controller.dragging(airDragging) }
        }
        controller.frame(now)
        render()
    }

    /** Push the controller's state to the view; schedule the next frame or wake-up; detach when hidden. */
    private fun render() {
        val v = view ?: return
        val c = controller
        if (!c.attached) { detach(); return }
        v.refreshLook()
        v.translationX = c.x - v.anchorX
        v.translationY = c.y - v.anchorY
        v.alpha = c.alpha
        val gliding = c.state == CursorState.MOVING
        val layer = if (gliding) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE
        if (v.layerType != layer) v.setLayerType(layer, null)
        if (!gliding) v.invalidate() // ripple, trail, caret, hold ring
        main.removeCallbacks(wake)
        val src = air
        if (c.needsFrames || (src != null && src.visible)) schedule()
        else { com.skynet.jarvis.ui.FrameMonitor.cursorIdle(); c.nextWakeAt()?.let { main.postAtTime(wake, it) } }
    }

    private fun schedule() {
        if (looping) return
        looping = true
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun attach(): CursorView? {
        val svc = JarvisAccessibilityService.instance ?: run { if (root != null) detach(); return null }
        if (owner !== svc) detach() // the service restarted: its windows went with it
        view?.let { return it }
        val w = svc.getSystemService(WindowManager::class.java) ?: return null
        val b = w.currentWindowMetrics.bounds
        controller.screenW = b.width(); controller.screenH = b.height()
        val r = FrameLayout(svc)
        val v = CursorView(svc, controller)
        r.addView(v, FrameLayout.LayoutParams(Neo.dp(svc, CursorView.WIDTH_DP), Neo.dp(svc, CursorView.HEIGHT_DP)))
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            title = "Skynet cursor"
            windowAnimations = 0
        }
        return runCatching {
            w.addView(r, p)
            wm = w; owner = svc; root = r; view = v
            DebugLog.log("CURSOR", "overlay attached")
            v
        }.onFailure { DebugLog.log("CURSOR", "overlay failed: ${it.message}") }.getOrNull()
    }

    private fun detach() {
        main.removeCallbacks(wake)
        if (looping) { Choreographer.getInstance().removeFrameCallback(frame); looping = false }
        val r = root
        val v = view
        root = null; view = null
        if (r != null) {
            runCatching { wm?.removeViewImmediate(r) }
            DebugLog.log("CURSOR", "overlay removed (${v?.frames ?: 0} frames drawn, slowest onDraw ${(v?.maxDrawNs ?: 0) / 1000} µs)")
        }
        wm = null; owner = null
    }

    private fun animatorScale(v: View): Float =
        runCatching { Settings.Global.getFloat(v.context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f)

    /** ~60 fps while the air cursor follows your hand (120 Hz panels would double the work for nothing). */
    private const val MIN_FRAME_MS = 14L
}
