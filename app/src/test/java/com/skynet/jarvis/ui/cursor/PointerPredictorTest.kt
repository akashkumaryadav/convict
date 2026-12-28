/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.cursor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PointerPredictorTest {
    @Test fun emptyHasNothing() {
        val p = PointerPredictor()
        assertFalse(p.at(100))
    }

    @Test fun oneSampleHolds() {
        val p = PointerPredictor()
        p.add(0, 100f, 200f)
        assertTrue(p.at(16))
        assertEquals(100f, p.x, 0f); assertEquals(200f, p.y, 0f)
    }

    @Test fun extrapolatesLinearlyBetweenCameraFrames() {
        val p = PointerPredictor()
        p.add(0, 0f, 0f)
        p.add(33, 33f, -66f) // 1 px/ms right, 2 px/ms up
        p.at(33 + 16) // next vsync, half a camera frame later
        assertEquals(49f, p.x, 0.01f); assertEquals(-98f, p.y, 0.01f)
    }

    @Test fun predictsAtMostOneCameraFrameAhead() {
        val p = PointerPredictor()
        p.add(0, 0f, 0f)
        p.add(33, 33f, 0f)
        p.at(33 + 200) // camera stalled: don't fly off
        assertEquals(66f, p.x, 0.01f)
    }

    @Test fun renderTimeBeforeTheSampleDoesNotGoBack() {
        val p = PointerPredictor()
        p.add(0, 0f, 0f); p.add(33, 33f, 0f)
        p.at(20)
        assertEquals(33f, p.x, 0.01f)
    }

    @Test fun stillHandStaysStill() {
        val p = PointerPredictor()
        for (i in 0..5) p.add(i * 33L, 400f, 400f)
        for (k in 0..3) { p.at(165 + k * 8L); assertEquals(400f, p.x, 0f) }
    }

    @Test fun resetClears() {
        val p = PointerPredictor()
        p.add(0, 1f, 1f); p.reset()
        assertFalse(p.at(10))
    }
}
