/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.orb

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * The CPU half of the website's vertex shader: blend the four shapes by the morph weights, add the
 * breathing noise and the morph burst, rotate, and project with a 40° perspective camera at z = 6.4.
 *
 * Output goes into [BUCKETS] preallocated point arrays (3 colour steps × near/far), so the view draws the
 * whole orb with six Canvas.drawPoints calls and the frame allocates nothing. Pure (no Android), so the
 * cost is JVM-tested: one projection of 2,400 particles is ~3 sin/cos each, well under a millisecond.
 */
class OrbProjector(private val set: OrbShapes.Set) {
    val n = set.n
    /** x,y pairs per bucket; [count] says how many pairs are live. Index = colour · 2 + (near ? 1 : 0). */
    val points = Array(BUCKETS) { FloatArray(n * 2) }
    val count = IntArray(BUCKETS)
    /** The projection scale at the origin (px per world unit); the view sizes points from it. */
    var focal = 1f
        private set

    /** Pointer push, in px (from the website's uPointer): particles near it are nudged outward. */
    var pointerX = 0f
    var pointerY = 0f
    var pointerForce = 0f

    fun project(
        weights: FloatArray, rotX: Float, rotY: Float, time: Float, amp: Float, burst: Float, width: Int, height: Int,
    ) {
        java.util.Arrays.fill(count, 0)
        if (width <= 0 || height <= 0) return
        val s0 = set.shapes[0]; val s1 = set.shapes[1]; val s2 = set.shapes[2]; val s3 = set.shapes[3]
        val w0 = weights[0]; val w1 = weights[1]; val w2 = weights[2]; val w3 = weights[3]
        val cx = cos(rotX); val sx = sin(rotX); val cy = cos(rotY); val sy = sin(rotY)
        // Fit the orb to the shorter side: a 40° vertical fov at distance 6.4, scaled by the aspect.
        val side = minOf(width, height).toFloat()
        focal = (side / 2f) / tan(Math.toRadians(20.0).toFloat())
        val halfW = width / 2f; val halfH = height / 2f
        val burstK = burst * burst * 1.6f
        val noisy = amp > 0f
        val push = pointerForce > 0f
        val pushR = side * 0.22f
        for (i in 0 until n) {
            val j = i * 3
            var x = s0[j] * w0 + s1[j] * w1 + s2[j] * w2 + s3[j] * w3
            var y = s0[j + 1] * w0 + s1[j + 1] * w1 + s2[j + 1] * w2 + s3[j + 1] * w3
            var z = s0[j + 2] * w0 + s1[j + 2] * w1 + s2[j + 2] * w2 + s3[j + 2] * w3
            val r = set.rand[i]
            if (noisy) {
                // Radial breathing, like the shader: a few travelling sines along the normal.
                val nz = sin(x * 3.1f + time * 1.7f + r * 6.2831f) * 0.5f + sin(y * 2.3f - time * 1.3f) * 0.3f + sin(z * 2.7f + time * 0.9f) * 0.2f
                val len = kotlin.math.sqrt(x * x + y * y + z * z) + 1e-4f
                val k = nz * amp / len
                x += x * k; y += y * k; z += z * k
            }
            if (burstK > 0f) {
                x += (fract(r * 91.7f) - 0.5f) * burstK
                y += (fract(r * 47.3f) - 0.5f) * burstK
                z += (fract(r * 13.9f) - 0.5f) * burstK
            }
            // Rotate about X, then Y.
            val y1 = y * cx - z * sx; val z1 = y * sx + z * cx
            val x2 = x * cy + z1 * sy; val z2 = -x * sy + z1 * cy
            val depth = CAMERA_Z - z2
            if (depth < 0.5f) continue
            val k = focal / depth
            var px = halfW + x2 * k
            var py = halfH - y1 * k
            if (push) {
                val dx = px - pointerX; val dy = py - pointerY
                val d2 = dx * dx + dy * dy
                if (d2 < pushR * pushR) {
                    val d = kotlin.math.sqrt(d2) + 1e-3f
                    val f = pointerForce * (1 - d / pushR) * side * 0.06f
                    px += dx / d * f; py += dy / d * f
                }
            }
            val colour = if (r < 0.34f) 0 else if (r < 0.67f) 1 else 2
            val b = colour * 2 + if (z2 > 0f) 1 else 0
            val c = count[b]
            points[b][c * 2] = px; points[b][c * 2 + 1] = py
            count[b] = c + 1
        }
    }

    private fun fract(v: Float) = v - kotlin.math.floor(v)

    companion object {
        const val BUCKETS = 6
        const val CAMERA_Z = 6.4f
    }
}
