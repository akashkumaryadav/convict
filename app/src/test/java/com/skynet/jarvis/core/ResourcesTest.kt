/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourcesTest {
    private var now = 1_000L
    private val logs = mutableListOf<String>()
    private val reg = ResourceRegistry(clock = { now }, log = { logs += it })

    @Test fun acquireShowsInHeldAndReleaseRemoves() {
        val t = reg.acquire(ResKind.MIC, "speech")
        assertEquals(listOf(ResKind.MIC), reg.held.value.map { it.kind })
        assertEquals("speech", reg.held.value.single().owner)
        assertEquals(1_000L, reg.held.value.single().since)
        assertTrue(reg.release(t))
        assertTrue(reg.held.value.isEmpty())
    }

    @Test fun releaseByHolderDoesNotCallItsCallback() {
        var calls = 0
        val t = reg.acquire(ResKind.CAMERA, "gestures") { calls++ }
        reg.release(t)
        assertEquals(0, calls)
    }

    @Test fun doubleReleaseIsSafe() {
        val t = reg.acquire(ResKind.MIC, "speech")
        assertTrue(reg.release(t))
        assertFalse(reg.release(t))
        assertFalse(reg.release(424242L))
        assertTrue(reg.held.value.isEmpty())
    }

    @Test fun releaseAllCallsEveryCallbackOnceEvenIfOneThrows() {
        val calls = mutableListOf<String>()
        reg.acquire(ResKind.MIC, "speech") { calls += "mic" }
        reg.acquire(ResKind.AUDIO_FOCUS, "session") { error("boom") }
        reg.acquire(ResKind.MODEL, "llm") { calls += "model" }
        val n = reg.releaseAll("stop")
        assertEquals(3, n)
        assertEquals(listOf("mic", "model"), calls.sorted())
        assertTrue(reg.held.value.isEmpty())
        assertTrue(logs.any { "boom" in it })
        // Second call: nothing left, no callback runs again.
        assertEquals(0, reg.releaseAll("stop again"))
        assertEquals(2, calls.size)
    }

    @Test fun releaseAllKeepsStickyServiceHandlesUnlessAsked() {
        var wake = 0
        var focus = 0
        reg.acquire(ResKind.MIC, "wake word", sticky = true) { wake++ }
        reg.acquire(ResKind.AUDIO_FOCUS, "session") { focus++ }
        reg.releaseAll("stop")
        assertEquals(0, wake)
        assertEquals(1, focus)
        assertEquals(listOf("wake word"), reg.held.value.map { it.owner })
        reg.releaseAll("kill switch", includeSticky = true)
        assertEquals(1, wake)
        assertTrue(reg.held.value.isEmpty())
    }

    @Test fun callbackThatReleasesItsOwnTokenDoesNotDeadlockOrDoubleCount() {
        var t = 0L
        var calls = 0
        t = reg.acquire(ResKind.MODEL, "llm") { calls++; reg.release(t) }
        assertEquals(1, reg.releaseAll("memory"))
        assertEquals(1, calls)
    }

    @Test fun leakWhenHeldLongerThanBudget() {
        reg.acquire(ResKind.MIC, "speech", budgetMs = 60_000)
        reg.acquire(ResKind.MODEL, "llm", budgetMs = null) // resident by design: never a leak
        now += 59_999
        assertTrue(reg.checkLeaks().isEmpty())
        now += 2
        val leaks = reg.checkLeaks()
        assertEquals(listOf("speech"), leaks.map { it.owner })
        assertTrue(logs.any { "leak" in it && "speech" in it })
        // Reported once, not on every check.
        val before = logs.size
        reg.checkLeaks()
        assertEquals(before, logs.size)
        assertEquals(1, reg.leaks().size)
    }

    @Test fun defaultBudgetsComeFromTheKind() {
        reg.acquire(ResKind.WAKE_LOCK, "x")
        now += ResKind.WAKE_LOCK.budgetMs!! + 1
        assertEquals(1, reg.checkLeaks().size)
        assertEquals(null, ResKind.MODEL.budgetMs)
    }

    @Test fun endTaskForceReleasesAndReportsWhatTheTaskLeftBehind() {
        val calls = mutableListOf<String>()
        val mic = reg.acquire(ResKind.MIC, "speech", task = "voice") { calls += "mic" }
        reg.acquire(ResKind.AUDIO_FOCUS, "session", task = "voice") { calls += "focus" }
        reg.acquire(ResKind.CAMERA, "gestures") { calls += "camera" }
        reg.release(mic) // released properly
        val left = reg.endTask("voice")
        assertEquals(listOf("session"), left.map { it.owner })
        assertEquals(listOf("focus"), calls)
        assertEquals(listOf("gestures"), reg.held.value.map { it.owner })
        assertTrue(logs.any { "leak" in it && "session" in it })
        assertTrue(reg.endTask("voice").isEmpty())
    }

    @Test fun summaryIsReadable() {
        assertEquals("nothing held", reg.summary())
        reg.acquire(ResKind.MIC, "wake word", sticky = true)
        now += 65_000
        assertEquals("MIC · wake word · 1m 5s", reg.summary())
    }

    @Test fun slotAcquiresOnceAndReacquiresAfterForcedRelease() {
        val slot = reg.slot(ResKind.CAMERA, "gestures")
        var released = 0
        slot.acquire { released++ }
        slot.acquire { released++ } // already held: no second handle
        assertEquals(1, reg.held.value.size)
        assertTrue(slot.held)
        reg.releaseAll("stop")
        assertEquals(1, released)
        assertFalse(slot.held)
        slot.acquire { released++ } // stale token: acquires a fresh handle
        assertEquals(1, reg.held.value.size)
        slot.release()
        slot.release()
        assertTrue(reg.held.value.isEmpty())
    }
}
