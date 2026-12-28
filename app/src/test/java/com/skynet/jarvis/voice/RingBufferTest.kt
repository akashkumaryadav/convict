/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** FR-41: the wake word keeps its last few seconds of audio in a fixed buffer (no allocation per frame). */
class RingBufferTest {
    private fun seq(from: Int, n: Int) = ShortArray(n) { (from + it).toShort() }

    @Test fun emptyRingGivesNothing() {
        assertEquals(0, PcmRing(10).snapshot(5).size)
    }

    @Test fun keepsEverythingUntilFull() {
        val r = PcmRing(10)
        r.write(seq(0, 4), 4)
        r.write(seq(4, 3), 3)
        assertEquals(7, r.size)
        assertArrayEquals(seq(0, 7), r.snapshot(10))
        assertArrayEquals(seq(3, 4), r.snapshot(4))
    }

    @Test fun overwritesTheOldestOnceFull() {
        val r = PcmRing(10)
        repeat(5) { r.write(seq(it * 4, 4), 4) } // 0..19
        assertEquals(10, r.size)
        assertArrayEquals(seq(10, 10), r.snapshot(10))
        assertArrayEquals(seq(15, 5), r.snapshot(5))
    }

    @Test fun writesLongerThanTheRingKeepTheTail() {
        val r = PcmRing(6)
        r.write(seq(0, 20), 20)
        assertArrayEquals(seq(14, 6), r.snapshot(6))
    }

    @Test fun honoursTheReadCount() {
        val r = PcmRing(8)
        r.write(seq(0, 8), 3) // only 3 samples were read into an 8-sample frame
        assertArrayEquals(seq(0, 3), r.snapshot(8))
    }

    @Test fun clearForgetsTheAudio() {
        val r = PcmRing(8)
        r.write(seq(0, 8), 8)
        r.clear()
        assertEquals(0, r.snapshot(8).size)
    }

    @Test fun sizedInMilliseconds() {
        assertEquals(16_000 * 3, PcmRing.forMillis(3_000, 16_000).capacity)
    }
}
