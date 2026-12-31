/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.orb

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The orb's four particle shapes, ported from the portfolio's scenes.js. Each returns n·3 floats
 * (x, y, z), centred on the origin, radius ≈ 1.6. Seeded, so every build draws the same orb (and tests
 * can pin it). Built once per view, off the main thread's hot path: nothing here runs per frame.
 */
object OrbShapes {
    private const val TAU = (2 * PI).toFloat()

    /** Park–Miller, as in scenes.js, so the shapes match the website. */
    class Rand(seed: Long = 1337) {
        private var s = seed
        fun next(): Float { s = (s * 16807) % 2147483647; return (s.toDouble() / 2147483647).toFloat() }
        fun gauss(): Float = (next() + next() + next() - 1.5f) / 1.5f
    }

    private inline fun fill(n: Int, fn: (i: Int, out: FloatArray) -> Unit): FloatArray {
        val out = FloatArray(n * 3)
        val p = FloatArray(3)
        for (i in 0 until n) { fn(i, p); out[i * 3] = p[0]; out[i * 3 + 1] = p[1]; out[i * 3 + 2] = p[2] }
        return out
    }

    /** Fibonacci sphere with a little radial jitter. */
    fun sphere(n: Int, r: Float, rnd: Rand = Rand()): FloatArray = fill(n) { i, p ->
        val y = 1 - (i / (n - 1f)) * 2
        val rad = sqrt(1 - y * y)
        val th = i * 2.399963f
        val k = r * (1 + rnd.gauss() * 0.015f)
        p[0] = cos(th) * rad * k; p[1] = y * k; p[2] = sin(th) * rad * k
    }

    /** A (2,3) torus knot with a solid tube: "thinking". */
    fun torusKnot(n: Int, big: Float, tube: Float, rnd: Rand = Rand(), pp: Int = 2, q: Int = 3): FloatArray = fill(n) { _, p ->
        val t = rnd.next() * TAU; val a = rnd.next() * TAU
        fun centre(t: Float, o: FloatArray) {
            val r = big * (0.6f + 0.4f * cos(q * t))
            o[0] = r * cos(pp * t); o[1] = big * 0.4f * sin(q * t) * 1.6f; o[2] = r * sin(pp * t)
        }
        val c = FloatArray(3); val c2 = FloatArray(3)
        centre(t, c); centre(t + 0.01f, c2)
        // Frenet-ish frame: tangent T, N = up × T, B = T × N.
        var tx = c2[0] - c[0]; var ty = c2[1] - c[1]; var tz = c2[2] - c[2]
        var l = sqrt(tx * tx + ty * ty + tz * tz); tx /= l; ty /= l; tz /= l
        var nx = tz; val ny = 0f; var nz = -tx // (0,1,0) × T
        l = sqrt(nx * nx + nz * nz).coerceAtLeast(1e-6f); nx /= l; nz /= l
        val bx = ty * nz - tz * ny; val by = tz * nx - tx * nz; val bz = tx * ny - ty * nx
        val k = tube * sqrt(rnd.next())
        p[0] = c[0] + nx * cos(a) * k + bx * sin(a) * k
        p[1] = c[1] + ny * cos(a) * k + by * sin(a) * k
        p[2] = c[2] + nz * cos(a) * k + bz * sin(a) * k
    }

    private class Finger(val x: Float, val y: Float, val len: Float, val ang: Float)
    private val fingers = arrayOf(
        Finger(-0.42f, 0.32f, 0.85f, 0.16f), Finger(-0.14f, 0.4f, 1.08f, 0.05f),
        Finger(0.15f, 0.4f, 1.02f, -0.05f), Finger(0.42f, 0.3f, 0.78f, -0.17f),
        Finger(0.55f, -0.3f, 0.72f, -0.95f),
    )

    /** An open palm: palm slab + four fanned fingers + thumb, as capsules. "Gestures". */
    fun hand(n: Int, s: Float, rnd: Rand = Rand()): FloatArray = fill(n) { _, p ->
        if (rnd.next() < 0.42f) {
            val a = rnd.next() * TAU; val rr = sqrt(rnd.next())
            p[0] = cos(a) * rr * 0.58f * s; p[1] = (sin(a) * rr * 0.62f - 0.22f) * s; p[2] = rnd.gauss() * 0.1f * s
        } else {
            val f = fingers[floor(rnd.next() * fingers.size).toInt().coerceAtMost(fingers.size - 1)]
            val t = rnd.next(); val a = rnd.next() * TAU; val k = 0.12f * (1 - t * 0.25f)
            val dx = sin(-f.ang); val dy = cos(f.ang)
            p[0] = (f.x + dx * t * f.len + cos(a) * k) * s
            p[1] = (f.y + dy * t * f.len + sin(a) * k * 0.6f) * s
            p[2] = sin(a) * k * s
        }
        // Centre the hand on the orb: the fingers pull the mass upward (≈ 0.28·s), so shift it down.
        p[1] -= 0.28f * s
    }

    /** A phone: rounded outline, a grid of app dots and a home pill. "On-device". */
    fun phone(n: Int, s: Float, rnd: Rand = Rand()): FloatArray {
        val w = 0.62f; val h = 1.25f; val d = 0.07f; val r = 0.16f
        val o = FloatArray(2)
        fun outline() {
            val t = rnd.next() * 2 * (w + h)
            var x: Float; var y: Float
            when {
                t < w -> { x = -w / 2 + t; y = h / 2 }
                t < w + h -> { x = w / 2; y = h / 2 - (t - w) }
                t < 2 * w + h -> { x = w / 2 - (t - w - h); y = -h / 2 }
                else -> { x = -w / 2; y = -h / 2 + (t - 2 * w - h) }
            }
            x *= 2; y *= 2
            val cx = sign(x) * (w - r); val cy = sign(y) * (h - r)
            if (abs(x) > w - r && abs(y) > h - r) {
                val a = atan2(y - cy, x - cx); x = cx + cos(a) * r; y = cy + sin(a) * r
            }
            o[0] = x; o[1] = y
        }
        return fill(n) { _, p ->
            val u = rnd.next()
            when {
                u < 0.5f -> { outline(); p[0] = o[0] * s; p[1] = o[1] * s; p[2] = (if (rnd.next() < 0.5f) d else -d) * s }
                u < 0.62f -> { outline(); p[0] = o[0] * s; p[1] = o[1] * s; p[2] = (rnd.next() * 2 - 1) * d * s }
                u < 0.92f -> {
                    val gx = floor(rnd.next() * 4); val gy = floor(rnd.next() * 6)
                    p[0] = (-0.39f + gx * 0.26f + rnd.gauss() * 0.03f) * s
                    p[1] = (0.8f - gy * 0.28f + rnd.gauss() * 0.03f) * s
                    p[2] = (d + 0.01f) * s
                }
                else -> {
                    val a = rnd.next() * TAU
                    p[0] = cos(a) * 0.14f * s; p[1] = (-1.05f + sin(a) * 0.035f) * s; p[2] = (d + 0.01f) * s
                }
            }
        }
    }

    /** All four, in [OrbMode] order, plus one random value per particle (size, colour, noise phase). */
    class Set(val n: Int, val shapes: Array<FloatArray>, val rand: FloatArray)

    fun build(n: Int): Set {
        val rnd = Rand()
        val shapes = arrayOf(sphere(n, 1.55f, rnd), torusKnot(n, 1.45f, 0.32f, rnd), hand(n, 1.35f, rnd), phone(n, 1.12f, rnd))
        val rand = FloatArray(n) { rnd.next() }
        return Set(n, shapes, rand)
    }
}
