/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Synthetic 3D hands and hand movements for sequence / air-circle tests. */
object SeqSynth {
    val OPEN = listOf(2.0f, 2.0f, 2.0f, 2.0f)
    val FIST = listOf(1.05f, 1.05f, 1.05f, 1.05f)
    val POINT = listOf(2.0f, 1.05f, 1.05f, 1.05f)
    val VSIGN = listOf(2.0f, 2.0f, 1.05f, 1.05f)
    val THREE = listOf(2.0f, 2.0f, 2.0f, 1.05f)
    val ROCK = listOf(2.0f, 1.05f, 1.05f, 2.0f)
    val RELAXED = listOf(1.5f, 1.7f, 1.7f, 1.7f)

    /**
     * MediaPipe-like hand. Built upright at the wrist, then turned over by [flipDeg] about the
     * hand's own long axis (z gets the depth), rolled by [rollDeg] in the image, and moved to [wrist].
     */
    fun hand(
        ratios: List<Float>,
        wrist: P = P(0.5f, 0.65f),
        palm: Float = 0.2f,
        rollDeg: Double = 0.0,
        flipDeg: Double = 0.0,
        thumb: Float = 1f, // 1 = out, 0 = tucked
        pinch: Float = 0f, // 1 = thumb tip on index tip
        noise: Float = 0f,
        rnd: Random = Random(1),
    ): List<P> {
        fun at(angle: Double, dist: Float) = doubleArrayOf(cos(angle) * dist, sin(angle) * dist)
        val base = -PI / 2
        val local = Array(21) { doubleArrayOf(0.0, 0.0) }
        val spreads = listOf(-0.30, -0.10, 0.10, 0.30)
        val mcps = listOf(5, 9, 13, 17)
        val mcpDist = listOf(0.95f, 1.0f, 0.95f, 0.85f).map { it * palm }
        for (i in 0..3) {
            val a = base + spreads[i]; val m = mcpDist[i]; val r = ratios[i]
            local[mcps[i]] = at(a, m)
            local[mcps[i] + 1] = at(a, m * (1 + (r - 1) * 0.4f))
            local[mcps[i] + 2] = at(a, m * (1 + (r - 1) * 0.7f))
            local[mcps[i] + 3] = at(a, m * r)
        }
        val ta = base - (0.35 + 0.65 * thumb)
        val td = 0.8f + 0.2f * thumb
        local[1] = at(ta, 0.3f * palm); local[2] = at(ta, 0.55f * palm); local[3] = at(ta, 0.75f * palm); local[4] = at(ta, td * palm)
        if (pinch > 0f) {
            val tip = local[8]
            local[4] = doubleArrayOf(local[4][0] + (tip[0] + 0.01 - local[4][0]) * pinch, local[4][1] + (tip[1] + 0.01 - local[4][1]) * pinch)
        }
        val f = Math.toRadians(flipDeg); val r = Math.toRadians(rollDeg)
        return local.map { (x0, y0) ->
            val x1 = x0 * cos(f); val z = x0 * sin(f)
            val x2 = x1 * cos(r) - y0 * sin(r); val y2 = x1 * sin(r) + y0 * cos(r)
            var px = (wrist.x + x2).toFloat(); var py = (wrist.y + y2).toFloat()
            if (noise > 0f) { px += rnd.nextGaussian().toFloat() * noise; py += rnd.nextGaussian().toFloat() * noise }
            P(px, py, z.toFloat())
        }
    }

    fun lerp(a: List<Float>, b: List<Float>, u: Float) = a.indices.map { a[it] + (b[it] - a[it]) * u }
    private fun smooth(u: Double) = (u.coerceIn(0.0, 1.0)).let { it * it * (3 - 2 * it) }

    /** A movement: hand at normalized time u ∈ [0, 1], placed at [at] (offset) with [noise]. */
    fun interface Move { fun at(u: Double, off: P, noise: Float, rnd: Random): List<P> }

    val pump = Move { u, o, n, rnd ->
        // open (hold) → close → fist → open
        val c = when { u < 0.15 -> 0.0; u < 0.45 -> smooth((u - 0.15) / 0.3); u < 0.6 -> 1.0; else -> 1 - smooth((u - 0.6) / 0.3) }.toFloat()
        hand(lerp(OPEN, FIST, c), P(0.5f + o.x, 0.65f + o.y), thumb = 1 - c, noise = n, rnd = rnd)
    }
    val wave = Move { u, o, n, rnd ->
        val s = sin(2 * PI * 2 * u)
        hand(OPEN, P(0.5f + o.x + 0.12f * s.toFloat(), 0.65f + o.y), rollDeg = 14 * s, noise = n, rnd = rnd)
    }
    val flip = Move { u, o, n, rnd ->
        hand(OPEN, P(0.5f + o.x, 0.65f + o.y), flipDeg = 180 * smooth((u - 0.1) / 0.8), noise = n, rnd = rnd)
    }
    val pinchPull = Move { u, o, n, rnd ->
        val p = smooth(u / 0.3).toFloat()
        val down = smooth((u - 0.35) / 0.6).toFloat()
        hand(lerp(OPEN, RELAXED, p), P(0.5f + o.x, 0.55f + o.y + 0.16f * down), pinch = p, noise = n, rnd = rnd)
    }
    val count = Move { u, o, n, rnd ->
        val r = when {
            u < 0.25 -> POINT
            u < 0.4 -> lerp(POINT, VSIGN, smooth((u - 0.25) / 0.15).toFloat())
            u < 0.6 -> VSIGN
            u < 0.75 -> lerp(VSIGN, THREE, smooth((u - 0.6) / 0.15).toFloat())
            else -> THREE
        }
        hand(r, P(0.5f + o.x, 0.65f + o.y), thumb = 0f, noise = n, rnd = rnd)
    }
    val circle = Move { u, o, n, rnd ->
        val a = 2 * PI * u - PI / 2
        hand(OPEN, P(0.5f + o.x + 0.1f * cos(a).toFloat(), 0.6f + o.y + 0.1f * sin(a).toFloat()), noise = n, rnd = rnd)
    }
    val still = Move { _, o, n, rnd -> hand(ROCK, P(0.5f + o.x, 0.65f + o.y), noise = n, rnd = rnd) }
    val swipe = Move { u, o, n, rnd -> hand(OPEN, P(0.3f + o.x + 0.4f * smooth(u).toFloat(), 0.65f + o.y), noise = n, rnd = rnd) }

    /** Frames (30 fps) of [m] lasting [ms], starting at [t0]. */
    fun frames(m: Move, t0: Long, ms: Long, off: P = P(0f, 0f), noise: Float = 0.002f, rnd: Random = Random(5)): List<Pair<Long, List<P>?>> {
        val n = (ms / 33).toInt().coerceAtLeast(2)
        return (0..n).map { i -> (t0 + i * ms / n) to m.at(i.toDouble() / n, off, noise, rnd) }
    }

    /** Hold the pose at [u] still for [ms]. */
    fun hold(m: Move, u: Double, t0: Long, ms: Long, off: P = P(0f, 0f), noise: Float = 0.002f, rnd: Random = Random(6)) =
        (0..(ms / 33).toInt()).map { i -> (t0 + i * 33L) to m.at(u, off, noise, rnd) }

    /** Record a take the way the recorder does: still start, the movement, still end. */
    fun recordTake(m: Move, ms: Long, off: P = P(0f, 0f), seed: Long = 1): SeqMath.Take? {
        val rnd = Random(seed)
        val rec = SequenceRecorder()
        val all = hold(m, 0.0, 0, 500, off, rnd = rnd) + frames(m, 533, ms, off, rnd = rnd) + hold(m, 1.0, 566 + ms, 1200, off, rnd = rnd)
        for ((t, h) in all) {
            if (rec.feed(h, t) == SequenceRecorder.State.DONE) break
        }
        return rec.take
    }

    /** A sequence gesture recorded in 3 takes (slightly different speed/position each time). */
    fun record(id: String, m: Move, ms: Long = 1500, needsArm: Boolean = false, seed: Long = 11): CustomGesture {
        val takes = listOf(0.92, 1.0, 1.08).mapIndexed { i, k ->
            recordTake(m, (ms * k).toLong(), P(-0.03f + 0.03f * i, 0.02f * i), seed + i) ?: error("take $i of $id not recorded")
        }
        val t = takes.map { it.frames }
        return CustomGesture(id, id, CustomKind.SEQUENCE, t, spread = SeqMath.spread(t), needsArm = needsArm, durations = takes.map { it.durationMs })
    }
}
