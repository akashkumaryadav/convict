/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VerifierTest {
    private val probe = FakeProbe()
    private val clock = FakeClock()
    private val v = Verifier(probe, clock)

    private fun verify(e: Expectation, before: Verifier.Baseline = v.baseline(e)) = runBlocking { v.verify(e, before) }

    @Test fun appEventuallyInFront() {
        probe.onRead = { p, n -> if (n >= 5) p.fg = "com.google.android.youtube" }
        val r = verify(Expectation.AppInFront("YouTube"))
        assertTrue(r is Verification.Verified)
        assertTrue("returns as soon as it holds", clock.t < 1_000)
    }

    @Test fun appNeverInFrontTimesOutAtFourSeconds() {
        val r = verify(Expectation.AppInFront("YouTube"))
        assertTrue(r is Verification.NotObserved)
        assertTrue(clock.t in Expectation.APP_MS..Expectation.APP_MS + 200)
    }

    @Test fun othersTimeOutWithinASecondAndAHalf() {
        val r = verify(Expectation.QueryVisible("lofi"))
        assertTrue(r is Verification.NotObserved)
        assertTrue(clock.t <= Expectation.SHORT_MS + 200)
    }

    @Test fun queryVisible() {
        probe.text = "Search YouTube\nlofi hip hop radio"
        assertTrue(verify(Expectation.QueryVisible("Lofi")) is Verification.Verified)
    }

    @Test fun volumeIsReadBackAndReported() {
        probe.vol = DeviceProbe.Volume(8, 15)
        val r = verify(Expectation.VolumeIs(8, percent = false)) as Verification.Verified
        assertEquals("Volume is 8 of 15.", r.en)
        probe.vol = DeviceProbe.Volume(8, 15)
        assertTrue(verify(Expectation.VolumeIs(50, percent = true)) is Verification.Verified) // round(7.5) = 8
        probe.vol = DeviceProbe.Volume(3, 15)
        val wrong = verify(Expectation.VolumeIs(8, percent = false))
        assertTrue(wrong is Verification.NotObserved)
        assertEquals("Volume is 3 of 15.", (wrong as Verification.NotObserved).en)
    }

    @Test fun volumeChangedOrAlreadyAtTheEnd() {
        val before = v.baseline(Expectation.VolumeChanged(1)) // 5
        probe.vol = DeviceProbe.Volume(6, 15)
        assertEquals("Volume is 6 of 15.", (verify(Expectation.VolumeChanged(1), before) as Verification.Verified).en)
        probe.vol = DeviceProbe.Volume(15, 15)
        val atMax = v.baseline(Expectation.VolumeChanged(1))
        assertTrue(verify(Expectation.VolumeChanged(1), atMax) is Verification.Verified)
        probe.vol = DeviceProbe.Volume(7, 15)
        val stuck = v.baseline(Expectation.VolumeChanged(-1))
        assertTrue(verify(Expectation.VolumeChanged(-1), stuck) is Verification.NotObserved)
    }

    @Test fun textEntered() {
        probe.focused = "hello world"
        assertTrue(verify(Expectation.TextEntered("hello")) is Verification.Verified)
    }

    @Test fun screenChangedAndSettled() {
        val before = v.baseline(Expectation.ScreenChanged)
        probe.onRead = { p, n -> p.hash = if (n < 4) 1 else if (n < 6) 2 else 3 }
        assertTrue(verify(Expectation.ScreenChanged, before) is Verification.Verified)
        probe.onRead = { _, _ -> }
        probe.hash = 9
        val same = v.baseline(Expectation.ScreenChanged)
        assertTrue(verify(Expectation.ScreenChanged, same) is Verification.NotObserved)
    }

    @Test fun cannotSeeTheScreenIsUncheckedNotAFailure() {
        probe.a11yOn = false
        assertEquals(Verification.Unchecked, verify(Expectation.AppInFront("YouTube")))
        assertEquals(Verification.Unchecked, verify(Expectation.ScreenChanged))
        probe.a11yOn = true
        assertEquals(Verification.Unchecked, verify(Expectation.AppInFront("SomeUnknownApp")))
        assertTrue(verify(Expectation.Nothing) is Verification.Verified)
        assertEquals(0L, clock.t)
    }

    @Test fun hindiObservation() {
        probe.vol = DeviceProbe.Volume(4, 15)
        val r = verify(Expectation.VolumeIs(4, percent = false)) as Verification.Verified
        assertEquals("आवाज़ 15 में से 4 है।", r.hi)
    }
}
