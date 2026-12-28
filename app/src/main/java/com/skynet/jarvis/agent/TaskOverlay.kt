/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.agent

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityWindowInfo
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.enter
import com.skynet.jarvis.ui.neo.exit

/**
 * The floating live task card, at the bottom of the screen above the nav bar (and above the keyboard
 * when it is up). Created only while a task worth showing runs; removed afterwards.
 *
 * Window: an accessibility overlay through the connected [JarvisAccessibilityService] (no extra
 * permission); else an application overlay if "Display over other apps" is granted; else none (the
 * ongoing notification still shows progress). NOT_FOCUSABLE + NOT_TOUCH_MODAL: it never takes the
 * keyboard or touches outside the card. Screen snapshots skip this window and synthetic taps/swipes
 * pass through it ([passThrough]), so the screen agent never reads or taps its own card.
 * Main thread only.
 */
object TaskOverlay {
    private val main = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var card: TaskCardView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var viaA11y = false
    private var boundTask: TaskState? = null
    private var dismissedTask = -1
    private var leaving = false
    private val collapse = Runnable { hide() }
    /** FR-42: frame times while the card is up, only when Debug → Frames is measuring. */
    private val frames = com.skynet.jarvis.ui.FrameMonitor.OverlayProbe("task card")
    private val loc = IntArray(2)

    /** Screen bounds of the card while it is shown (for gesture pass-through). */
    @Volatile var bounds: Rect? = null
        private set

    val showing: Boolean get() = card != null && !leaving

    /** How long a finished task stays before the card collapses. */
    const val COLLAPSE_MS = 2_500L

    fun render(s: AgentState) {
        val t = s.task
        val enabled = JarvisApp.graph.prefs.taskCard && !LockPanelActivity.visible
        val want = t?.takeIf { enabled && it.showCard && it.id != dismissedTask }
        if (want != null) {
            if (want.phase == Phase.LISTENING) return
            if (card == null || leaving) attach() ?: return
            main.removeCallbacks(collapse)
            card?.bind(want)
            boundTask = want
            if (want.phase.terminal) main.postDelayed(collapse, COLLAPSE_MS)
            return
        }
        // Nothing to show. A finished card collapses on its own timer (a follow-up "listening" turn
        // must not cut it short); an unfinished or replaced one goes now.
        if (card != null && !leaving) {
            val b = boundTask
            val keepFinished = enabled && b != null && b.phase.terminal &&
                (t == null || t.id == b.id || t.phase == Phase.LISTENING)
            if (!keepFinished) hide()
        }
    }

    /** Re-evaluate (e.g. after the lock-screen panel closed or the setting changed). */
    fun refresh() = main.post { render(TaskTracker.shared.state.value) }

    private fun attach(): Unit? {
        if (leaving) removeNow()
        val svc = JarvisAccessibilityService.instance
        val ctx: Context
        val type: Int
        when {
            svc != null -> { ctx = svc; type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY; viaA11y = true }
            Settings.canDrawOverlays(JarvisApp.instance) -> {
                ctx = JarvisApp.instance; type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY; viaA11y = false
            }
            else -> return null // notification only
        }
        val w = ctx.getSystemService(WindowManager::class.java) ?: return null
        val v = TaskCardView(ctx, panel = false, onDismiss = ::dismiss, onAnswer = { id, yes -> TaskTracker.shared.resolve(id, yes) })
        val metrics = w.currentWindowMetrics
        val maxW = Neo.dp(ctx, 560)
        val p = WindowManager.LayoutParams(
            minOf(metrics.bounds.width() - 2 * Neo.dp(ctx, MARGIN_DP), maxW),
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            fitInsetsTypes = 0
            y = bottomOffset(ctx, w)
            title = "Skynet task card"
            windowAnimations = 0
        }
        return runCatching {
            w.addView(v, p)
            wm = w; card = v; lp = p; leaving = false
            v.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                view.getLocationOnScreen(loc)
                val b = bounds
                if (b == null || b.left != loc[0] || b.top != loc[1] || b.width() != view.width || b.height() != view.height)
                    bounds = Rect(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height)
            }
            frames.visible(true)
            v.alpha = 0f
            v.post { v.enter(riseDp = 12) }
            DebugLog.log("CARD", "shown (${if (viaA11y) "accessibility overlay" else "app overlay"})")
        }.onFailure { DebugLog.log("CARD", "overlay failed: ${it.message}") }.getOrNull()
    }

    /** × or swipe down: hide this task's card (a new task shows again). */
    fun dismiss() {
        boundTask?.let { dismissedTask = it.id }
        hide()
    }

    fun hide() {
        main.removeCallbacks(collapse)
        val v = card ?: return
        if (leaving) return
        leaving = true
        v.stopAnimations()
        v.exit(sinkDp = 10, durationMs = com.skynet.jarvis.ui.neo.Motion.MEDIUM) { removeNow() }
    }

    /** Immediately, no animation (kill switch, service going away). */
    fun removeNow() {
        main.removeCallbacks(collapse)
        val v = card
        card = null; boundTask = null; bounds = null; leaving = false
        frames.visible(false)
        if (v != null) runCatching { wm?.removeViewImmediate(v) }
        wm = null; lp = null
    }

    /** The accessibility service is going away: its overlay window goes with it. */
    fun onServiceGone() { if (viaA11y) removeNow() }

    /**
     * Lets synthetic gestures through the card for [ms] (FLAG_NOT_TOUCHABLE), then restores it.
     * Main thread.
     */
    fun passThrough(ms: Long) {
        val v = card ?: return
        val p = lp ?: return
        p.flags = p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { wm?.updateViewLayout(v, p) }
        main.removeCallbacks(restoreTouch)
        main.postDelayed(restoreTouch, ms)
    }

    private val restoreTouch = Runnable {
        val v = card ?: return@Runnable
        val p = lp ?: return@Runnable
        p.flags = p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        runCatching { wm?.updateViewLayout(v, p) }
    }

    fun covers(x: Float, y: Float): Boolean = bounds?.contains(x.toInt(), y.toInt()) == true

    /** Keyboard shown/hidden: move above it. */
    fun onWindowsChanged() {
        val v = card ?: return
        val p = lp ?: return
        val w = wm ?: return
        val y = bottomOffset(v.context, w)
        if (y != p.y) {
            p.y = y
            runCatching { w.updateViewLayout(v, p) }
        }
    }

    /** Distance from the screen bottom: above the nav bar, and above the keyboard if it is up. */
    private fun bottomOffset(ctx: Context, w: WindowManager): Int {
        val m = w.currentWindowMetrics
        val nav = m.windowInsets.getInsets(WindowInsets.Type.navigationBars()).bottom
        var y = nav + Neo.dp(ctx, MARGIN_DP)
        val svc = JarvisAccessibilityService.instance
        if (svc != null) {
            val ime = runCatching { svc.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } }.getOrNull()
            if (ime != null) {
                val r = Rect(); ime.getBoundsInScreen(r)
                if (r.height() > 0) y = maxOf(y, m.bounds.height() - r.top + Neo.dp(ctx, MARGIN_DP))
            }
        } else {
            val imeH = m.windowInsets.getInsets(WindowInsets.Type.ime()).bottom
            if (imeH > 0) y = maxOf(y, imeH + Neo.dp(ctx, MARGIN_DP))
        }
        return y
    }

    private const val MARGIN_DP = com.skynet.jarvis.ui.neo.Tokens.Space.M
}
