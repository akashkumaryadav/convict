/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerLedgerTest {
    private val h = 3_600_000L
    private var now = 100 * h + 10 * 60_000L // 10 minutes past an hour
    private val ledger = PowerLedger(clock = { now })
    private val res = ResourceRegistry(clock = { now }).also { it.observer = ledger }

    private fun row(f: PowerFeature) = ledger.last24h().first { it.feature == f }

    @Test fun idleFeaturesRecordZero() {
        now += 5 * h
        val rows = ledger.last24h()
        assertEquals(PowerFeature.entries.size, rows.size)
        rows.forEach { assertEquals(0L, it.activeMs); assertEquals(0, it.starts); assertEquals(0, it.polls) }
        assertTrue(ledger.idle())
    }

    @Test fun resourceHoldsBecomeActiveTimePerFeature() {
        val mic = res.slot(ResKind.MIC, "wake word")
        mic.acquire(sticky = true)
        now += 90_000
        mic.release()
        val cam = res.acquire(ResKind.CAMERA, "Gesture mode")
        now += 30_000
        res.release(cam)
        assertEquals(90_000L, row(PowerFeature.WAKE_WORD).activeMs)
        assertEquals(1, row(PowerFeature.WAKE_WORD).starts)
        assertEquals(30_000L, row(PowerFeature.GESTURE_CAMERA).activeMs)
        assertEquals(0L, row(PowerFeature.LLM_MODEL).activeMs)
    }

    @Test fun anOpenHoldCountsUpToNow() {
        res.acquire(ResKind.MODEL, "AI model")
        now += 20 * 60_000L
        assertEquals(20 * 60_000L, row(PowerFeature.LLM_MODEL).activeMs)
        assertTrue(!ledger.idle())
    }

    @Test fun forcedReleaseAlsoEndsTheSpan() {
        res.acquire(ResKind.OVERLAY, "Agent session (touch watch, screen-off)")
        now += 4_000
        res.releaseAll("stop")
        now += 60_000
        assertEquals(4_000L, row(PowerFeature.AGENT_SESSION).activeMs)
    }

    @Test fun featuresMapFromKindAndOwner() {
        assertEquals(PowerFeature.WAKE_WORD, PowerFeature.of(ResKind.MIC, "wake word"))
        assertEquals(PowerFeature.VOICE_ID, PowerFeature.of(ResKind.MIC, "voice id take"))
        assertEquals(PowerFeature.VOICE_ID, PowerFeature.of(ResKind.MODEL, "voice id"))
        assertEquals(PowerFeature.VOICE_COMMAND, PowerFeature.of(ResKind.MIC, "speech: command"))
        assertEquals(PowerFeature.LLM_MODEL, PowerFeature.of(ResKind.MODEL, "AI model"))
        assertEquals(PowerFeature.NEURAL_TTS, PowerFeature.of(ResKind.MODEL, "neural voice"))
        assertEquals(PowerFeature.GESTURE_CAMERA, PowerFeature.of(ResKind.CAMERA, "Debug camera"))
        assertEquals(PowerFeature.BANKING_POLLER, PowerFeature.of(ResKind.POLLER, "banking mode"))
        assertEquals(PowerFeature.AGENT_SESSION, PowerFeature.of(ResKind.OVERLAY, "anything"))
        assertEquals(PowerFeature.LOCATION, PowerFeature.of(ResKind.LOCATION, "current location"))
        assertEquals(PowerFeature.WATCH_ME, PowerFeature.of(ResKind.SCREEN_EVENTS, "watch me"))
        assertEquals(PowerFeature.SENSORS, PowerFeature.of(ResKind.SENSOR, "significant motion"))
    }

    @Test fun ticksArePollsOfTheHoldersFeature() {
        val poller = res.slot(ResKind.POLLER, "banking mode")
        poller.acquire()
        repeat(5) { now += 1_000; poller.tick() }
        poller.release()
        poller.tick() // a tick after release is a bug elsewhere, but it is still counted (visible in Debug)
        assertEquals(6, row(PowerFeature.BANKING_POLLER).polls)
        assertEquals(5_000L, row(PowerFeature.BANKING_POLLER).activeMs)
    }

    @Test fun explicitCountersAndSpans() {
        ledger.count(PowerFeature.SUGGESTIONS)
        ledger.count(PowerFeature.SUGGESTIONS, 2)
        ledger.span(PowerFeature.LLM_INFERENCE, 1_250)
        assertEquals(3, row(PowerFeature.SUGGESTIONS).polls)
        assertEquals(1_250L, row(PowerFeature.LLM_INFERENCE).activeMs)
        assertEquals(1, row(PowerFeature.LLM_INFERENCE).starts)
    }

    @Test fun onlyTheLast24HoursCount() {
        ledger.count(PowerFeature.LOCATION)
        ledger.span(PowerFeature.LLM_INFERENCE, 500)
        now += 23 * h
        assertEquals(1, row(PowerFeature.LOCATION).polls)
        now += 2 * h
        assertEquals(0, row(PowerFeature.LOCATION).polls)
        assertEquals(0L, row(PowerFeature.LLM_INFERENCE).activeMs)
    }

    @Test fun aLongHoldIsSplitIntoHourBucketsAndOldHoursDropOff() {
        val t = res.acquire(ResKind.CAMERA, "Gesture mode")
        now += 30 * h // held for 30 h (leak-check aside)
        res.release(t)
        // Only the last 24 hourly buckets count: 23 full hours + the 10 minutes of this hour
        assertEquals(23 * h + 10 * 60_000L, row(PowerFeature.GESTURE_CAMERA).activeMs)
    }

    @Test fun hourlyBreakdownForOneFeature() {
        ledger.span(PowerFeature.LLM_INFERENCE, 1_000)
        now += h
        ledger.span(PowerFeature.LLM_INFERENCE, 2_000)
        val hours = ledger.hourly(PowerFeature.LLM_INFERENCE)
        assertEquals(24, hours.size)
        assertEquals(2_000L, hours.last())
        assertEquals(1_000L, hours[hours.size - 2])
    }

    @Test fun survivesARestart() {
        val mic = res.acquire(ResKind.MIC, "wake word")
        now += 60_000
        res.release(mic)
        ledger.count(PowerFeature.BANKING_POLLER, 7)
        val restored = PowerLedger.decode(ledger.encode(), clock = { now })
        assertEquals(ledger.last24h(), restored.last24h())
        assertEquals(PowerLedger.decode("garbage\n1|NOPE|2|3|4", clock = { now }).last24h(), PowerLedger(clock = { now }).last24h())
    }

    @Test fun summaryLinesSkipIdleFeatures() {
        assertEquals(listOf("Nothing used battery in the last 24 h."), ledger.lines())
        ledger.span(PowerFeature.LLM_INFERENCE, 65_000)
        ledger.count(PowerFeature.BANKING_POLLER, 3)
        assertEquals(listOf("AI model inference · 1m 5s · 1 start", "Banking mode poller · 0s · 3 polls"), ledger.lines())
    }
}
