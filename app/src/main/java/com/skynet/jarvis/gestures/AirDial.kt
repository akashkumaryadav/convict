/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Built-in "air circle": draw circles with your index fingertip and it turns like a dial — one
 * step per [stepDeg] of rotation, so two circles = two steps. Pure Kotlin, allocation-free per frame.
 *
 * The signed turning of the fingertip's travel direction is accumulated (for a circle that equals
 * the angle swept around its centre, without waiting for a centroid to settle). Turns tighter than
 * the minimum radius (≈ half a palm) don't count, so jitter and sharp corners don't turn it; cusps
 * (> 90° in one step, e.g. the ends of a back-and-forth line) are ignored; a mostly straight path
 * over the last [windowMs] resets it, as does stopping for [stopMs]; reversing direction restarts
 * counting the other way.
 *
 * Direction is as the USER sees it: in image coords (y down) a positive angle step is clockwise on
 * the raw image, which the front camera shows mirrored — so [mirrored] flips it.
 */
class AirDial(
    private val mirrored: Boolean = true,
    private val stepDeg: Float = 300f,
    private val windowMs: Long = 1_200,
    private val stopMs: Long = 260,
    private val minRadiusPalms: Float = 0.5f,
    private val maxStraightness: Float = 0.95f,
) {
    private val cap = 64
    private val xs = FloatArray(cap)
    private val ys = FloatArray(cap)
    private val ts = LongArray(cap)
    private var head = -1
    private var n = 0
    private var prevAngle = Float.NaN
    private var lastMoveAt = 0L

    /** Accumulated rotation since the last step / reset, in degrees (+ = clockwise for the user). */
    var accumDeg = 0f; private set
    /** Smoothed local radius of the drawn curve (image units). */
    var radius = 0f; private set
    /** Minimum radius used for the last frame (image units). */
    var minRadius = 0f; private set
    var steps = 0; private set
    /** Last time the accumulator moved meaningfully (for deferring swipe decisions). */
    var turningAt = Long.MIN_VALUE / 2; private set

    fun reset() {
        n = 0; head = -1; prevAngle = Float.NaN; accumDeg = 0f; radius = 0f
    }

    private companion object { const val MIN_STEP = 0.008f }

    /** True while rotation is accumulating (recent, ≥ 60°). */
    fun busy(t: Long, withinMs: Long = 400): Boolean = abs(accumDeg) >= 60f && t - turningAt <= withinMs

    /**
     * Feed one fingertip position (image coords, y down), the palm length and time.
     * Returns +1 / −1 when a clockwise / anticlockwise step completes (user's view), else 0.
     */
    fun feed(tip: P, palm: Float, t: Long): Int {
        val h = (head + 1) % cap
        head = h; xs[h] = tip.x; ys[h] = tip.y; ts[h] = t
        if (n < cap) n++
        // Drop points older than the window (logical size only).
        while (n > 1 && t - ts[(head - n + 1 + cap) % cap] > windowMs) n--
        if (n >= 2) {
            val p = (head - 1 + cap) % cap
            val dx = tip.x - xs[p]; val dy = tip.y - ys[p]
            if (sqrt(dx * dx + dy * dy) > 0.004f) lastMoveAt = t
        } else lastMoveAt = t
        if (t - lastMoveAt >= stopMs) { accumDeg = 0f; prevAngle = Float.NaN; return 0 } // stopped

        var path = 0f
        for (k in 0 until n) {
            val i = (head - k + cap) % cap
            if (k > 0) {
                val j = (i + 1) % cap
                val ddx = xs[j] - xs[i]; val ddy = ys[j] - ys[i]
                path += sqrt(ddx * ddx + ddy * ddy)
            }
        }
        val oldest = (head - n + 1 + cap) % cap
        val ex = tip.x - xs[oldest]; val ey = tip.y - ys[oldest]
        val straight = if (path < 1e-4f) 0f else sqrt(ex * ex + ey * ey) / path
        minRadius = (minRadiusPalms * palm).coerceIn(0.04f, 0.08f)
        if (n >= 6 && straight > maxStraightness && path > 3 * minRadius) { accumDeg = 0f; prevAngle = Float.NaN; return 0 } // a line, not a circle
        // Turning of the travel direction (heading over 2 frames): a circle turns 360° per loop
        // wherever its centre is, so nothing is lost while the centroid settles.
        val p2 = (head - 2 + cap) % cap
        val hx = tip.x - xs[p2]; val hy = tip.y - ys[p2]
        val ds = sqrt(hx * hx + hy * hy)
        if (n < 3 || ds < MIN_STEP) { prevAngle = Float.NaN; return 0 }
        val a = atan2(hy, hx)
        val pa = prevAngle
        prevAngle = a
        if (pa.isNaN()) return 0
        var d = a - pa
        if (d > PI) d -= (2 * PI).toFloat()
        if (d <= -PI) d += (2 * PI).toFloat()
        if (abs(d) > (PI / 2).toFloat()) return 0 // a cusp / jump, not a smooth turn
        // Local radius of curvature (arc per frame / turn per frame): tight wiggles and jitter don't count.
        if (abs(d) > 1e-4f) {
            val local = ((ds / 2f) / abs(d)).coerceAtMost(1f)
            radius = if (radius == 0f) local else 0.6f * radius + 0.4f * local // smoothed: noise doesn't drop turns
            if (radius < minRadius) return 0
        }
        var deg = Math.toDegrees(d.toDouble()).toFloat()
        if (mirrored) deg = -deg
        if (accumDeg != 0f && (deg > 0) != (accumDeg > 0) && abs(deg) > 2f) accumDeg = 0f // reversed
        accumDeg += deg
        if (abs(deg) > 1f) turningAt = t
        if (abs(accumDeg) >= stepDeg) {
            val dir = if (accumDeg > 0) 1 else -1
            accumDeg -= dir * stepDeg
            steps++
            return dir
        }
        return 0
    }
}
