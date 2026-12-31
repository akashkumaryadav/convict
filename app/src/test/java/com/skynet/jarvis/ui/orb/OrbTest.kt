/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.orb

import com.skynet.jarvis.exec.AssistantState
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class OrbTest {
    private val set = OrbShapes.build(2400)

    @Test fun fourShapesOfNPointsEach() {
        assertEquals(4, set.shapes.size)
        set.shapes.forEach { assertEquals(2400 * 3, it.size) }
        assertEquals(2400, set.rand.size)
        assertTrue(set.rand.all { it in 0f..1f })
    }

    @Test fun shapesAreSeededSoEveryBuildIsTheSameOrb() {
        val again = OrbShapes.build(2400)
        for (i in 0..3) assertArrayEquals(set.shapes[i], again.shapes[i], 0f)
    }

    @Test fun everyShapeFitsTheOrbAndIsRoughlyCentred() {
        for ((i, s) in set.shapes.withIndex()) {
            var mx = 0.0; var my = 0.0; var maxR = 0f
            for (p in 0 until set.n) {
                val x = s[p * 3]; val y = s[p * 3 + 1]; val z = s[p * 3 + 2]
                assertTrue("shape $i has NaN", !x.isNaN() && !y.isNaN() && !z.isNaN())
                mx += x; my += y; maxR = maxOf(maxR, sqrt(x * x + y * y + z * z))
            }
            assertTrue("shape $i radius $maxR", maxR < 2.3f)
            assertTrue("shape $i off centre x=${mx / set.n}", abs(mx / set.n) < 0.35)
            assertTrue("shape $i off centre y=${my / set.n}", abs(my / set.n) < 0.35)
        }
    }

    @Test fun sphereIsASphere() {
        val s = set.shapes[OrbMode.LISTENING.ordinal]
        for (p in 0 until set.n) {
            val r = sqrt(s[p * 3] * s[p * 3] + s[p * 3 + 1] * s[p * 3 + 1] + s[p * 3 + 2] * s[p * 3 + 2])
            assertEquals(1.55f, r, 0.12f)
        }
    }

    @Test fun morphEasesToTheTargetAndSettles() {
        val m = OrbMorph(OrbMode.LISTENING)
        assertTrue(m.settled)
        m.to(OrbMode.THINKING)
        assertFalse(m.settled)
        assertEquals(1f, m.burst, 0f)
        m.step(1 / 60f)
        assertTrue(m.weights[1] in 0.01f..0.2f) // eases, not jumps
        repeat(240) { m.step(1 / 60f) } // 4 s
        assertTrue(m.settled)
        assertArrayEquals(floatArrayOf(0f, 1f, 0f, 0f), m.weights, 0f)
        assertEquals(1f, m.weights.sum(), 1e-4f)
    }

    @Test fun weightsAlwaysSumToOneMidMorph() {
        val m = OrbMorph(OrbMode.GESTURES)
        m.to(OrbMode.ON_DEVICE)
        repeat(30) { m.step(1 / 60f); assertEquals(1f, m.weights.sum(), 1e-3f) }
        m.to(OrbMode.THINKING) // retarget mid-morph
        repeat(30) { m.step(1 / 60f); assertEquals(1f, m.weights.sum(), 1e-3f) }
    }

    @Test fun aDroppedFrameDoesNotJump() {
        val a = OrbMorph(); a.to(OrbMode.GESTURES); a.step(2f)
        val b = OrbMorph(); b.to(OrbMode.GESTURES); b.step(0.05f)
        assertArrayEquals(b.weights, a.weights, 0f)
    }

    @Test fun reduceMotionSnapsWithoutBurst() {
        val m = OrbMorph(OrbMode.LISTENING, reduceMotion = true)
        m.to(OrbMode.ON_DEVICE)
        assertEquals(0f, m.burst, 0f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 1f), m.weights, 0f)
        assertTrue(m.settled)
    }

    @Test fun modeFollowsTheAssistant() {
        assertEquals(OrbMode.THINKING, OrbMode.of(AssistantState.WORKING, wakeWord = true, gestures = true))
        assertEquals(OrbMode.THINKING, OrbMode.of(AssistantState.REVIEW, wakeWord = false, gestures = false))
        assertEquals(OrbMode.LISTENING, OrbMode.of(AssistantState.LISTENING, wakeWord = false, gestures = true))
        assertEquals(OrbMode.LISTENING, OrbMode.of(AssistantState.NEEDS_INPUT, wakeWord = false, gestures = false))
        assertEquals(OrbMode.GESTURES, OrbMode.of(AssistantState.IDLE, wakeWord = true, gestures = true))
        assertEquals(OrbMode.LISTENING, OrbMode.of(AssistantState.IDLE, wakeWord = true, gestures = false))
        assertEquals(OrbMode.ON_DEVICE, OrbMode.of(AssistantState.IDLE, wakeWord = false, gestures = false))
        assertEquals(OrbMode.ON_DEVICE, OrbMode.of(AssistantState.COMPLETED, wakeWord = false, gestures = false))
    }

    @Test fun projectionKeepsEveryParticleOnScreenAndCentred() {
        val p = OrbProjector(set)
        p.project(floatArrayOf(1f, 0f, 0f, 0f), 0.3f, 1.1f, 0f, 0.05f, 0f, 1000, 1000)
        assertEquals(set.n, p.count.sum())
        var sx = 0.0; var sy = 0.0
        for (b in 0 until OrbProjector.BUCKETS) for (i in 0 until p.count[b]) {
            val x = p.points[b][i * 2]; val y = p.points[b][i * 2 + 1]
            assertTrue(x in 0f..1000f && y in 0f..1000f)
            sx += x; sy += y
        }
        assertEquals(500.0, sx / set.n, 25.0)
        assertEquals(500.0, sy / set.n, 25.0)
        // Near and far halves both populated, and all three colour steps used.
        assertTrue((0 until 3).all { p.count[it * 2] > 0 && p.count[it * 2 + 1] > 0 })
    }

    @Test fun zeroSizeProjectsNothing() {
        val p = OrbProjector(set)
        p.project(floatArrayOf(1f, 0f, 0f, 0f), 0f, 0f, 0f, 0f, 0f, 0, 0)
        assertEquals(0, p.count.sum())
    }

    @Test fun aFrameIsAllocationFreeAndFast() {
        val p = OrbProjector(set)
        val m = OrbMorph(); m.to(OrbMode.THINKING)
        repeat(50) { m.step(1 / 60f); p.project(m.weights, 0.2f, it * 0.01f, it / 60f, 0.06f, m.burst, 1080, 1080) } // warm up
        val bytes = com.skynet.jarvis.testutil.Alloc.bytes(warmup = 50, iterations = 300) { i ->
            m.step(1 / 60f); p.project(m.weights, 0.2f, i * 0.01f, i / 60f, 0.06f, m.burst, 1080, 1080)
        }
        if (bytes != null) assertTrue("allocated $bytes", bytes < 16_000)
        val t0 = System.nanoTime()
        repeat(200) { p.project(m.weights, 0.2f, it * 0.01f, it / 60f, 0.06f, 0.5f, 1080, 1080) }
        val ms = (System.nanoTime() - t0) / 1e6 / 200
        assertTrue("projection took %.2f ms".format(ms), ms < 4.0) // the JVM test box; the phone is faster
    }
}

class OrbPacerTest {
    private val base = OrbPacer.Input(visible = true, motion = true, powerSave = false, settled = true,
        touching = false, spinning = false, voice = false, msSinceWake = 0)

    @Test fun hiddenOrMotionOffNeverAnimates() {
        assertEquals(OrbPacer.Rate.STOP, OrbPacer.rate(base.copy(visible = false, settled = false, touching = true)))
        assertEquals(OrbPacer.Rate.STOP, OrbPacer.rate(base.copy(motion = false, settled = false)))
    }

    @Test fun movementRunsAtFullRate() {
        assertEquals(OrbPacer.Rate.FULL, OrbPacer.rate(base.copy(settled = false)))
        assertEquals(OrbPacer.Rate.FULL, OrbPacer.rate(base.copy(touching = true)))
        assertEquals(OrbPacer.Rate.FULL, OrbPacer.rate(base.copy(spinning = true)))
        assertEquals(OrbPacer.Rate.FULL, OrbPacer.rate(base.copy(voice = true, powerSave = true)))
    }

    @Test fun idleSpinIsHalfRateThenSleeps() {
        assertEquals(OrbPacer.Rate.IDLE, OrbPacer.rate(base.copy(msSinceWake = 1_000)))
        assertEquals(OrbPacer.Rate.STOP, OrbPacer.rate(base.copy(msSinceWake = com.skynet.jarvis.ui.neo.Tokens.Motion.ORB_IDLE_SLEEP_MS)))
    }

    @Test fun batterySaverDropsTheIdleSpin() {
        assertEquals(OrbPacer.Rate.STOP, OrbPacer.rate(base.copy(powerSave = true, msSinceWake = 10)))
    }
}
