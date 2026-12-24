/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.agent.TaskTracker
import com.skynet.jarvis.core.FakeAlarms
import com.skynet.jarvis.core.FakeRuleDao
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.RoutinePhrases
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.RuleControl
import com.skynet.jarvis.rules.RuleStore
import com.skynet.jarvis.rules.Trigger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** FR-23: preview = a dry run (plan + preflight, nothing executed); pause = never fires. */
class RoutinePreviewTest {
    private val probe = FakeProbe()
    private val exec = FakeExecutor(probe)
    private val tracker = TaskTracker()
    private val receipts = InMemoryReceipts()
    private val c = Coordinator(executor = exec, probe = probe, tracker = tracker, receipts = receipts,
        clock = FakeClock(), scope = CoroutineScope(Dispatchers.Unconfined))

    private fun routine(vararg a: Action, enabled: Boolean = true) =
        Rule(trigger = Trigger.Phrase(listOf("movie night")), actions = a.toList(), once = false, enabled = enabled)

    @Test fun previewNeverExecutesAnything() {
        val p = c.preview(routine(Action.OpenApp("youtube"), Action.SendMessage(listOf("mom"), "hi"), Action.Tap("Library")))
        assertEquals(3, p.steps.size)
        assertTrue("executor was called", exec.ran.isEmpty())
        assertNull("no card", tracker.current)
        assertTrue("no receipt", receipts.recent().isEmpty())
        assertEquals(AssistantState.IDLE, c.state.value)
    }

    @Test fun showsEachStepWithItsExpectationAndRisk() {
        val p = c.preview(routine(Action.OpenApp("youtube"), Action.SystemCmd("volume_level_8"), Action.SendMessage(listOf("mom"), "hi")))
        assertEquals(listOf("Open Youtube", "Set the volume to 8", "Message Mom"), p.steps.map { it.label })
        assertEquals("youtube in front", p.steps[0].expected)
        assertEquals("volume at 8", p.steps[1].expected)
        assertEquals(listOf(PreviewVerdict.RUNS, PreviewVerdict.RUNS, PreviewVerdict.ASKS_FIRST), p.steps.map { it.verdict })
        assertEquals(Risk.OUTBOUND, p.steps[2].risk)
        assertTrue(p.asksFirst)
        assertTrue(p.blockers.isEmpty())
    }

    @Test fun lockedPhoneMarksStepsThatNeedAnUnlock() {
        probe.locked = true
        val p = c.preview(routine(Action.Volume(1), Action.OpenApp("youtube")))
        assertEquals(listOf(PreviewVerdict.RUNS, PreviewVerdict.NEEDS_UNLOCK), p.steps.map { it.verdict })
    }

    @Test fun showsBlockers() {
        probe.a11yOn = false
        probe.denied += Handoff.CALL_PHONE
        val p = c.preview(routine(Action.Tap("Library"), Action.Call("papa")))
        assertEquals(listOf(PreviewVerdict.BLOCKED, PreviewVerdict.BLOCKED), p.steps.map { it.verdict })
        assertTrue(p.steps[0].blocker!!.contains("Accessibility"))
        assertTrue(p.steps[1].blocker!!.contains("call phone"))
        assertEquals(2, p.blockers.size)
        assertTrue(exec.ran.isEmpty())
    }

    @Test fun screenStepsSayTheyCheckTheScreenAtRunTime() {
        val p = c.preview(routine(Action.OpenApp("youtube"), Action.Tap("Library")))
        assertFalse(p.steps[0].checksScreen)
        assertTrue(p.steps[1].checksScreen)
    }

    @Test fun previewKnowsTheRuleIsPaused() {
        assertTrue(c.preview(routine(Action.Volume(1), enabled = false)).paused)
        assertEquals("When I say \"movie night\"", c.preview(routine(Action.Volume(1))).trigger)
    }

    @Test fun verdictLabels() {
        assertEquals("runs directly", PreviewVerdict.RUNS.label)
        assertEquals("would ask first", PreviewVerdict.ASKS_FIRST.label)
        assertEquals("needs unlock", PreviewVerdict.NEEDS_UNLOCK.label)
        assertEquals("blocked", PreviewVerdict.BLOCKED.label)
    }

    // ── paused rules never match or fire ──

    @Test fun pausedRoutineDoesNotMatchItsPhrase() {
        val on = routine(Action.Volume(1))
        assertEquals(on, RoutinePhrases.best("movie night", listOf(on)))
        assertNull(RoutinePhrases.best("movie night", listOf(on.copy(enabled = false))))
    }

    @Test fun pausedRuleDoesNotFire() {
        val now = 1_000L
        val r = Rule(trigger = Trigger.CallEnded, actions = listOf(Action.Call("papa")))
        assertEquals(RuleControl.Firing.ACTIVE, RuleControl.firing(r, now))
        assertEquals(RuleControl.Firing.PAUSED, RuleControl.firing(r.copy(enabled = false), now))
        assertEquals(RuleControl.Firing.EXPIRED, RuleControl.firing(r.copy(expiresAt = 10), now))
    }

    @Test fun pausedTimeRulesAreNotScheduled() = runBlocking {
        val alarms = FakeAlarms()
        val dao = FakeRuleDao()
        val control = RuleControl(RuleStore(dao), alarms)
        val on = Rule(trigger = Trigger.Time(7, 0, "daily"), actions = listOf(Action.Speak("morning")), once = false)
        val off = Rule(trigger = Trigger.Time(8, 0, "daily"), actions = listOf(Action.Speak("x")), once = false, enabled = false)
        RuleStore(dao).save(on); RuleStore(dao).save(off)
        control.rescheduleAll()
        assertEquals(setOf(on.id), alarms.scheduled.keys)
        assertTrue("a paused rule's old alarm is cancelled", off.id in alarms.cancelled)
    }
}
