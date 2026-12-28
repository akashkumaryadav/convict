/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.safety

import com.skynet.jarvis.core.ResKind
import com.skynet.jarvis.core.ResourceRegistry
import com.skynet.jarvis.exec.FakeClock
import com.skynet.jarvis.safety.StepAside.State
import com.skynet.jarvis.safety.UsageEv.Kind.RESUMED
import com.skynet.jarvis.safety.UsageEv.Kind.STOPPED
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StepAsideTest {
    private val bhim = ProtectedAppList.BHIM
    private val phonepe = "com.phonepe.app"
    private val launcher = "com.sec.android.app.launcher"
    private val clock = FakeClock(t = 1_000_000)
    private val protectedApps = ProtectedAppList.defaults().apply { add(phonepe, "PhonePe") }
    private val res = ResourceRegistry(clock = { clock.t })

    /** A phone: the service turns off [offAfterMs] after disableSelf and on [onAfterMs] after reEnable. */
    inner class FakePort : StepAside.Port {
        var on = true
        var offAfterMs: Long? = 120
        var onAfterMs: Long? = 300
        var grant = true
        var usageAccess = true
        val events = mutableListOf<UsageEv>()
        var disables = 0
        var reEnables = 0
        var polls = 0
        val pollTimes = mutableListOf<Long>()
        val notices = mutableListOf<Pair<String, Boolean>>()
        var cleared = 0
        val audit = mutableListOf<String>()
        private var offAt: Long? = null
        private var onAt: Long? = null

        override fun serviceOn(): Boolean {
            offAt?.let { if (clock.t >= it) { on = false; offAt = null } }
            onAt?.let { if (clock.t >= it) { on = true; onAt = null } }
            return on
        }
        override fun disableSelf(): Boolean { disables++; offAfterMs?.let { offAt = clock.t + it }; return true }
        override fun canReEnable() = grant
        override fun reEnable(): Boolean { reEnables++; onAfterMs?.let { onAt = clock.t + it }; return true }
        override fun hasUsageAccess() = usageAccess
        override fun usageEvents(sinceMs: Long): List<UsageEv>? {
            if (!usageAccess) return null
            polls++; pollTimes += clock.t
            return events.filter { it.time >= sinceMs && it.time <= clock.t }
        }
        override fun notifyPaused(app: String, canReEnable: Boolean) { notices += app to canReEnable }
        override fun clearPausedNotice() { cleared++ }
        override fun audit(what: String) { audit += what }
    }

    private val port = FakePort()

    private fun CoroutineScope.aside() = StepAside(port, protectedApps, clock, this, res)

    private fun at(dt: Long, pkg: String, kind: UsageEv.Kind = RESUMED) = UsageEv(pkg, kind, clock.t + dt)

    @Test fun stepsAsideAndWaitsUntilAndroidReportsItOff() = runBlocking {
        val s = aside()
        port.usageAccess = false // no poller in this test
        val t0 = clock.t
        assertTrue(s.stepAside(bhim))
        assertEquals(1, port.disables)
        assertFalse(port.on)
        assertEquals(State.ASIDE, s.state)
        assertEquals(bhim, s.asideFor)
        assertTrue(clock.t - t0 in 120..StepAside.Config().disableTimeoutMs)
        assertTrue(port.audit.any { "BHIM" in it })
    }

    @Test fun disableIsBoundedWhenAndroidIsSlow() = runBlocking {
        val s = aside()
        port.usageAccess = false
        port.offAfterMs = null // never confirms
        val t0 = clock.t
        assertFalse(s.stepAside(bhim))
        assertEquals(StepAside.Config().disableTimeoutMs, clock.t - t0)
        assertEquals(State.ASIDE, s.state) // still watching, so it comes back
    }

    @Test fun nothingToDoWhenAccessibilityIsAlreadyOff() = runBlocking {
        val s = aside()
        port.on = false
        assertTrue(s.stepAside(bhim))
        assertEquals(0, port.disables)
        assertEquals(State.ACTIVE, s.state)
        assertTrue(res.held.value.isEmpty())
    }

    @Test fun aSecondProtectedLaunchWhileAsideDoesNotDisableAgain() = runBlocking {
        val s = aside()
        port.usageAccess = false
        s.stepAside(bhim)
        assertTrue(s.stepAside(phonepe))
        assertEquals(1, port.disables)
        assertEquals(phonepe, s.asideFor)
    }

    @Test fun comesBackWithTheGrantWhenTheProtectedAppLeaves() = runBlocking {
        val s = aside()
        port.events += at(200, bhim)
        port.events += at(5_000, launcher)
        s.stepAside(bhim)
        assertTrue(s.watching)
        assertEquals(listOf(ResKind.POLLER), res.held.value.map { it.kind })
        s.awaitWatch()
        assertEquals(1, port.reEnables)
        assertTrue(port.on)
        assertEquals(State.ACTIVE, s.state)
        assertNull(s.asideFor)
        assertTrue(port.notices.isEmpty())
        assertTrue(res.held.value.isEmpty()) // poller released
        assertFalse(s.watching)
        // ≤1 Hz, and it noticed within ~2 polls of leaving
        assertTrue(port.pollTimes.zipWithNext().all { (a, b) -> b - a >= 1_000 })
        assertTrue(port.polls <= 8)
        assertTrue(port.audit.any { "back on" in it })
    }

    @Test fun withoutTheGrantItPostsOneNotificationInstead() = runBlocking {
        val s = aside()
        port.grant = false
        port.events += at(200, bhim)
        port.events += at(3_000, launcher)
        s.stepAside(bhim)
        s.awaitWatch()
        assertEquals(0, port.reEnables)
        assertEquals(listOf("BHIM" to false), port.notices)
        assertEquals(State.ACTIVE, s.state)
        assertTrue(res.held.value.isEmpty())
    }

    @Test fun withoutUsageAccessItNotifiesAtOnceAndDoesNotPoll() = runBlocking {
        val s = aside()
        port.usageAccess = false
        s.stepAside(bhim)
        assertEquals(listOf("BHIM" to true), port.notices)
        assertFalse(s.watching)
        assertTrue(res.held.value.isEmpty())
        assertEquals(State.ASIDE, s.state)
        // The owner taps "Turn back on".
        assertTrue(s.returnNow())
        assertEquals(1, port.reEnables)
        s.onServiceConnected()
        assertEquals(State.ACTIVE, s.state)
        assertTrue(port.cleared >= 1)
    }

    @Test fun pollingStopsAfterThirtyMinutes() = runBlocking {
        val s = aside()
        port.events += at(200, bhim)
        val t0 = clock.t
        s.stepAside(bhim)
        s.awaitWatch()
        val cap = StepAside.Config().maxAsideMs
        assertTrue(clock.t - t0 in cap..cap + 2_000)
        assertTrue(port.polls <= (cap / 1_000).toInt())
        assertEquals(listOf("BHIM" to true), port.notices) // once
        assertEquals(0, port.reEnables)
        assertFalse(s.watching)
        assertTrue(res.held.value.isEmpty())
        val polls = port.polls
        clock.t += 60_000
        assertEquals(polls, port.polls) // nothing runs afterwards
    }

    @Test fun theLedgerCountsEveryPollAndStopsWithThePoller() = runBlocking {
        val ledger = com.skynet.jarvis.core.PowerLedger(clock = { clock.t })
        res.observer = ledger
        fun row() = ledger.last24h().first { it.feature == com.skynet.jarvis.core.PowerFeature.BANKING_POLLER }
        assertTrue("nothing before banking mode is used", ledger.idle())
        val s = aside()
        port.events += at(200, bhim)
        s.stepAside(bhim)
        s.awaitWatch()
        assertEquals(port.polls, row().polls)
        assertEquals(1, row().starts)
        val after = row()
        clock.t += 10 * 60_000
        assertEquals("no polls and no active time once the poll ended", after, row())
        assertTrue(after.activeMs <= StepAside.Config().maxAsideMs + 2_000)
    }

    @Test fun permissionDialogsAndOneBlipDoNotCountAsLeaving() = runBlocking {
        val s = aside()
        port.events += at(200, bhim)
        port.events += at(1_500, "com.google.android.permissioncontroller")
        port.events += at(4_200, launcher)
        port.events += at(5_500, bhim) // back before a second poll confirms: still in front
        port.events += at(20_000, launcher)
        val t0 = clock.t
        s.stepAside(bhim)
        s.awaitWatch()
        assertEquals(1, port.reEnables)
        assertTrue(clock.t - t0 >= 20_000)
    }

    @Test fun switchingBetweenProtectedAppsKeepsSkynetAside() = runBlocking {
        val s = aside()
        port.events += at(200, bhim)
        port.events += at(2_000, bhim, STOPPED)
        port.events += at(2_100, phonepe)
        port.events += at(15_000, launcher)
        val t0 = clock.t
        s.stepAside(bhim)
        s.awaitWatch()
        assertEquals(1, port.reEnables)
        assertTrue(clock.t - t0 >= 15_000) // not when BHIM went to the back at 2 s
        assertEquals(State.ACTIVE, s.state)
    }

    @Test fun ifTheProtectedAppNeverShowsItComesBack() = runBlocking {
        val s = aside()
        s.stepAside(bhim) // e.g. the UPI chooser was cancelled
        s.awaitWatch()
        assertEquals(1, port.reEnables)
        assertTrue(clock.t - 1_000_000 < 20_000)
    }

    @Test fun killSwitchReleasesThePollerButAStopDoesNot() = runBlocking {
        val s = aside()
        port.events += at(200, bhim)
        s.stepAside(bhim)
        res.releaseAll("stop")
        assertTrue(s.watching)
        res.releaseAll("kill switch", includeSticky = true)
        s.awaitWatch()
        assertFalse(s.watching)
        assertEquals(0, port.reEnables)
    }

    @Test fun ownerTurningItBackOnByHandEndsTheEpisode() = runBlocking {
        val s = aside()
        port.events += at(200, bhim)
        s.stepAside(bhim)
        s.onServiceConnected()
        s.awaitWatch()
        assertEquals(State.ACTIVE, s.state)
        assertFalse(s.watching)
        assertTrue(res.held.value.isEmpty())
    }

    @Test fun gesturesSayWhyOncePerEpisode() = runBlocking {
        val s = aside()
        port.usageAccess = false
        assertNull(s.takePauseNotice())
        s.stepAside(bhim)
        assertTrue(s.takePauseNotice()!!.contains("BHIM"))
        assertNull(s.takePauseNotice())
        port.on = true
        s.onServiceConnected()
        s.stepAside(bhim)
        assertTrue(s.takePauseNotice() != null)
    }

    @Test fun decidesFromUsageEvents() {
        val p = protectedApps
        val t = 10_000L
        fun v(vararg e: UsageEv, now: Long = t + 5_000) = UsageDecider.verdict(e.toList(), p, asideAt = t, now = now)
        assertEquals(UsageDecider.Verdict.InFront(bhim), v(UsageEv(bhim, RESUMED, t + 100)))
        assertEquals(UsageDecider.Verdict.Left, v(UsageEv(bhim, RESUMED, t + 100), UsageEv(launcher, RESUMED, t + 900)))
        assertEquals(UsageDecider.Verdict.InFront(bhim), v(UsageEv(bhim, RESUMED, t + 100), UsageEv("android", RESUMED, t + 900)))
        // Locking the phone stops BHIM but nothing else comes up: wait.
        assertEquals(UsageDecider.Verdict.InFront(bhim), v(UsageEv(bhim, RESUMED, t + 100), UsageEv(bhim, STOPPED, t + 900)))
        // Not seen yet, shortly after stepping aside: still on its way.
        assertEquals(UsageDecider.Verdict.InFront(null), v(now = t + 2_000))
        assertEquals(UsageDecider.Verdict.Left, v(now = t + 11_000))
        // From one protected app to another: still aside, now for PhonePe.
        assertEquals(UsageDecider.Verdict.InFront(phonepe), v(UsageEv(bhim, RESUMED, t + 100), UsageEv(phonepe, RESUMED, t + 900)))
    }
}
