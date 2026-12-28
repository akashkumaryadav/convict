/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.cursor

/**
 * Hand landmarks arrive at ~30 fps but the pointer is drawn at 60 fps: at each vsync, extrapolate
 * linearly from the last two (already 1€-filtered) samples, at most one camera frame ahead — so a
 * stalled camera never flings the pointer. Written by the camera thread, read by the UI thread;
 * allocation-free (results in [x]/[y]).
 */
class PointerPredictor {
    private var n = 0
    private var t0 = 0L; private var x0 = 0f; private var y0 = 0f
    private var t1 = 0L; private var x1 = 0f; private var y1 = 0f

    var x = 0f; private set
    var y = 0f; private set

    @Synchronized fun add(tMs: Long, px: Float, py: Float) {
        if (n > 0 && tMs <= t1) { x1 = px; y1 = py; return }
        t0 = t1; x0 = x1; y0 = y1
        t1 = tMs; x1 = px; y1 = py
        if (n < 2) n++
    }

    /** Position for a frame drawn at [tMs] into [x]/[y]; false if there is nothing to draw yet. */
    @Synchronized fun at(tMs: Long): Boolean {
        if (n == 0) return false
        if (n == 1) { x = x1; y = y1; return true }
        val interval = (t1 - t0).coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
        val ahead = (tMs - t1).coerceIn(0L, interval)
        val k = ahead.toFloat() / (t1 - t0).coerceAtLeast(1)
        x = x1 + (x1 - x0) * k
        y = y1 + (y1 - y0) * k
        return true
    }

    @Synchronized fun reset() { n = 0 }

    private companion object {
        const val MIN_INTERVAL_MS = 8L
        const val MAX_INTERVAL_MS = 50L
    }
}
