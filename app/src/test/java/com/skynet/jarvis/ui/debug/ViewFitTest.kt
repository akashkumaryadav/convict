/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.debug

import com.skynet.jarvis.testutil.Alloc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewFitTest {
    @Test fun letterboxesA3by4FrameIntoAWideView() {
        val out = FloatArray(4)
        ViewFit.letterbox(800f, 600f, 3f / 4f, out) // view wider than the image: pillarbox
        assertEquals(450f, out[ViewFit.W], 0.01f)
        assertEquals(600f, out[ViewFit.H], 0.01f)
        assertEquals(175f, out[ViewFit.X], 0.01f)
        assertEquals(0f, out[ViewFit.Y], 0.01f)
    }

    @Test fun letterboxesIntoATallView() {
        val out = FloatArray(4)
        ViewFit.letterbox(300f, 800f, 3f / 4f, out)
        assertEquals(300f, out[ViewFit.W], 0.01f)
        assertEquals(400f, out[ViewFit.H], 0.01f)
        assertEquals(200f, out[ViewFit.Y], 0.01f)
    }

    @Test fun fitsABoxMirroredAndCentred() {
        val out = FloatArray(3)
        // x in [-1, 1], y in [0, 2] into 220×220 with 10 px padding → scale 100
        ViewFit.fitMirrored(-1f, 1f, 0f, 2f, 220f, 220f, 10f, out)
        assertEquals(100f, out[ViewFit.SCALE], 0.001f)
        // mirrored: x = -1 lands on the right edge (210), x = 1 on the left (10)
        assertEquals(210f, ViewFit.mx(out, -1f), 0.001f)
        assertEquals(10f, ViewFit.mx(out, 1f), 0.001f)
        assertEquals(10f, ViewFit.my(out, 0f), 0.001f)
        assertEquals(210f, ViewFit.my(out, 2f), 0.001f)
    }

    @Test fun degenerateBoxesDoNotDivideByZero() {
        val out = FloatArray(3)
        ViewFit.fitMirrored(0.5f, 0.5f, 0.5f, 0.5f, 100f, 100f, 10f, out)
        assertTrue(out[ViewFit.SCALE].isFinite())
    }

    @Test fun allocationFree() {
        val a = FloatArray(4); val b = FloatArray(3)
        var sink = 0f
        val bytes = Alloc.bytes { i ->
            ViewFit.letterbox(800f + i % 7, 600f, 0.75f, a)
            ViewFit.fitMirrored(-1f, 1f, 0f, 2f, 220f, 220f, 10f, b)
            sink += ViewFit.mx(b, 0.3f) + ViewFit.my(b, 0.2f)
        } ?: return
        assertTrue("allocated $bytes ($sink)", bytes < 16_000)
    }
}
