/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.cursor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FittsTest {
    @Test fun followsShannonFormulation() {
        // a + b·log2(D/W + 1): D = 7·W → log2(8) = 3 → a + 3b.
        assertEquals(Fitts.A_MS + 3 * Fitts.B_MS, Fitts.durationMs(700f, 100f).toDouble(), 1.0)
    }

    @Test fun clampedTo120_260() {
        assertEquals(Fitts.MIN_MS, Fitts.durationMs(0f, 100f))
        assertEquals(Fitts.MIN_MS, Fitts.durationMs(5f, 500f))
        assertEquals(Fitts.MAX_MS, Fitts.durationMs(3_000f, 20f))
    }

    @Test fun fartherOrSmallerTakesLonger() {
        assertTrue(Fitts.durationMs(800f, 100f) > Fitts.durationMs(300f, 100f))
        assertTrue(Fitts.durationMs(500f, 40f) > Fitts.durationMs(500f, 200f))
    }

    @Test fun degenerateTargetIsSafe() {
        assertEquals(Fitts.MAX_MS, Fitts.durationMs(2_000f, 0f))
        assertEquals(Fitts.MIN_MS, Fitts.durationMs(-50f, -1f))
    }

    @Test fun animatorScale() {
        assertEquals(0L, Fitts.durationMs(800f, 100f, animatorScale = 0f))
        assertEquals(Fitts.durationMs(700f, 100f) / 2, Fitts.durationMs(700f, 100f, animatorScale = 0.5f), 1)
        // A slow-animation setting never exceeds the travel budget.
        assertEquals(Fitts.MAX_MS, Fitts.durationMs(700f, 100f, animatorScale = 10f))
    }

    private fun assertEquals(a: Long, b: Long, tol: Long) = assertTrue("$a vs $b", kotlin.math.abs(a - b) <= tol)
}
