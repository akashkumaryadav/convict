/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import java.util.Locale

/**
 * FR-42: rolling frame-time statistics per tag (a screen such as "Home", or an overlay such as "cursor").
 * Pure Kotlin, JVM-tested in FrameStatsTest.
 *
 * Fed by `Window.OnFrameMetricsAvailableListener` (the activity, total frame duration) and by Choreographer
 * vsync timestamps for overlays ([vsync]: the interval between callbacks is the frame time). Percentiles and
 * max cover the last [capacity] frames; frame and jank counts accumulate until [reset].
 * [record] and [vsync] are allocation-free after a tag's first frame (safe on the UI thread every frame).
 */
class FrameStats(private val capacity: Int = 240) {

    data class Summary(
        val tag: String,
        val frames: Int,
        val p50Ms: Float,
        val p95Ms: Float,
        val maxMs: Float,
        /** Frames over 16.6 ms (a missed 60 Hz vsync). */
        val janky: Int,
        /** Frames over 32 ms (two or more missed vsyncs: visible stutter). */
        val severe: Int,
    ) {
        val jankPct: Float get() = if (frames == 0) 0f else janky * 100f / frames
        /** The frame budget: p95 at or under 16.6 ms. */
        val meetsBudget: Boolean get() = p95Ms <= JANK_MS

        fun line(): String = String.format(
            Locale.US, "%s · %d frames · p50 %.1f ms · p95 %.1f ms · max %.1f ms · jank %d (%d%%) · >32 ms %d",
            tag, frames, p50Ms, p95Ms, maxMs, janky, jankPct.toInt(), severe,
        )
    }

    private class Track(cap: Int) {
        val ring = FloatArray(cap)
        var next = 0
        var filled = 0
        var frames = 0
        var janky = 0
        var severe = 0
        var lastVsync = 0L
        var hasVsync = false
    }

    private val lock = Any()
    private val tracks = LinkedHashMap<String, Track>()

    /** One frame of [frameMs] for [tag]. */
    fun record(tag: String, frameMs: Float) = synchronized(lock) { add(track(tag), frameMs) }

    /** A Choreographer callback at [frameTimeNanos]: the gap since the previous one is a frame. */
    fun vsync(tag: String, frameTimeNanos: Long) = synchronized(lock) {
        val t = track(tag)
        if (t.hasVsync) add(t, (frameTimeNanos - t.lastVsync) / 1_000_000f)
        t.lastVsync = frameTimeNanos
        t.hasVsync = true
    }

    /** The overlay stopped asking for frames (hidden / idle): the next callback starts a new run. */
    fun endVsync(tag: String) = synchronized(lock) { tracks[tag]?.hasVsync = false }

    fun tags(): List<String> = synchronized(lock) { tracks.keys.toList() }

    fun summary(tag: String): Summary? = synchronized(lock) {
        val t = tracks[tag] ?: return null
        if (t.filled == 0) return null
        val w = t.ring.copyOf(t.filled).also { it.sort() }
        Summary(tag, t.frames, rank(w, 0.50f), rank(w, 0.95f), w.last(), t.janky, t.severe)
    }

    fun summaries(): List<Summary> = tags().mapNotNull(::summary)

    fun reset() = synchronized(lock) { tracks.clear() }

    private fun track(tag: String): Track = tracks[tag] ?: Track(capacity).also { tracks[tag] = it }

    private fun add(t: Track, ms: Float) {
        t.ring[t.next] = ms
        t.next = (t.next + 1) % t.ring.size
        if (t.filled < t.ring.size) t.filled++
        t.frames++
        if (ms > JANK_MS) t.janky++
        if (ms > SEVERE_MS) t.severe++
    }

    /** Nearest-rank percentile of a sorted window. */
    private fun rank(sorted: FloatArray, p: Float): Float {
        val i = kotlin.math.ceil(p * sorted.size).toInt().coerceIn(1, sorted.size)
        return sorted[i - 1]
    }

    companion object {
        const val JANK_MS = 16.6f
        const val SEVERE_MS = 32f

        /** The app-wide stats (Debug → Frames). */
        val shared = FrameStats()
    }
}
