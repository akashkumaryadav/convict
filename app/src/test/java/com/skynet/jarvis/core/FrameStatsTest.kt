/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import com.skynet.jarvis.testutil.Alloc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameStatsTest {
    @Test fun emptyTagHasNoSummary() {
        assertNull(FrameStats().summary("Home"))
    }

    @Test fun percentilesMaxAndJankCounts() {
        val s = FrameStats(capacity = 100)
        // 90 smooth frames (8–16 ms), 8 janky (20 ms), 2 severe (40 ms)
        repeat(90) { s.record("Home", 8f + (it % 9)) }
        repeat(8) { s.record("Home", 20f) }
        repeat(2) { s.record("Home", 40f) }
        val m = s.summary("Home")!!
        assertEquals(100, m.frames)
        assertEquals(10, m.janky)   // > 16.6 ms
        assertEquals(2, m.severe)   // > 32 ms
        assertEquals(40f, m.maxMs, 0.001f)
        assertEquals(12f, m.p50Ms, 1.01f)
        assertEquals(20f, m.p95Ms, 0.001f)
        assertEquals(10f, m.jankPct, 0.001f)
        assertTrue(!m.meetsBudget) // p95 above 16.6 ms
    }

    @Test fun windowRollsButCountsAccumulate() {
        val s = FrameStats(capacity = 10)
        repeat(10) { s.record("Setup", 50f) }
        repeat(10) { s.record("Setup", 10f) }
        val m = s.summary("Setup")!!
        assertEquals(20, m.frames)
        assertEquals(10, m.janky)
        assertEquals(10f, m.p95Ms, 0.001f) // percentiles cover the last 10 frames only
        assertEquals(10f, m.maxMs, 0.001f)
        assertTrue(m.meetsBudget)
    }

    @Test fun tagsAreSeparateAndResettable() {
        val s = FrameStats()
        s.record("Home", 10f); s.record("cursor", 30f)
        assertEquals(listOf("Home", "cursor"), s.tags())
        assertEquals(1, s.summary("cursor")!!.janky)
        s.reset()
        assertTrue(s.tags().isEmpty())
    }

    @Test fun intervalsFromVsyncTimestamps() {
        val s = FrameStats()
        var t = 1_000_000_000L
        s.vsync("overlay", t) // first callback only starts the clock
        repeat(5) { t += 16_666_667; s.vsync("overlay", t) }
        t += 50_000_000; s.vsync("overlay", t)
        val m = s.summary("overlay")!!
        assertEquals(6, m.frames)
        assertEquals(1, m.severe)
        s.endVsync("overlay")
        t += 5_000_000_000L; s.vsync("overlay", t) // a gap after the overlay hid is not a frame
        assertEquals(6, s.summary("overlay")!!.frames)
    }

    @Test fun lineReadsWell() {
        val s = FrameStats()
        repeat(20) { s.record("Home", 12f) }
        assertEquals("Home · 20 frames · p50 12.0 ms · p95 12.0 ms · max 12.0 ms · jank 0 (0%) · >32 ms 0", s.summary("Home")!!.line())
    }

    @Test fun recordIsAllocationFree() {
        val s = FrameStats()
        s.record("Home", 1f); s.vsync("cursor", 0L)
        val bytes = Alloc.bytes { s.record("Home", (it % 40).toFloat()); s.vsync("cursor", it * 16_000_000L) } ?: return
        assertTrue("allocated $bytes bytes", bytes < 16_000)
    }
}
