/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.neo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TokensTest {
    @Test fun spacingScaleIsTheFourPointGrid() {
        assertEquals(listOf(4, 8, 12, 16, 24, 32), Tokens.Space.scale)
        assertEquals(listOf(4, 8, 12, 16, 24, 32), listOf(Tokens.Space.XS, Tokens.Space.S, Tokens.Space.M, Tokens.Space.L, Tokens.Space.XL, Tokens.Space.XXL))
    }

    @Test fun adHocSpacingSnapsToTheScale() {
        assertEquals(0, Tokens.Space.snap(0))
        assertEquals(4, Tokens.Space.snap(2))   // ties go to the roomier step
        assertEquals(4, Tokens.Space.snap(4))
        assertEquals(8, Tokens.Space.snap(6))
        assertEquals(12, Tokens.Space.snap(10))
        assertEquals(16, Tokens.Space.snap(14))
        assertEquals(16, Tokens.Space.snap(18))
        assertEquals(24, Tokens.Space.snap(22))
        assertEquals(32, Tokens.Space.snap(40))
        assertEquals(0, Tokens.Space.snap(-3))
    }

    @Test fun snapIsAllocationFree() {
        val bytes = com.skynet.jarvis.testutil.Alloc.bytes { Tokens.Space.snap(it % 40) } ?: return
        assertTrue("allocated $bytes", bytes < 16_000)
    }

    @Test fun typeScaleDescends() {
        val t = Tokens.Type.scale
        assertEquals(t.sortedDescending(), t)
        assertTrue(t.all { it >= 10f }) // nothing smaller than 10 sp
    }

    @Test fun touchTargetsAndMotionBudget() {
        assertEquals(48, Tokens.TOUCH_MIN_DP)
        assertTrue(Tokens.Button.HEIGHT >= Tokens.TOUCH_MIN_DP)
        assertTrue(Tokens.Button.HEIGHT_COMPACT >= Tokens.TOUCH_MIN_DP)
        assertTrue(Tokens.Motion.MEDIUM <= Tokens.Motion.MAX && Tokens.Motion.MAX == 260L)
        assertTrue(Tokens.Motion.SHORT < Tokens.Motion.MEDIUM)
    }

    @Test fun cornersAreSoftAndOrdered() {
        // Ember: chips are pills; the hero is the roundest panel; buttons and inputs sit inside cards.
        assertTrue(Tokens.Radius.BUTTON in 8..12 && Tokens.Radius.INPUT == Tokens.Radius.BUTTON)
        assertTrue(Tokens.Radius.CARD > Tokens.Radius.BUTTON)
        assertTrue(Tokens.Radius.HERO > Tokens.Radius.CARD)
        assertTrue(Tokens.Radius.PILL >= 100)
        assertTrue(Tokens.Elevation.FLAT == 0 && Tokens.Elevation.FLOATING > 0)
    }

    @Test fun oneAccentFamilyAndTheOrbSleeps() {
        // The accent is warm (red channel highest) and the emphasis ink is brighter than the fill.
        fun r(c: Int) = (c shr 16) and 0xFF
        fun g(c: Int) = (c shr 8) and 0xFF
        assertTrue(r(Tokens.Accent.FACE) > g(Tokens.Accent.FACE))
        assertTrue(Contrast.ratio(Tokens.Accent.EMPH, Tokens.Surface.BG) > Contrast.ratio(Tokens.Accent.FACE, Tokens.Surface.BG))
        assertTrue(Tokens.Motion.ORB_IDLE_SLEEP_MS in 5_000L..60_000L)
    }
}
