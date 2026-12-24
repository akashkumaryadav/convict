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

    // ── FR-26: thermal, memory, battery → optional capabilities ──

    private val on = Situation(screenOn = true)
    private fun caps(s: Situation) = PowerPolicy.capabilities(s)
    private fun mode(s: Situation, c: Capability) = caps(s).getValue(c).mode

    @Test fun thermalStatusMapsFromPowerManagerLevels() {
        assertEquals(Thermal.NONE, Thermal.of(0))
        assertEquals(Thermal.MODERATE, Thermal.of(2))
        assertEquals(Thermal.SEVERE, Thermal.of(3))
        assertEquals(Thermal.CRITICAL, Thermal.of(4))
        assertEquals(Thermal.SHUTDOWN, Thermal.of(6))
        assertEquals(Thermal.SHUTDOWN, Thermal.of(99))
        assertEquals(Thermal.NONE, Thermal.of(-1))
    }

    @Test fun coolPhoneRunsEverything() {
        for (t in listOf(Thermal.NONE, Thermal.LIGHT)) {
            assertTrue(caps(on.copy(thermal = t)).values.all { it.mode == CapMode.RUN })
        }
    }

    @Test fun thermalModerateDegradesHeavyFeatures() {
        val s = on.copy(thermal = Thermal.MODERATE)
        assertEquals(CapMode.DEGRADED, mode(s, Capability.GESTURES))
        // An idle resident model doesn't heat the phone; reloading it per command would.
        assertEquals(CapMode.RUN, mode(s, Capability.LLM))
        assertEquals(CapMode.PAUSED, mode(s, Capability.NEURAL_TTS))
        assertEquals(CapMode.RUN, mode(s, Capability.WAKE_WORD))
        assertEquals(CapMode.RUN, mode(s, Capability.SUGGESTIONS))
        assertEquals(CapMode.RUN, mode(s, Capability.LOCATION_ASSISTANT))
    }

    @Test fun thermalSeverePausesHeavyFeaturesButKeepsWakeWord() {
        val s = on.copy(thermal = Thermal.SEVERE)
        for (c in listOf(Capability.GESTURES, Capability.LLM, Capability.NEURAL_TTS, Capability.SUGGESTIONS)) {
            assertEquals(c.name, CapMode.PAUSED, mode(s, c))
        }
        assertEquals(CapMode.RUN, mode(s, Capability.WAKE_WORD))
        assertEquals(CapMode.RUN, mode(s, Capability.LOCATION_ASSISTANT))
    }

    @Test fun thermalCriticalAndAbovePauseEverythingOptional() {
        for (t in listOf(Thermal.CRITICAL, Thermal.EMERGENCY, Thermal.SHUTDOWN)) {
            assertTrue(t.name, caps(on.copy(thermal = t)).values.all { it.mode == CapMode.PAUSED })
        }
    }

    @Test fun memoryPressure() {
        assertEquals(MemoryPressure.CRITICAL, MemoryPressure.fromTrim(15)) // RUNNING_CRITICAL
        assertEquals(MemoryPressure.CRITICAL, MemoryPressure.fromTrim(80)) // COMPLETE
        assertEquals(MemoryPressure.LOW, MemoryPressure.fromTrim(10))      // RUNNING_LOW
        assertNull(MemoryPressure.fromTrim(20))                            // UI_HIDDEN: not pressure
        val low = on.copy(memory = MemoryPressure.LOW)
        assertEquals(CapMode.DEGRADED, mode(low, Capability.LLM))
        assertEquals(CapMode.RUN, mode(low, Capability.NEURAL_TTS))
        val crit = on.copy(memory = MemoryPressure.CRITICAL)
        assertEquals(CapMode.PAUSED, mode(crit, Capability.LLM))
        assertEquals(CapMode.PAUSED, mode(crit, Capability.NEURAL_TTS))
        assertEquals(CapMode.DEGRADED, mode(crit, Capability.GESTURES))
        assertEquals(CapMode.RUN, mode(crit, Capability.WAKE_WORD))
    }

    @Test fun batterySaverAndLowBattery() {
        val saver = on.copy(powerSave = true)
        assertEquals(CapMode.DEGRADED, mode(saver, Capability.GESTURES))
        assertEquals(CapMode.RUN, mode(saver, Capability.LLM)) // RAM, not battery
        val low = on.copy(batteryLow = true)
        assertEquals(CapMode.PAUSED, mode(low, Capability.GESTURES))
        assertEquals(CapMode.PAUSED, mode(low, Capability.NEURAL_TTS))
        assertEquals(CapMode.RUN, mode(low, Capability.LLM))
        // Low battery while charging is not a reason to hold back.
        assertTrue(caps(low.copy(charging = true)).values.all { it.mode == CapMode.RUN })
    }

    @Test fun mostRestrictiveConditionWinsAndThermalExplainsTies() {
        val s = on.copy(thermal = Thermal.MODERATE, batteryLow = true)
        val g = caps(s).getValue(Capability.GESTURES)
        assertEquals(CapMode.PAUSED, g.mode)
        assertEquals("Gestures paused: battery is low", g.en)
        val tie = caps(on.copy(thermal = Thermal.SEVERE, memory = MemoryPressure.CRITICAL)).getValue(Capability.LLM)
        assertEquals("AI model paused: phone is hot", tie.en)
    }

    @Test fun reasonStringsInEnglishAndHindi() {
        val g = caps(on.copy(thermal = Thermal.SEVERE)).getValue(Capability.GESTURES)
        assertEquals("Gestures paused: phone is hot", g.reason("en"))
        assertEquals("जेस्चर रोके गए: फ़ोन बहुत गरम है", g.reason("hi"))
        val tts = caps(on.copy(thermal = Thermal.MODERATE)).getValue(Capability.NEURAL_TTS)
        assertEquals("Natural voice paused: phone is warm", tts.en)
        val llm = caps(on.copy(memory = MemoryPressure.LOW)).getValue(Capability.LLM)
        assertEquals("AI model limited: memory is low", llm.en)
        assertEquals("AI मॉडल सीमित: मेमोरी कम है", llm.hi)
        val wake = caps(on.copy(thermal = Thermal.CRITICAL)).getValue(Capability.WAKE_WORD)
        assertEquals("Wake word paused: phone is overheating", wake.en)
        assertEquals("", caps(on).getValue(Capability.WAKE_WORD).en)
    }

    @Test fun decideAppliesPausesToThePlanWithReasons() {
        val hot = PowerPolicy.decide(on.copy(thermal = Thermal.SEVERE), m, true, 0)
        assertFalse(hot.gestures)
        assertEquals("Gestures paused: phone is hot", hot.gesturesWhy)
        assertFalse(hot.llmResident)
        assertEquals("AI model paused: phone is hot", hot.llmWhy)
        assertTrue(hot.wakeWord)
        assertFalse(hot.allows(Capability.NEURAL_TTS))
        assertFalse(hot.allows(Capability.SUGGESTIONS))
        assertTrue(hot.allows(Capability.LOCATION_ASSISTANT))
        val critical = PowerPolicy.decide(on.copy(thermal = Thermal.CRITICAL), m, true, 0)
        assertFalse(critical.wakeWord)
        assertEquals("Wake word paused: phone is overheating", critical.wakeWhy)
        // Degraded LLM (memory low): not kept resident, but still allowed on demand.
        val tight = PowerPolicy.decide(on.copy(memory = MemoryPressure.LOW), m, true, 0)
        assertFalse(tight.llmResident)
        assertEquals("AI model limited: memory is low", tight.llmWhy)
        assertTrue(tight.allows(Capability.LLM))
        // Degraded gestures keep running (lower frame rate).
        val warm = PowerPolicy.decide(on.copy(thermal = Thermal.MODERATE), m, true, 0)
        assertEquals(CapMode.DEGRADED, warm.mode(Capability.GESTURES))
        assertTrue(warm.gestures)
        assertTrue(warm.llmResident)
        // A base "off" reason (screen off) is not overwritten by a pressure reason.
        val offHot = PowerPolicy.decide(off.copy(thermal = Thermal.SEVERE), m, true, off.screenOffSince)
        assertEquals("screen off — camera released", offHot.gesturesWhy)
        // The idle plan allows everything.
        assertTrue(Capability.entries.all { Plan.ALL_ON.mode(it) == CapMode.RUN })
    }

    @Test fun newlyPausedReportsEachPauseOnce() {
        val cool = PowerPolicy.decide(on, m, true, 0)
        val hot = PowerPolicy.decide(on.copy(thermal = Thermal.SEVERE), m, true, 0)
        val hotter = PowerPolicy.decide(on.copy(thermal = Thermal.CRITICAL), m, true, 0)
        assertEquals(setOf(Capability.GESTURES, Capability.LLM, Capability.NEURAL_TTS, Capability.SUGGESTIONS),
            PowerPolicy.newlyPaused(cool, hot))
        assertEquals(setOf(Capability.WAKE_WORD, Capability.LOCATION_ASSISTANT), PowerPolicy.newlyPaused(hot, hotter))
        assertTrue(PowerPolicy.newlyPaused(hot, hot).isEmpty())
        assertTrue(PowerPolicy.newlyPaused(hot, cool).isEmpty())
    }

    @Test fun hysteresisRisesAtOnceAndFallsOnlyAfterHold() {
        val t = Sticky(Thermal.NONE, holdMs = 120_000)
        assertEquals(Thermal.SEVERE, t.update(Thermal.SEVERE, 0))
        assertNull(t.reviewAt)
        assertEquals(Thermal.SEVERE, t.update(Thermal.MODERATE, 1_000))
        assertEquals(121_000L, t.reviewAt)
        assertEquals(Thermal.SEVERE, t.value(120_999))
        assertEquals(Thermal.MODERATE, t.value(121_000))
        assertNull(t.reviewAt)
    }

    @Test fun hysteresisDoesNotFlap() {
        val t = Sticky(Thermal.NONE, holdMs = 120_000)
        t.update(Thermal.SEVERE, 0)
        t.update(Thermal.MODERATE, 10_000)
        assertEquals(Thermal.SEVERE, t.update(Thermal.SEVERE, 60_000)) // back up: cool-down cancelled
        assertEquals(Thermal.SEVERE, t.update(Thermal.MODERATE, 70_000))
        assertEquals(Thermal.SEVERE, t.value(150_000))                 // hold restarted at 70 s
        assertEquals(Thermal.MODERATE, t.value(190_000))
        // Falling in two steps while cooling: lands on the latest lower reading.
        t.update(Thermal.LIGHT, 200_000)
        t.update(Thermal.NONE, 210_000)
        assertEquals(Thermal.NONE, t.value(320_000))
    }

    @Test fun memorySignalIsMomentaryAndDecays() {
        val mem = Sticky(MemoryPressure.NORMAL, holdMs = 300_000)
        mem.pulse(MemoryPressure.CRITICAL, 0)
        assertEquals(MemoryPressure.CRITICAL, mem.value(299_999))
        assertEquals(MemoryPressure.NORMAL, mem.value(300_000))
    }
}
