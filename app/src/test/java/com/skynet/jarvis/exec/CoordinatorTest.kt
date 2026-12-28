/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.actions.ActionContext
import com.skynet.jarvis.agent.Confirmation
import com.skynet.jarvis.agent.Phase
import com.skynet.jarvis.agent.StepState
import com.skynet.jarvis.agent.TaskTracker
import com.skynet.jarvis.os.Cmd
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.Trigger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pretends to be the phone: opening an app brings it to the front, volume moves, taps change the screen. */
class FakeExecutor(private val probe: FakeProbe) : Executor {
    val ran = mutableListOf<Step>()
    /** Return non-null to override the default behaviour for a step. */
    var script: suspend (Step, Int) -> StepOutcome? = { _, _ -> null }
    override var canFinishWithModel = false

    val actions: List<Action> get() = ran.mapNotNull { (it as? Step.Do)?.action }

    override suspend fun run(step: Step, ctx: ActionContext): StepOutcome {
        ran += step
        script(step, ran.size)?.let { return it }
        when (step) {
            is Step.Do -> when (val a = step.action) {
                is Action.OpenApp -> probe.fg = probe.packageFor(a.name)
                is Action.Volume -> probe.vol = probe.vol?.let { it.copy(level = (it.level + a.steps).coerceIn(0, it.max)) }
                is Action.Tap, is Action.Scroll -> probe.hash = (probe.hash ?: 0) + 1
                is Action.Speak -> return StepOutcome.ok(a.text)
                else -> Unit
            }
            is Step.Screen -> when (val c = step.cmd) {
                is Cmd.Open -> probe.fg = probe.packageFor(c.app)
                is Cmd.Search -> { c.app?.let { probe.fg = probe.packageFor(it) }; probe.text = "results for ${c.query}" }
                else -> probe.hash = (probe.hash ?: 0) + 1
            }
            is Step.Skill -> when (val op = step.step.op) {
                is com.skynet.jarvis.skills.SkillOp.Open -> probe.fg = probe.packageFor(op.app)
                else -> probe.hash = (probe.hash ?: 0) + 1
            }
            is Step.ModelGoal -> return StepOutcome.ok("Done.")
        }
        return StepOutcome.ok()
    }
}

class FakeGate(private val probe: FakeProbe, var answer: Boolean = true) : UnlockGate {
    val asked = mutableListOf<String>()
    var onAsk: () -> Unit = {}
    override fun locked() = probe.locked
    override suspend fun unlock(what: String): Boolean {
        asked += what
        onAsk()
        if (answer) probe.locked = false
        return answer
    }
}

class CoordinatorTest {
    private val probe = FakeProbe()
    private val exec = FakeExecutor(probe)
    private val tracker = TaskTracker()
    private val clock = FakeClock()
    private val receipts = InMemoryReceipts()
    private val saved = mutableListOf<Rule>()
    private val store = InMemoryLedgerStore()
    private val c = Coordinator(
        executor = exec, probe = probe, tracker = tracker, ledger = ActionLedger(store), receipts = receipts,
        saver = { saved += it }, clock = clock, scope = CoroutineScope(Dispatchers.Unconfined),
    )
    private val gate = FakeGate(probe).also { c.unlockGate = it }

    private fun now(vararg a: Action) = Rule(actions = a.toList())
    private fun req(source: Source, vararg a: Action, approval: Approval = Approval.Given, id: String = java.util.UUID.randomUUID().toString()) =
        Request(source, now(*a), approval = approval, id = id)
    private fun run(r: Request) = runBlocking { withTimeout(5_000) { c.run(r) } }
    private val yes = Approval.Voice({ "yes" })

    // ── FR-06 / FR-24: one coordinator, one set of rules for every source ──

    @Test fun allSourcesShareChecks() {
        for (source in Source.values()) {
            probe.locked = true
            gate.answer = false
            val r = run(req(source, Action.Pay("shop", 10.0), approval = yes))
            assertEquals(source.name, ReceiptStatus.HANDOFF, r.status)
            assertEquals(Handoff.Unlock, r.handoff)
        }
        assertEquals(Source.values().size, gate.asked.size)
        assertTrue("nothing was paid", exec.ran.isEmpty())
    }

    @Test fun automationNeedsSameApproval() = runBlocking {
        val r = async { c.run(req(Source.RULE, Action.Reply("on my way"), approval = Approval.Card(timeoutMs = 5_000))) }
        while (tracker.current?.confirmation == null) yield()
        assertEquals(AssistantState.REVIEW, c.state.value)
        tracker.resolve(tracker.current!!.confirmation!!.id, false)
        assertEquals(ReceiptStatus.DECLINED, r.await().status)
        assertTrue(exec.ran.isEmpty())

        val ok = async { c.run(req(Source.RULE, Action.Reply("on my way"), approval = Approval.Card(timeoutMs = 5_000))) }
        while (tracker.current?.confirmation == null) yield()
        tracker.resolve(tracker.current!!.confirmation!!.id, true)
        assertEquals(ReceiptStatus.COMPLETED, ok.await().status)
        assertEquals(listOf<Action>(Action.Reply("on my way")), exec.actions)
    }

    @Test fun unansweredReviewFromAnAutomationIsNo() {
        val r = run(req(Source.RULE, Action.Call("papa"), approval = Approval.Card(timeoutMs = 50)))
        assertEquals(ReceiptStatus.DECLINED, r.status)
        assertTrue(exec.ran.isEmpty())
    }

    @Test fun destructiveTapIsReviewedEvenWhenTheGoalAsksForIt() {
        var asked: String? = null
        val r = run(req(Source.VOICE, Action.ScreenAct("buy the first headphones on amazon"), approval = Approval.Voice({ q -> asked = q; "no" })))
        assertNotNull(asked)
        assertEquals(ReceiptStatus.DECLINED, r.status)
        assertTrue(exec.ran.isEmpty())
    }

    @Test fun quickThingsRunWithoutReview() {
        val r = run(req(Source.VOICE, Action.SystemCmd("flashlight_on"), approval = Approval.Voice({ error("must not ask") })))
        assertEquals(ReceiptStatus.COMPLETED, r.status)
    }

    // ── FR-01 / FR-03 / FR-15: expected outcomes, observed ──

    @Test fun reportsObservedVolume() {
        val r = run(req(Source.VOICE, Action.Volume(2)))
        assertEquals(ReceiptStatus.COMPLETED, r.status)
        assertEquals("Volume is 7 of 15.", r.reply)
        assertEquals("Volume is 7 of 15.", receipts.recent().first().steps.single().observed)
    }

    @Test fun nextStepStartsOnlyWhenThePreviousOneIsVerified() {
        exec.script = { s, _ -> if (s is Step.Do && s.action is Action.OpenApp) StepOutcome.ok("Opening YouTube.") else null } // never comes up
        val r = run(req(Source.VOICE, Action.OpenApp("youtube"), Action.Tap("Library")))
        assertEquals(ReceiptStatus.FAILED, r.status)
        assertTrue(r.reply, r.reply.contains("didn't come to the front"))
        assertFalse("the tap never ran in the wrong app", exec.actions.any { it is Action.Tap })
        assertEquals(3, exec.actions.count { it is Action.OpenApp }) // 1 + 2 bounded retries
    }

    @Test fun lastStepNotConfirmedIsReportedHonestly() {
        probe.fg = "com.google.android.youtube"
        exec.script = { _, _ -> StepOutcome.ok("Searching lofi.") } // the query never shows up
        val r = run(req(Source.VOICE, Action.OpenApp("youtube", "lofi")))
        assertEquals(ReceiptStatus.COMPLETED, r.status)
        assertTrue(r.reply, r.reply.contains("couldn't confirm"))
        assertEquals(StepStatus.UNCONFIRMED, receipts.recent().first().steps.single().status)
    }

    // ── FR-04: bounded retries, first failure explained ──

    @Test fun stopsAtFirstFailureAndExplains() {
        exec.script = { s, _ ->
            if (s is Step.Do && s.action is Action.Tap) StepOutcome(false, "I can't see Library on the screen.", Failure.PERMANENT) else null
        }
        val r = run(req(Source.VOICE, Action.OpenApp("youtube"), Action.Tap("Library"), Action.Speak("done")))
        assertEquals(ReceiptStatus.FAILED, r.status)
        assertTrue(r.reply, r.reply.contains("Step 2"))
        assertTrue(r.reply, r.reply.contains("I can't see Library on the screen."))
        assertTrue(r.reply, r.reply.endsWith("I stopped there."))
        assertFalse(exec.actions.any { it is Action.Speak })
        assertEquals(listOf(StepState.DONE, StepState.FAILED, StepState.SKIPPED), tracker.current!!.steps.map { it.state })
        assertEquals(AssistantState.ERROR, c.state.value)
    }

    @Test fun recoverableIdempotentStepsRetry() {
        exec.script = { s, n -> if (s is Step.Do && s.action is Action.OpenApp && n < 3) StepOutcome(false, "Busy.", Failure.RECOVERABLE) else null }
        assertEquals(ReceiptStatus.COMPLETED, run(req(Source.VOICE, Action.OpenApp("youtube"))).status)
        assertEquals(3, exec.ran.size)
        assertEquals(3, receipts.recent().first().steps.single().attempts)
    }

    @Test fun outboundStepsNeverRetry() {
        exec.script = { _, _ -> StepOutcome(false, "Network hiccup.", Failure.RECOVERABLE) }
        assertEquals(ReceiptStatus.FAILED, run(req(Source.VOICE, Action.Call("papa"))).status)
        assertEquals(1, exec.ran.size)
    }

    @Test fun aSingleActionFailureSaysJustWhy() {
        exec.script = { _, _ -> StepOutcome(false, "I couldn't find papa in your contacts.", Failure.PERMANENT) }
        assertEquals("I couldn't find papa in your contacts.", run(req(Source.VOICE, Action.Call("papa"))).reply)
    }

    // ── FR-05: request ids ──

    @Test fun duplicateRequestIdIsDropped() {
        run(req(Source.SUGGESTION, Action.Volume(1), id = "s1"))
        assertEquals(ReceiptStatus.DUPLICATE, run(req(Source.SUGGESTION, Action.Volume(1), id = "s1")).status)
        assertEquals(1, exec.ran.size)
    }

    @Test fun interruptedOutboundStepIsNeverReplayed() {
        ActionLedger(store).apply { admit("r9"); started("r9", 0, false); done("r9", 0); started("r9", 1, outbound = true) }
        val fresh = Coordinator(exec, probe, tracker, ActionLedger(store), receipts, clock = clock)
        val r = runBlocking { fresh.run(req(Source.RULE, Action.Speak("hi"), Action.SendMessage(listOf("mom"), "hi"), id = "r9")) }
        assertEquals(ReceiptStatus.FAILED, r.status)
        assertTrue("done step skipped, outbound not replayed", exec.ran.isEmpty())
        assertTrue(r.reply, r.reply.contains("won't repeat"))
    }

    // ── FR-07: stop ──

    @Test fun stopCancelsRunningAndQueued() = runBlocking {
        val blocked = CompletableDeferred<StepOutcome>()
        exec.script = { _, n -> if (n == 1) blocked.await() else null }
        var hooked = 0
        c.addStopHook { hooked++ }
        val first = async { c.run(req(Source.VOICE, Action.OpenApp("youtube"), Action.Tap("Library"))) }
        val second = async { c.run(req(Source.RULE, Action.Speak("later"))) }
        while (exec.ran.isEmpty()) yield()
        yield()
        assertEquals(2, c.stopAll())
        assertEquals(ReceiptStatus.STOPPED, first.await().status)
        assertEquals(ReceiptStatus.STOPPED, second.await().status)
        assertEquals(1, exec.ran.size)
        assertEquals(1, hooked)
        assertEquals(Phase.CANCELLED, tracker.current!!.phase)
        assertEquals(AssistantState.STOPPED, c.state.value)
    }

    @Test fun stopCancelsAPendingConfirmation() = runBlocking {
        val r = async { c.run(req(Source.GESTURE, Action.Call("papa"), approval = Approval.Card(timeoutMs = 5_000))) }
        while (tracker.current?.confirmation == null) yield()
        c.stopAll()
        assertEquals(ReceiptStatus.STOPPED, r.await().status)
        assertTrue(exec.ran.isEmpty())
    }

    @Test fun cardCancelStopsEverything() = runBlocking {
        val blocked = CompletableDeferred<StepOutcome>()
        exec.script = { _, _ -> blocked.await() }
        val r = async { c.run(req(Source.VOICE, Action.OpenApp("youtube"))) }
        while (exec.ran.isEmpty()) yield()
        assertTrue(tracker.cancel(tracker.current!!.id))
        assertEquals(ReceiptStatus.STOPPED, r.await().status)
    }

    @Test fun fastPathIsImmediateLoggedAndStoppable() {
        var n = 0
        assertTrue(c.fast(Source.GESTURE, "Volume up") { n++ })
        assertEquals(1, n)
        assertTrue(receipts.recent().first().fast)
        assertEquals(null, tracker.current) // no card
        c.stopAll()
        assertFalse("a gesture still in flight right after stop is dropped", c.fast(Source.GESTURE, "Volume up") { n++ })
        clock.t += 5_000
        assertTrue(c.fast(Source.GESTURE, "Volume up") { n++ })
        assertEquals(2, n)
    }

    // ── FR-08 / FR-14: handoff ──

    @Test fun handoffPausesAndResumes() {
        probe.locked = true
        var during: AssistantState? = null
        gate.onAsk = { during = c.state.value }
        val r = run(req(Source.VOICE, Action.OpenApp("youtube")))
        assertEquals(AssistantState.NEEDS_INPUT, during)
        assertEquals(ReceiptStatus.COMPLETED, r.status)
        assertEquals(1, gate.asked.size)
        assertEquals(AssistantState.COMPLETED, c.state.value)
    }

    @Test fun quickCommandsRunLockedWithoutAnUnlock() {
        probe.locked = true
        assertEquals(ReceiptStatus.COMPLETED, run(req(Source.VOICE, Action.Volume(1))).status)
        assertTrue(gate.asked.isEmpty())
    }

    @Test fun ambiguousTargetIsTheUsersTurn() {
        probe.candidates["Reply"] = listOf("Reply", "Reply")
        val r = run(req(Source.VOICE, Action.Tap("Reply")))
        assertEquals(ReceiptStatus.HANDOFF, r.status)
        assertTrue(r.reply, r.reply.contains("more than one"))
        assertEquals(Phase.HANDED_OFF, tracker.current!!.phase)
        assertTrue(exec.ran.isEmpty())
    }

    @Test fun accessibilityOffIsAHandoffWithTheReason() {
        probe.a11yOn = false
        val r = run(req(Source.VOICE, Action.Scroll("down")))
        assertEquals(Handoff.Permission(Handoff.ACCESSIBILITY), r.handoff)
        assertTrue(r.reply.contains("Accessibility"))
    }

    @Test fun wrongAppIsReopenedBeforeActingInIt() {
        exec.script = { s, n ->
            // The app comes up, then something else jumps in front before the tap.
            if (s is Step.Do && s.action is Action.OpenApp && n == 1) { probe.fg = "com.google.android.youtube"; StepOutcome.ok() }
            else if (s is Step.Do && s.action is Action.Speak) { probe.fg = "com.whatsapp"; StepOutcome.ok() }
            else null
        }
        val r = run(req(Source.VOICE, Action.OpenApp("youtube"), Action.Speak("hm"), Action.Tap("Library")))
        assertEquals(ReceiptStatus.COMPLETED, r.status)
        assertEquals(listOf("youtube", "youtube"), exec.actions.filterIsInstance<Action.OpenApp>().map { it.name })
    }

    // ── one loop ──

    @Test fun screenGoalRunsInTheSameLoop() {
        val r = run(req(Source.VOICE, Action.ScreenAct("in youtube search lofi and tap the first video")))
        assertEquals(ReceiptStatus.COMPLETED, r.status)
        assertTrue(exec.ran.all { it is Step.Screen })
        assertEquals(exec.ran.size, tracker.current!!.steps.size)
        assertTrue(tracker.current!!.steps.all { it.state == StepState.DONE })
    }

    @Test fun theModelFinishesAScreenGoalTheGrammarCouldNot() {
        exec.canFinishWithModel = true
        exec.script = { s, _ -> if (s is Step.Screen && s.cmd is Cmd.Tap) StepOutcome(false, "I can't see it.", Failure.PERMANENT) else null }
        val r = run(req(Source.VOICE, Action.ScreenAct("in youtube search lofi and tap the first video"), Action.Volume(1)))
        assertEquals(ReceiptStatus.COMPLETED, r.status)
        assertTrue(exec.ran.any { it is Step.ModelGoal })
        assertTrue("the next action still runs", exec.actions.any { it is Action.Volume })
    }

    @Test fun refusalIsNeverHandedToTheModel() {
        exec.canFinishWithModel = true
        exec.script = { s, _ -> if (s is Step.Screen && s.cmd is Cmd.Tap) StepOutcome(false, "I didn't press it.", Failure.REFUSED) else null }
        val r = run(req(Source.VOICE, Action.ScreenAct("in youtube search lofi and tap the first video")))
        assertEquals(ReceiptStatus.FAILED, r.status)
        assertFalse(exec.ran.any { it is Step.ModelGoal })
    }

    @Test fun savingAnAutomationIsReviewedThenSaved() {
        val rule = Rule(trigger = Trigger.Time(7), actions = listOf(Action.Notify("gym")))
        val r = run(Request(Source.VOICE, rule, approval = yes))
        assertEquals(ReceiptStatus.COMPLETED, r.status)
        assertEquals(listOf(rule), saved)
        assertTrue(exec.ran.isEmpty())
    }

    @Test fun userCommandSupersedesAnAutomationWaitingForAnswer() = runBlocking {
        val auto = async { c.run(req(Source.RULE, Action.Call("papa"), approval = Approval.Card(timeoutMs = 5_000))) }
        while (tracker.current?.confirmation == null) yield()
        val mine = c.run(req(Source.VOICE, Action.Volume(1)))
        assertEquals(ReceiptStatus.STOPPED, auto.await().status)
        assertEquals(ReceiptStatus.COMPLETED, mine.status)
        assertEquals(listOf<Action>(Action.Volume(1)), exec.actions)
    }

    @Test fun observesEachActionOnceAndLearnsOnlyWhenAsked() {
        val seen = mutableListOf<Action>()
        val learned = mutableListOf<Action>()
        c.onExecuted = { learned += it }
        run(Request(Source.VOICE, now(Action.ScreenAct("in youtube search lofi and tap the first video"), Action.Volume(1)),
            approval = Approval.Given, onStepDone = { seen += it }, learn = true))
        assertEquals(2, seen.size)
        assertEquals(2, learned.size)
        run(req(Source.RULE, Action.Volume(1)))
        assertEquals(2, learned.size)
    }

    // ── FR-32: touch to take over ──

    private val goal = Action.ScreenAct("in youtube search lofi and tap the first video")

    private suspend fun awaitYourTurn(): Confirmation {
        while (tracker.current?.confirmation == null) yield()
        return tracker.current!!.confirmation!!
    }

    @Test fun takeoverPausesBeforeTheNextStep_andResumeContinues() = runBlocking {
        exec.script = { _, n -> if (n == 1) assertTrue(c.takeover()); null }
        val r = async { c.run(req(Source.VOICE, goal)) }
        val q = awaitYourTurn()
        assertEquals(1, exec.ran.size)
        assertEquals("Resume", q.confirmLabel); assertEquals("Stop", q.cancelLabel)
        assertEquals(Phase.YOUR_TURN, tracker.current!!.phase)
        assertFalse("already paused", c.takeover())
        assertTrue(c.resume())
        assertEquals(ReceiptStatus.COMPLETED, withTimeout(5_000) { r.await() }.status)
        assertEquals(2, exec.ran.size) // search lofi in YouTube, tap the first video
    }

    @Test fun stopOnTheTakeoverCardStops() = runBlocking {
        exec.script = { _, n -> if (n == 1) c.takeover(); null }
        val r = async { c.run(req(Source.VOICE, goal)) }
        val q = awaitYourTurn()
        tracker.resolve(q.id, false)
        assertEquals(ReceiptStatus.STOPPED, withTimeout(5_000) { r.await() }.status)
        assertEquals(1, exec.ran.size)
        assertEquals(ReceiptStatus.STOPPED, receipts.recent().first().status)
    }

    @Test fun aTouchMidStepPausesAtTheNextScreenAct() = runBlocking {
        // ScreenAgent's model loop is one step for the Coordinator: Screen's visualiser calls checkpoint() before each act.
        var acted = 0
        exec.script = { _, n -> if (n == 1) { c.takeover(); c.checkpoint(); acted++ }; null }
        val r = async { c.run(req(Source.VOICE, goal)) }
        awaitYourTurn()
        assertEquals("paused before acting", 0, acted)
        c.resume()
        assertEquals(ReceiptStatus.COMPLETED, withTimeout(5_000) { r.await() }.status)
        assertEquals(1, acted)
    }

    @Test fun takeoverOnlyDuringAScreenSession() {
        assertFalse(c.takeover())
        exec.script = { _, _ -> assertFalse(c.takeover()); null }
        assertEquals(ReceiptStatus.COMPLETED, run(req(Source.VOICE, Action.Volume(1))).status)
        assertFalse(c.sessionActive)
        assertFalse(c.resume())
    }

    @Test fun touchesWeDispatchedOurselvesAreNotTheUsers() {
        val clock = FakeClock(10_000)
        val own = SelfTouches(clock::now)
        assertTrue(own.isUser())
        own.dispatched(durationMs = 60)
        assertFalse(own.isUser())
        clock.t += 60 + SelfTouches.MARGIN_MS - 1
        assertFalse(own.isUser())
        clock.t += 2
        assertTrue(own.isUser())
        own.dispatched(300); own.dispatched(50) // a shorter one doesn't shorten the window
        clock.t += 200
        assertFalse(own.isUser())
    }

    @Test fun sessionHooksWrapScreenSessionsOnly() {
        val log = mutableListOf<String>()
        c.sessionHooks = object : SessionHooks {
            override fun started() { log += "start" }
            override fun ended() { log += "end" }
        }
        run(req(Source.VOICE, Action.Volume(1)))
        assertTrue(log.isEmpty())
        exec.script = { _, _ -> assertTrue(c.sessionActive); null }
        run(req(Source.VOICE, goal))
        assertEquals(listOf("start", "end"), log)
        assertFalse(c.sessionActive)
    }

    // ── FR-33: auto-off ──

    /** [advance]: the watchdog's wait moves the fake clock (nothing else would); else it waits for the test to move it. */
    private fun idleCoordinator(advance: Boolean = true) = Coordinator(
        executor = exec, probe = probe, tracker = tracker, receipts = receipts, clock = clock,
        scope = CoroutineScope(Dispatchers.Unconfined),
        idleSleep = { ms -> if (advance) clock.sleep(ms) else { val until = clock.t + ms; while (clock.t < until) yield() } },
    )

    @Test fun sessionEndsAfterFiveMinutesWithoutProgress() {
        val c2 = idleCoordinator()
        var released = 0
        c2.addStopHook { released++ }
        exec.script = { s, _ -> if (s is Step.Screen) awaitCancellation() else null }
        val r = runBlocking { withTimeout(5_000) { c2.run(req(Source.VOICE, goal)) } }
        assertEquals(ReceiptStatus.STOPPED, r.status)
        assertEquals(SessionEnd.NO_PROGRESS.en, r.reply)
        assertTrue("waited 5 min of fake time", clock.now() >= Coordinator.SESSION_IDLE_MS)
        assertEquals("resources released", 1, released)
        assertEquals(ReceiptStatus.STOPPED, receipts.recent().first().status)
        assertEquals(SessionEnd.NO_PROGRESS.en, tracker.current?.reply)
        assertFalse(c2.sessionActive)
    }

    @Test fun progressKeepsTheSessionAlive() {
        val c2 = idleCoordinator(advance = false)
        exec.script = { s, n ->
            if (s is Step.Screen && n == 2) repeat(3) { clock.t += 4 * 60_000; c2.progress(); yield() }
            null
        }
        assertEquals(ReceiptStatus.COMPLETED, runBlocking { withTimeout(5_000) { c2.run(req(Source.VOICE, goal)) } }.status)
    }

    @Test fun screenOffEndsTheSession() {
        exec.script = { _, n -> if (n == 2) { assertTrue(c.endSession(SessionEnd.SCREEN_OFF)); awaitCancellation() }; null }
        val r = run(req(Source.VOICE, goal))
        assertEquals(ReceiptStatus.STOPPED, r.status)
        assertEquals(SessionEnd.SCREEN_OFF.en, r.reply)
        assertEquals(2, exec.ran.size)
        assertFalse(c.endSession(SessionEnd.SCREEN_OFF)) // nothing running any more
    }

    @Test fun pausedTooLongAlsoEnds() {
        val c2 = idleCoordinator()
        exec.script = { _, n -> if (n == 1) c2.takeover(); null }
        val r = runBlocking { withTimeout(5_000) { c2.run(req(Source.VOICE, goal)) } }
        assertEquals(ReceiptStatus.STOPPED, r.status)
        assertEquals(SessionEnd.NO_PROGRESS.en, r.reply)
        assertEquals(1, exec.ran.size)
    }
}
