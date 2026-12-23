/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.context

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerPolicyTest {
    private val m = Modes()
    private val off = Situation(screenOn = false, screenOffSince = 1_000_000)

    @Test fun smartWakeWordFollowsScreenAndContext() {
        assertTrue(PowerPolicy.wakeWord(Situation(screenOn = true), WakeMode.SMART).first)
        assertFalse(PowerPolicy.wakeWord(off, WakeMode.SMART).first)
        assertTrue(PowerPolicy.wakeWord(off.copy(charging = true), WakeMode.SMART).first)
        assertTrue(PowerPolicy.wakeWord(off.copy(headphones = true), WakeMode.SMART).first)
        assertTrue(PowerPolicy.wakeWord(off.copy(carAudio = true), WakeMode.SMART).first)
    }

    @Test fun otherWakeModes() {
        assertTrue(PowerPolicy.wakeWord(off, WakeMode.ALWAYS).first)
        assertFalse(PowerPolicy.wakeWord(off.copy(charging = true), WakeMode.SCREEN_ON).first)
        assertTrue(PowerPolicy.wakeWord(Situation(screenOn = true), WakeMode.SCREEN_ON).first)
    }

    @Test fun gesturesReleaseCameraWhenScreenOffOrFaceDown() {
        assertTrue(PowerPolicy.gestures(Situation(), m).first)
        assertFalse(PowerPolicy.gestures(off, m).first)
        assertFalse(PowerPolicy.gestures(Situation(faceDown = true), m).first)
        assertTrue(PowerPolicy.gestures(Situation(faceDown = true), m.copy(pauseGesturesFaceDown = false)).first)
    }

    @Test fun llmUnloadsAfterIdleScreenOff() {
        val idle = m.llmIdleMs
        val within = PowerPolicy.llm(off, m, off.screenOffSince + idle - 1)
        assertTrue(within.first)
        assertEquals(off.screenOffSince + idle, within.third)
        val after = PowerPolicy.llm(off, m, off.screenOffSince + idle)
        assertFalse(after.first)
        assertNull(after.third)
        assertTrue(PowerPolicy.llm(off.copy(charging = true), m, off.screenOffSince + 10 * idle).first)
        assertTrue(PowerPolicy.llm(Situation(screenOn = true), m, 0).first)
    }

    @Test fun geofencesOnlyWhenUsefulAndAway() {
        assertFalse(PowerPolicy.geofences(false, true, Home.AWAY).first)
        assertFalse(PowerPolicy.geofences(true, false, Home.AWAY).first)
        assertFalse(PowerPolicy.geofences(true, true, Home.AT_HOME).first)
        assertTrue(PowerPolicy.geofences(true, true, Home.AWAY).first)
        assertTrue(PowerPolicy.geofences(true, true, Home.UNKNOWN).first)
    }

    @Test fun decideIsDeterministicAndCarriesReview() {
        val now = off.screenOffSince + 60_000
        val a = PowerPolicy.decide(off, m, true, now)
        assertEquals(a, PowerPolicy.decide(off, m, true, now))
        assertEquals(off.screenOffSince + m.llmIdleMs, a.reviewAt)
        assertFalse(a.wakeWord); assertFalse(a.gestures); assertTrue(a.llmResident)
    }

    @Test fun carAndNavigationHeuristics() {
        assertTrue(SituationEngine.isCar("Hyundai BT", emptySet()))
        assertTrue(SituationEngine.isCar("My Car", emptySet()))
        assertFalse(SituationEngine.isCar("Galaxy Buds3 Pro", emptySet()))
        assertFalse(SituationEngine.isCar("Cardo speaker", emptySet()))
        assertTrue(SituationEngine.isCar("JBL Flip", setOf("jbl flip")))
        assertTrue(LocationAssistant.isNavigation("com.google.android.apps.maps"))
        assertTrue(LocationAssistant.isNavigation("com.waze"))
        assertFalse(LocationAssistant.isNavigation("com.whatsapp"))
    }
}
