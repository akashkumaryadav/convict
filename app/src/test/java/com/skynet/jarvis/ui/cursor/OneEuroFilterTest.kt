/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.cursor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt

class OneEuroFilterTest {
    private fun std(v: List<Float>): Double {
        val m = v.average()
        return sqrt(v.sumOf { (it - m) * (it - m) } / v.size)
    }

    /** Hand landmarks arrive at ~30 fps: one sample every 33 ms on a fake clock. */
    private val frameMs = 33L

    @Test fun firstSampleThroughUnchanged() {
        val f = OneEuroFilter()
        assertEquals(123f, f.filter(123f, 1_000), 0f)
    }

    @Test fun removesJitterAtRest() {
        val f = OneEuroFilter()
        val rnd = Random(3)
        val raw = ArrayList<Float>(); val out = ArrayList<Float>()
        for (i in 0 until 120) {
            val x = 500f + rnd.nextGaussian().toFloat() * 6f // ~6 px landmark jitter
            val y = f.filter(x, i * frameMs)
            if (i >= 30) { raw += x; out += y } // after a second of settling
        }
        // What you see as jitter is the frame-to-frame wobble; the position spread also shrinks.
        fun steps(v: List<Float>) = v.zipWithNext { a, b -> b - a }
        assertTrue("wobble ${std(steps(out))} vs raw ${std(steps(raw))}", std(steps(out)) < 0.25 * std(steps(raw)))
        assertTrue("spread ${std(out)} vs raw ${std(raw)}", std(out) < 0.5 * std(raw))
    }

    @Test fun lowLagAtSpeed() {
        val f = OneEuroFilter()
        val speed = 2_000f / 1_000f // 2000 px/s, a quick flick across the screen
        var last = 0f; var lastIn = 0f
        for (i in 0..15) {
            lastIn = i * frameMs * speed
            last = f.filter(lastIn, i * frameMs)
        }
        // A fixed 1 Hz low-pass would trail by v/(2π·fc) ≈ 320 px; the 1€ filter opens up with speed.
        assertTrue("lag ${lastIn - last}", abs(lastIn - last) < 40f)
    }

    @Test fun nonIncreasingTimeHoldsTheLastValue() {
        val f = OneEuroFilter()
        f.filter(10f, 100)
        val a = f.filter(20f, 133)
        assertEquals(a, f.filter(999f, 133), 0f)
        assertEquals(a, f.filter(999f, 120), 0f)
    }

    @Test fun resetForgetsHistory() {
        val f = OneEuroFilter()
        f.filter(0f, 0); f.filter(100f, 33)
        f.reset()
        assertEquals(700f, f.filter(700f, 66), 0f)
    }

    @Test fun twoAxesAreIndependent() {
        val f = OneEuro2D()
        f.filter(10f, 20f, 0)
        f.filter(10f, 20f, 33)
        assertEquals(10f, f.x, 0.001f)
        assertEquals(20f, f.y, 0.001f)
    }
}
