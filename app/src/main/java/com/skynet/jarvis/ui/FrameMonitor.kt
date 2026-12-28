/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui

import android.app.Activity
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.Window
import com.skynet.jarvis.core.FrameStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * FR-42: feeds [FrameStats.shared] while you measure (Debug → Frames → Measure), then stops by itself.
 *
 *  - Skynet's screens: `Window.addOnFrameMetricsAvailableListener` (total frame time, off the UI thread),
 *    registered only while measuring and the activity is resumed.
 *  - Overlays without a Window of ours (the live task card): a Choreographer callback while the overlay is
 *    visible **and** measuring — asking for every vsync keeps the app awake, so it never runs otherwise.
 *  - The agent cursor already runs its own vsync loop while it moves; it reports those intervals always
 *    (no extra callbacks: [cursorFrame] is a counter on a loop that exists anyway).
 */
object FrameMonitor {
    private const val MAX_MS = 5 * 60_000L

    private val _measuring = MutableStateFlow(false)
    val measuring: StateFlow<Boolean> = _measuring.asStateFlow()
    @Volatile private var until = 0L

    /** The screen being drawn ("Home", "Setup"…), set by the activity. */
    @Volatile var screen: String = "?"

    fun start() { until = SystemClock.uptimeMillis() + MAX_MS; _measuring.value = true }
    fun stop() { _measuring.value = false }

    /** Measuring and not past its 5-minute cap. */
    val on: Boolean get() {
        if (!_measuring.value) return false
        if (SystemClock.uptimeMillis() > until) { _measuring.value = false; return false }
        return true
    }

    // ── activity ──

    private var thread: HandlerThread? = null
    private var attached: Window? = null
    private val listener = Window.OnFrameMetricsAvailableListener { _, m, _ ->
        if (m.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@OnFrameMetricsAvailableListener
        if (!on) return@OnFrameMetricsAvailableListener
        FrameStats.shared.record(screen, m.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000f)
    }

    /** Call on resume and whenever [measuring] changes; detaches when not measuring. */
    fun sync(activity: Activity, resumed: Boolean) {
        val want = resumed && on
        val w = activity.window
        if (want && attached !== w) {
            detach()
            val t = thread ?: HandlerThread("frame-metrics").also { it.start(); thread = it }
            w.addOnFrameMetricsAvailableListener(listener, Handler(t.looper))
            attached = w
        } else if (!want && attached != null) detach()
    }

    private fun detach() {
        attached?.let { w -> runCatching { w.removeOnFrameMetricsAvailableListener(listener) } }
        attached = null
        thread?.quitSafely(); thread = null
    }

    // ── overlays ──

    /** A vsync loop for one overlay [tag], only while [visible] and measuring. Main thread. */
    class OverlayProbe(private val tag: String) : Choreographer.FrameCallback {
        private var running = false

        fun visible(v: Boolean) {
            if (v && !running && on) { running = true; Choreographer.getInstance().postFrameCallback(this) }
            else if (!v && running) { running = false; Choreographer.getInstance().removeFrameCallback(this); FrameStats.shared.endVsync(tag) }
        }

        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            if (!on) { running = false; FrameStats.shared.endVsync(tag); return }
            FrameStats.shared.vsync(tag, frameTimeNanos)
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    /** The cursor's own vsync loop ticked (always on: it costs a field write per frame it already draws). */
    fun cursorFrame(frameTimeNanos: Long) = FrameStats.shared.vsync(CURSOR, frameTimeNanos)
    fun cursorIdle() = FrameStats.shared.endVsync(CURSOR)

    const val CURSOR = "cursor overlay"
}
