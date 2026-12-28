/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PointerMapperTest {
    private val w = 1440; private val h = 3120

    private fun m(mirrored: Boolean = true, rotation: Int = 0, sw: Int = w, sh: Int = h) =
        PointerMapper(sw, sh, mirrored = mirrored, rotationDeg = rotation)

    private val b = PointerMapper.DEFAULT_BOX
    private val midX = (b.left + b.right) / 2
    private val midY = (b.top + b.bottom) / 2

    @Test fun boxCentreToScreenCentre() {
        assertEquals(0.5f, midX, 1e-6f) // the box is centred left-right, so mirroring keeps the centre
        for (mir in listOf(true, false)) {
            val p = m(mir).also { it.map(midX, midY) }
            assertEquals(w / 2f, p.x, 1f); assertEquals(h / 2f, p.y, 1f)
        }
    }

    @Test fun mirroredCameraMovesWithYourHand() {
        // Raw front camera: your hand moving to YOUR right shows up on the image's left.
        val mir = m(mirrored = true).also { it.map(0.3f, midY) }
        assertTrue("x=${mir.x}", mir.x > w / 2f)
        val plain = m(mirrored = false).also { it.map(0.3f, midY) }
        assertTrue("x=${plain.x}", plain.x < w / 2f)
        assertEquals(w - plain.x, mir.x, 1f)
    }

    @Test fun innerBoxReachesEveryCorner() {
        val p = m(mirrored = false)
        val b = PointerMapper.DEFAULT_BOX
        p.map(b.left, b.top); assertEquals(0f, p.x, 1f); assertEquals(0f, p.y, 1f)
        p.map(b.right, b.bottom); assertEquals(w - 1f, p.x, 1f); assertEquals(h - 1f, p.y, 1f)
        p.map(b.left, b.bottom); assertEquals(0f, p.x, 1f); assertEquals(h - 1f, p.y, 1f)
    }

    @Test fun outsideTheBoxClampsToTheEdge() {
        val p = m(mirrored = false)
        p.map(0.01f, -0.2f); assertEquals(0f, p.x, 0f); assertEquals(0f, p.y, 0f)
        p.map(1.3f, 0.99f); assertEquals(w - 1f, p.x, 0f); assertEquals(h - 1f, p.y, 0f)
    }

    @Test fun edgeGain_preciseInTheMiddle_fastAtTheEdges() {
        val p = m(mirrored = false)
        val b = PointerMapper.DEFAULT_BOX
        val half = (b.right - b.left) / 2
        val cx = (b.left + b.right) / 2
        p.map(cx + 0.1f * half, 0.5f)
        val nearCentre = p.x - w / 2f
        assertTrue("centre gain < 1: $nearCentre", nearCentre < 0.1f * w / 2)
        p.map(cx + 0.9f * half, 0.5f)
        val nearEdge = p.x - w / 2f
        assertTrue("edge region expanded: $nearEdge", nearEdge > 0.8f * w / 2 && nearEdge < w / 2f)
        // Monotonic: moving further always moves the pointer further.
        var prev = -1f
        for (i in 0..100) { p.map(b.left + (b.right - b.left) * i / 100f, 0.5f); assertTrue(p.x >= prev); prev = p.x }
    }

    @Test fun displayRotated270() {
        // Landscape (display ROTATION_270, phone turned clockwise): the camera frame was made upright
        // for portrait, so the frame's top is now on your right.
        val sw = h; val sh = w
        val p = m(mirrored = false, rotation = 270, sw = sw, sh = sh)
        val b = PointerMapper.DEFAULT_BOX
        p.map(midX, b.top) // top of the portrait frame
        assertEquals(sw - 1f, p.x, 1f); assertEquals(sh / 2f, p.y, 1f)
        p.map(b.left, midY) // left of the portrait frame = up in landscape
        assertEquals(sw / 2f, p.x, 1f); assertEquals(0f, p.y, 1f)
    }

    @Test fun rotationReusesTheTrackerTransform() {
        // The same convention as HandTracker.upright: rotating by 90 then 270 is the identity.
        val a = HandTracker.upright(0.2f, 0.7f, 0f, 90)
        val back = HandTracker.upright(a.x, a.y, 0f, 270)
        assertEquals(0.2f, back.x, 1e-6f); assertEquals(0.7f, back.y, 1e-6f)
    }
}
