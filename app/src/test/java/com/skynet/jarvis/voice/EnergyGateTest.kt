/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import com.skynet.jarvis.voice.EnergyGate.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class EnergyGateTest {
    @Test fun quietRoomIsSkipped() {
        val g = EnergyGate()
        repeat(200) { assertEquals(Decision.SKIP, g.offer(-66f)) }
    }

    @Test fun speechStartsFeedsHangsOverThenEnds() {
        val g = EnergyGate()
        repeat(50) { g.offer(-65f) }
        assertEquals(Decision.START, g.offer(-30f))
        assertEquals(Decision.FEED, g.offer(-28f))
        repeat(16) { assertEquals(Decision.FEED, g.offer(-65f)) } // hangover 800 ms
        assertEquals(Decision.END, g.offer(-65f))
        assertEquals(Decision.SKIP, g.offer(-65f))
    }

    @Test fun floorAdaptsDownQuickly() {
        val g = EnergyGate(initialFloorDb = -45f)
        repeat(30) { g.offer(-70f) }
        assertTrue("floor ${g.noiseFloorDb}", g.noiseFloorDb < -65f)
        assertEquals(-58f, g.thresholdDb, 0.01f) // never below the absolute minimum
    }

    @Test fun loudRoomCapsFloorSoSpeechStillPasses() {
        val g = EnergyGate()
        repeat(20_000) { g.offer(-35f) } // TV on for ~17 minutes
        assertTrue(g.noiseFloorDb <= -40f)
        g.reset()
        assertEquals(Decision.START, g.offer(-25f))
    }

    @Test fun levelDb() {
        val n = 800
        val full = ShortArray(n) { (sin(2 * PI * it / 40) * 32767).toInt().toShort() }
        assertEquals(-3f, EnergyGate.levelDb(full, n), 0.2f)
        assertEquals(-120f, EnergyGate.levelDb(ShortArray(n), n), 0.01f)
    }
}
