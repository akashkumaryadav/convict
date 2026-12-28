/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.actions.ActionContext
import com.skynet.jarvis.agent.StepState
import com.skynet.jarvis.agent.TaskLabels
import com.skynet.jarvis.agent.TaskTracker
import com.skynet.jarvis.core.Lang
import com.skynet.jarvis.core.Replies
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Describe
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.Trigger
import com.skynet.jarvis.skills.SkillFeedback
import com.skynet.jarvis.skills.SkillOp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/** How a review ("Shall I?") gets its answer. */
sealed interface Approval {
    /** Spoken question + listen; the card's buttons may answer first. Silence leaves the buttons up [graceMs]. */
    data class Voice(val ask: suspend (String) -> String?, val graceMs: Long = CARD_GRACE_MS) : Approval
    /** Nobody is talking to Skynet: the card / notification buttons decide; no answer in [timeoutMs] = no. */
    data class Card(val timeoutMs: Long = CARD_TIMEOUT_MS) : Approval
    /** The user just approved a readable summary in the app (a dialog listing the steps). */
    data object Given : Approval

    companion object {
        const val CARD_GRACE_MS = 8_000L
        const val CARD_TIMEOUT_MS = 60_000L
    }
}

/** Something to do, from any source (FR-06). */
data class Request(
    val source: Source,
    val rule: Rule,
    val lang: String = "en",
    /** Same id twice = the same request: the second is dropped (FR-05). */
    val id: String = UUID.randomUUID().toString(),
    val title: String = Describe.rule(rule),
    /** The readable summary a review reads back. */
    val summary: String = Describe.rule(rule),
    val approval: Approval = Approval.Card(),
    val context: ActionContext = ActionContext(lang = lang),
    /** You asked for it yourself: habit learning may see it (never automations). */
    val learn: Boolean = false,
    /** Force the card on/off; null = [TaskLabels.showsCard]. */
    val showCard: Boolean? = null,
    /** Called once per action that completed (the voice session's follow-up context). */
    val onStepDone: ((Action) -> Unit)? = null,
    /** Runs after approval, before the first step (routine bookkeeping). */
    val beforeRun: (() -> Unit)? = null,
    /** FR-41: the wake word's speaker check (spoken requests only; null = typed / touched, unaffected). */
    val voice: VoiceProof? = null,
)

data class RunResult(
    val status: ReceiptStatus,
    /** What to say back (never blank for a user command: falls back to an acknowledgement). */
    val reply: String,
    /** Only what the steps themselves said, or why it failed (automations speak just this). */
    val spoken: String?,
    val handoff: Handoff? = null,
) {
    val ok: Boolean get() = status == ReceiptStatus.COMPLETED
}

/**
 * The one way Skynet acts (FR-01…08, 13–15, 17, 20, 24). Voice, typed commands, routines, automations,
 * accepted suggestions and gesture commands all [run]/[submit] a [Request]; built-in gestures use the
 * [fast] path. Requests run one at a time, in order. Each step goes through
 * preflight (lock, permissions, right app, unambiguous target) → execute → verify → bounded retry,
 * with the same review policy ([Risk]) for every source, a ledger so nothing runs twice, a receipt,
 * and a [stopAll] that cancels everything.
 */
class Coordinator(
    private val executor: Executor,
    private val probe: DeviceProbe,
    private val tracker: TaskTracker = TaskTracker.shared,
    private val ledger: ActionLedger = ActionLedger(InMemoryLedgerStore()),
    val receipts: ReceiptSink = InMemoryReceipts(),
    private val saver: RuleSaver = RuleSaver {},
    private val clock: Clock = Clock.System,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val planner: Planner = Planner(),
    private val retry: RetryPolicy = RetryPolicy(),
    private val wallClock: () -> Long = System::currentTimeMillis,
    /** FR-33: how a session's no-progress watchdog waits (a fake in tests). */
    private val idleSleep: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    private val sessionIdleMs: Long = SESSION_IDLE_MS,
    /** FR-39: how each skill replay went (success, or the step that didn't match and why). */
    private val skillFeedback: SkillFeedback = SkillFeedback.NONE,
) {
    private val preflight = Preflight(probe)
    private val verifier = Verifier(probe, clock)

    @Volatile var unlockGate: UnlockGate = UnlockGate.None
    /** An action you asked for completed (habit learning; only for [Request.learn]). */
    @Volatile var onExecuted: ((Action) -> Unit)? = null
    /** Structured trace sink (FR-22): JSON lines, redacted by the sink unless you ask for private details. */
    @Volatile var trace: (TraceEvent) -> Unit = {}

    /** IDLE / LISTENING / WORKING / NEEDS_INPUT / REVIEW / COMPLETED / STOPPED / ERROR (FR-20). */
    val state: StateFlow<AssistantState> get() = tracker.assistant

    private class Active(val req: Request) {
        lateinit var job: Deferred<RunResult>
        @Volatile var running = false
        @Volatile var waitingForUser = false
        /** Set when the session ended by itself (FR-33): the reply says why. */
        @Volatile var ended: SessionEnd? = null
    }

    /** The request driving the screen right now (FR-32, FR-33). */
    private class Session(val me: Active) {
        @Volatile var paused = false
        @Volatile var lastProgress = 0L
    }

    private val queue = Mutex() // fair: requests run in arrival order
    private val active = CopyOnWriteArrayList<Active>()
    private val stopHooks = CopyOnWriteArrayList<() -> Unit>()
    @Volatile private var haltedUntil = Long.MIN_VALUE
    @Volatile private var session: Session? = null

    /** Touch watcher + screen-off receiver, only while a session runs (FR-32, FR-33). */
    @Volatile var sessionHooks: SessionHooks = SessionHooks.None

    /** A request is driving the screen. */
    val sessionActive: Boolean get() = session != null

    /**
     * FR-32: the user touched the screen while the agent works. The session pauses before its next
     * step or screen act and the card says "Your turn" with Resume / Stop. False if no session is
     * running, it already waits for the user, or it is already paused.
     */
    fun takeover(): Boolean {
        val s = session ?: return false
        if (s.paused || s.me.waitingForUser) return false
        s.paused = true
        trace(TraceEvent(s.me.req.id, s.me.req.source, "takeover", label = s.me.req.title, outcome = "you touched the screen: paused"))
        return true
    }

    /** Resume after a [takeover] (the card's Resume does the same). */
    fun resume(): Boolean {
        val s = session ?: return false
        if (!s.paused) return false
        val c = tracker.current?.confirmation ?: return false
        return tracker.resolve(c.id, true)
    }

    /** FR-33: the session made progress (a step finished, a screen act). Resets the idle watchdog. */
    fun progress() { session?.lastProgress = clock.now() }

    /**
     * Before every step and every screen act (Screen's visualiser calls it): counts as progress and,
     * after a [takeover], waits for Resume. Stop cancels the request. No-op outside a session.
     */
    suspend fun checkpoint() {
        val s = session ?: return
        progress()
        if (!s.paused) return
        val lang = s.me.req.lang
        val resumed = try {
            tracker.confirm(Lang.t(lang, "You touched the screen, so I paused. Your turn.", "आपने स्क्रीन छुई, इसलिए मैं रुक गया। अब आपकी बारी।"),
                Lang.t(lang, "Resume", "जारी रखें"), Lang.t(lang, "Stop", "रोकें"), voice = null)
        } finally { s.paused = false }
        if (!resumed) {
            stopAll()
            throw CancellationException("stopped after a takeover")
        }
        tracker.resumed()
        progress()
    }

    /** FR-33: end the running session (screen off / locked). False if none is running. */
    fun endSession(reason: SessionEnd): Boolean {
        val s = session ?: return false
        if (s.me.ended != null) return false
        s.me.ended = reason
        trace(TraceEvent(s.me.req.id, s.me.req.source, "session_end", label = s.me.req.title, outcome = reason.name))
        s.me.job.cancel()
        releaseResources()
        return true
    }

    private fun releaseResources() = stopHooks.forEach { runCatching { it() } }

    /** Called by [stopAll] (release the mic, camera, audio focus, model…). */
    fun addStopHook(hook: () -> Unit) { stopHooks += hook }

    /** Runs [req] after the ones before it; returns what happened. Cancelling the caller cancels it. */
    suspend fun run(req: Request): RunResult {
        val admission = ledger.admit(req.id)
        if (admission == ActionLedger.Admission.Duplicate) {
            trace(TraceEvent(req.id, req.source, "duplicate", label = req.title, outcome = "dropped"))
            record(req, emptyList(), ReceiptStatus.DUPLICATE, null, null, wallClock())
            return RunResult(ReceiptStatus.DUPLICATE, "", null)
        }
        if (!req.source.automatic) supersedeAutomationsWaitingForAnswer()
        return coroutineScope {
            val me = Active(req)
            me.job = async(start = CoroutineStart.LAZY) { queue.withLock { me.running = true; Run(req, admission, me).execute() } }
            active += me
            try {
                me.job.start()
                me.job.await()
            } catch (e: CancellationException) {
                ensureActive() // the caller itself was cancelled: propagate
                if (!me.running) { // stopped while still queued
                    ledger.finish(req.id)
                    record(req, emptyList(), ReceiptStatus.STOPPED, null, null, wallClock())
                }
                val why = me.ended?.let { Lang.t(req.lang, it.en, it.hi) }
                RunResult(ReceiptStatus.STOPPED, why ?: Replies.p.cancelled(req.lang), why)
            } finally {
                active -= me
            }
        }
    }

    /**
     * Dry run (FR-23 preview): the steps [rule] would take, each with its expectation, risk and any
     * blocker, against the phone as it is now. Nothing is executed, queued, recorded or shown on the card.
     */
    fun preview(rule: Rule): RulePreview = RulePreview.of(rule, planner.plan(rule.actions), preflight)

    /** Fire and forget (automations, gestures, notification buttons). */
    fun submit(req: Request, then: (RunResult) -> Unit = {}): Job = scope.launch { then(run(req)) }

    /**
     * Latency-critical built-in gestures (volume, back, scroll, media keys): run right now on the
     * caller's thread, no card and no verification wait, but logged, and dropped for a moment after
     * [stopAll] so a dial or repeat already in flight doesn't undo the stop.
     */
    fun fast(source: Source, label: String, block: () -> Unit): Boolean {
        if (clock.now() < haltedUntil) { trace(TraceEvent(null, source, "fast", label = label, outcome = "skipped: just stopped")); return false }
        val at = wallClock()
        val status = runCatching(block).fold({ ReceiptStatus.COMPLETED }, { trace(TraceEvent(null, source, "fast", label = label, outcome = "failed: ${it.message}")); ReceiptStatus.FAILED })
        receipts.record(Receipt(UUID.randomUUID().toString(), source, label, at, wallClock(),
            listOf(StepReceipt(label, Expectation.Nothing.describe(), "dispatched", if (status == ReceiptStatus.COMPLETED) StepStatus.OK else StepStatus.FAILED)),
            status, fast = true))
        return status == ReceiptStatus.COMPLETED
    }

    /**
     * Stop everything (FR-07): the running request, everything queued, any open review or unlock
     * wait; then the stop hooks release resources. Returns how many requests were cancelled.
     */
    fun stopAll(): Int {
        haltedUntil = clock.now() + HALT_MS
        tracker.setCanceller(null)
        val jobs = active.toList()
        jobs.forEach { it.job.cancel() }
        if (jobs.isNotEmpty() || tracker.current?.confirmation != null) tracker.cancel()
        releaseResources()
        trace(TraceEvent(null, null, "stop", outcome = "${jobs.size} request(s) cancelled"))
        return jobs.size
    }

    /** You started talking: an automation waiting for your answer gives way (it can fire again). */
    private fun supersedeAutomationsWaitingForAnswer() {
        active.filter { it.running && it.waitingForUser && it.req.source.automatic }.forEach {
            trace(TraceEvent(it.req.id, it.req.source, "superseded", label = it.req.title))
            it.job.cancel()
        }
    }

    private fun record(req: Request, steps: List<StepReceipt>, status: ReceiptStatus, handoff: Handoff?, reply: String?, startedAt: Long) =
        receipts.record(Receipt(req.id, req.source, req.title, startedAt, wallClock(), steps, status,
            handoff?.let { Lang.t(req.lang, it.en, it.hi) }, reply))

    /** One request, start to finish: the single execution loop. */
    private inner class Run(val req: Request, val admission: ActionLedger.Admission, val me: Active) {
        val rule = req.rule
        val lang = req.lang
        val isNow = rule.trigger is Trigger.Now
        val steps: List<PlannedStep> = if (isNow) planner.plan(rule.actions) else emptyList()
        val startedAt = wallClock()
        val stepReceipts = arrayOfNulls<StepReceipt>(steps.size)
        /** Latest thing said per action (a screen goal's last step speaks for the whole goal). */
        val spoken = sortedMapOf<Int, String>()
        var reviewed = false
        /** The app the steps so far left in front. */
        var inApp: String? = null
        var taskId = 0

        suspend fun execute(): RunResult {
            val needsReview = Risk.needsReview(rule)
            taskId = tracker.begin(req.title, if (isNow) steps.map { it.label } else listOf("Save: ${Describe.rule(rule)}"),
                req.showCard ?: TaskLabels.showsCard(rule, needsReview))
            tracker.setCanceller { stopAll() } // the card / notification Cancel stops everything
            try {
                // FR-41: a stranger's voice gets no unlock prompt and no review question.
                voiceCheck()?.let { return it }
                // One unlock for the whole request, before the review (quick things run locked).
                if (probe.locked) {
                    if (Risk.needsUnlock(rule)) { if (!unlock()) return handedOff(Handoff.Unlock, null) }
                    else unlockGate.ranLocked(req.summary)
                }
                if (needsReview && !reviewed && !review()) return declined()
                req.beforeRun?.invoke()
                if (!isNow) {
                    saver.save(rule)
                    return finish(ReceiptStatus.COMPLETED, Replies.p.saved(lang, Describe.rule(rule)), null)
                }
                return if (steps.any { drivesScreen(it.step) }) inSession { runSteps() } else runSteps()
            } catch (e: CancellationException) {
                tracker.setCanceller(null)
                tracker.cancel(taskId) // only this request's card: a newer voice turn may be on screen
                val why = me.ended?.let { Lang.t(lang, it.en, it.hi) }
                if (why != null) tracker.finish(why, ok = false) // the cancelled card says why
                ledger.finish(req.id)
                record(req, receipts(), ReceiptStatus.STOPPED, null, why ?: Replies.p.cancelled(lang), startedAt)
                throw e
            } finally {
                tracker.setCanceller(null)
            }
        }

        private suspend fun runSteps(): RunResult {
            val resume = admission as? ActionLedger.Admission.Resume
            var i = 0
            while (i < steps.size) {
                val s = steps[i]
                if (resume != null && i in resume.done) {
                    tracker.stepDone(i)
                    stepReceipts[i] = StepReceipt(s.label, s.expectation.describe(), "done before the interruption", StepStatus.OK, attempts = 0)
                    i++; continue
                }
                if (resume?.interruptedOutbound == i) {
                    return failAt(i, s, Attempt(false, Lang.t(lang,
                        "I was interrupted while doing this, so I won't repeat it. Please check whether it went through.",
                        "यह करते समय मैं रुक गया था, इसलिए दोबारा नहीं करूँगा। कृपया देख लें कि हो गया या नहीं।"), Failure.PERMANENT))
                }
                tracker.stepRunning(i)
                checkpoint()
                if (s.risk.needsReview && !reviewed && !review()) return declined()
                gate(s)?.let { return handedOff(it, i) }

                val a = attempt(i, s)
                if (!a.ok) {
                    a.handoff?.let { return handedOff(it, i) }
                    (s.step as? Step.Skill)?.let { k -> runCatching { skillFeedback.failed(k.skillId, k.goal, k.index, a.spoken) } }
                    when (val r = finishWithModel(i, s, a)) {
                        null -> return failAt(i, s, a)
                        is Rescue.Failed -> return failAt(i, s, r.attempt)
                        is Rescue.Next -> { i = r.index; continue }
                    }
                }
                ledger.done(req.id, i)
                tracker.stepDone(i)
                progress()
                a.spoken?.let { spoken[s.actionIndex] = it }
                stepReceipts[i] = a.receipt(s)
                if (s.step is Step.Skill && steps.getOrNull(i + 1)?.actionIndex != s.actionIndex) runCatching { skillFeedback.succeeded(s.step.skillId) }
                inApp = s.opensApp ?: inApp.takeUnless { leavesApp(s) }
                if (steps.getOrNull(i + 1)?.actionIndex != s.actionIndex) actionDone(s.actionIndex)
                i++
            }
            val said = spoken.values.distinct().joinToString(" ").ifBlank { null }
            return finish(ReceiptStatus.COMPLETED, said ?: Replies.p.ack(rule.actions, lang), said)
        }

        /**
         * FR-32/33: runs [block] as the agent session — the hooks arm the touch watcher and the
         * screen-off receiver; a watchdog ends it after [sessionIdleMs] without [progress].
         */
        private suspend fun inSession(block: suspend () -> RunResult): RunResult = coroutineScope {
            val s = Session(me).also { it.lastProgress = clock.now() }
            session = s
            runCatching { sessionHooks.started() }
            val dog = launch {
                while (true) {
                    val idle = clock.now() - s.lastProgress
                    if (idle >= sessionIdleMs) { endSession(SessionEnd.NO_PROGRESS); break }
                    idleSleep(sessionIdleMs - idle)
                }
            }
            try { block() } finally {
                dog.cancel()
                if (session === s) session = null
                runCatching { sessionHooks.ended() }
            }
        }

        /** Preflight until it says go (re-opening the app or waiting for an unlock), or a handoff. */
        private suspend fun gate(s: PlannedStep): Handoff? {
            var app = inApp
            repeat(3) {
                when (val g = preflight.check(s, app)) {
                    Gate.Go -> return null
                    is Gate.Reopen -> { reopen(g.app); app = null }
                    is Gate.NeedsUser -> if (g.handoff == Handoff.Unlock) { if (!unlock()) return Handoff.Unlock } else return g.handoff
                    is Gate.Blocked -> return g.handoff
                }
            }
            return null
        }

        private suspend fun reopen(app: String) {
            trace(TraceEvent(req.id, req.source, "reopen", label = app, outcome = "not in front: re-opening it"))
            safeRun(Step.Do(Action.OpenApp(app)))
            verifier.verify(Expectation.AppInFront(app))
        }

        /** Execute → verify → bounded retry for one step. */
        private suspend fun attempt(i: Int, s: PlannedStep): Attempt {
            val last = i == steps.lastIndex
            val t0 = clock.now()
            var retries = 0
            ledger.started(req.id, i, outbound = s.risk.needsReview)
            while (true) {
                val before = verifier.baseline(s.expectation)
                val out = safeRun(s.step)
                val a = if (!out.ok) Attempt(false, out.spoken, out.failure, out.handoff)
                else when (val v = verifier.verify(s.expectation, before)) {
                    is Verification.Verified -> Attempt(true, join(out.spoken, v.en?.let { Lang.t(lang, it, v.hi ?: it) }), observed = v.en ?: "as expected")
                    Verification.Unchecked -> Attempt(true, out.spoken, observed = "not checked")
                    is Verification.NotObserved -> {
                        val why = Lang.t(lang, v.en, v.hi)
                        if (s.expectation.strict || !last) Attempt(false, why, Failure.RECOVERABLE, observed = v.en)
                        else Attempt(true, join(out.spoken, why), observed = v.en, unconfirmed = true)
                    }
                }
                if (!a.ok && a.handoff == null && retry.shouldRetry(s, a.failure, retries)) {
                    trace(TraceEvent(req.id, req.source, "retry", i, s.label, s.risk, s.expectation.describe(),
                        "${retries + 1}/${retry.maxRetries}: ${a.spoken}"))
                    clock.sleep(retry.backoffMs(retries))
                    retries++
                    continue
                }
                return a.copy(attempts = retries + 1, millis = clock.now() - t0).also { done ->
                    val r = done.receipt(s)
                    trace(TraceEvent(req.id, req.source, "step", i, s.label, s.risk, r.expected, "${r.status}: ${r.observed}", done.millis))
                }
            }
        }

        private suspend fun safeRun(step: Step): StepOutcome = try {
            executor.run(step, req.context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            StepOutcome(false, Lang.t(lang, "That step failed: ${e.message}", "यह कदम नहीं हो पाया।"), Failure.RECOVERABLE)
        }

        /**
         * A grammar (or skill, FR-39) step of a screen goal failed: the on-device model may finish the goal from the live
         * screen. Null = not applicable (stop here). Safety refusals never go to it.
         */
        private suspend fun finishWithModel(i: Int, s: PlannedStep, a: Attempt): Rescue? {
            val goal = (s.step as? Step.Screen)?.goal ?: (s.step as? Step.Skill)?.goal ?: return null
            if (a.failure == Failure.REFUSED || !executor.canFinishWithModel) return null
            val k = s.actionIndex
            val mine = steps.indices.filter { steps[it].actionIndex == k }
            val done = mine.filter { it < i }.map { steps[it].describe }
            tracker.step(i, StepState.FAILED, a.spoken)
            mine.filter { it > i }.forEach { tracker.step(it, StepState.SKIPPED) }
            trace(TraceEvent(req.id, req.source, "model_finishes", i, s.label, s.risk, outcome = "${if (s.step is Step.Skill) "skill" else "grammar"} step failed (${a.spoken}); the model finishes \"$goal\""))
            val lessons = (s.step as? Step.Skill)?.let { k -> runCatching { skillFeedback.lessons(k.skillId) }.getOrNull() }.orEmpty()
            val m = safeRun(Step.ModelGoal(goal, done, lessons))
            stepReceipts[i] = a.receipt(s).copy(status = if (m.ok) StepStatus.SKIPPED else StepStatus.FAILED,
                observed = (a.observed ?: a.spoken ?: "failed") + if (m.ok) "; the model finished it" else "")
            if (!m.ok) return Rescue.Failed(Attempt(false, m.spoken ?: a.spoken, m.failure))
            m.spoken?.let { spoken[k] = it }
            actionDone(k)
            inApp = null
            return Rescue.Next(mine.last() + 1)
        }

        private fun actionDone(k: Int) {
            val action = rule.actions[k]
            runCatching { req.onStepDone?.invoke(action) }
            if (req.learn) runCatching { onExecuted?.invoke(action) }
        }

        private fun drivesScreen(st: Step): Boolean = when (st) {
            is Step.Do -> st.action is Action.ScreenAct || st.action is Action.Tap || st.action is Action.TypeText || st.action is Action.Scroll
            is Step.Screen, is Step.ModelGoal, is Step.Skill -> true
        }

        private fun leavesApp(s: PlannedStep): Boolean = when (val st = s.step) {
            is Step.Do -> st.action is Action.SystemCmd || st.action is Action.ScreenAct
            is Step.Screen -> st.cmd is com.skynet.jarvis.os.Cmd.System
            is Step.Skill -> st.step.op == SkillOp.Back
            is Step.ModelGoal -> true
        }

        /**
         * @param byVoice false = only the card / 👍 can answer (FR-41: an unsure voice). The question is
         *   still spoken; whatever is said back is ignored.
         */
        private suspend fun review(question: String = Replies.p.confirm(lang, req.summary), byVoice: Boolean = true): Boolean {
            reviewed = true
            val label = TaskLabels.confirmLabel(rule)
            val cancel = Lang.t(lang, "Cancel", "रद्द")
            return waitingForUser {
                when (val a = req.approval) {
                    Approval.Given -> true
                    is Approval.Voice -> if (byVoice) tracker.confirm(question, label, cancel, graceMs = a.graceMs) { a.ask(question) }
                        else tracker.confirm(question, label, cancel, graceMs = VoiceGate.CONFIRM_TIMEOUT_MS) { a.ask(question); null }
                    is Approval.Card -> tracker.confirm(question, label, cancel, graceMs = a.timeoutMs) { null }
                }
            }
        }

        /** FR-41: null = go on; otherwise the result (declined on the card, or refused). */
        private suspend fun voiceCheck(): RunResult? {
            val proof = req.voice ?: return null
            val d = VoiceGate.check(proof, rule.actions, probe.locked)
            if (d != VoiceGate.Decision.ALLOW || proof.known != null)
                trace(TraceEvent(req.id, req.source, "voice_id", label = req.title, outcome = "${proof.mode} · ${proof.known} → $d"))
            return when (d) {
                VoiceGate.Decision.ALLOW -> null
                VoiceGate.Decision.CONFIRM -> if (review(VoiceGate.unsureQuestion(lang, req.summary), byVoice = false)) null else declined()
                VoiceGate.Decision.REFUSE -> { proof.refused(req.summary); handedOff(Handoff.VoiceNotRecognised, null) }
            }
        }

        private suspend fun unlock(): Boolean {
            tracker.awaitingUser(Lang.t(lang, Handoff.Unlock.en, Handoff.Unlock.hi))
            val ok = waitingForUser { unlockGate.unlock(req.summary) }
            if (ok) tracker.resumed()
            return ok
        }

        private suspend fun <T> waitingForUser(block: suspend () -> T): T {
            me.waitingForUser = true
            try { return block() } finally { me.waitingForUser = false }
        }

        private fun declined(): RunResult = finish(ReceiptStatus.DECLINED, Replies.p.cancelled(lang), null)

        private fun handedOff(h: Handoff, i: Int?): RunResult {
            val reason = Lang.t(lang, h.en, h.hi)
            if (i != null) stepReceipts[i] = StepReceipt(steps[i].label, steps[i].expectation.describe(), reason, StepStatus.HANDOFF)
            tracker.handoff(reason)
            val reply = if (h == Handoff.Unlock) Lang.t(lang, "Okay, cancelled. That one needs the phone unlocked.",
                "ठीक है, रद्द किया। उसके लिए फ़ोन अनलॉक करना होगा।") else reason
            return finish(ReceiptStatus.HANDOFF, reply, reply, h)
        }

        /** Stops at the first failed step and says which one and why (FR-04). */
        private fun failAt(i: Int, s: PlannedStep, a: Attempt): RunResult {
            val why = a.spoken?.takeIf { it.isNotBlank() }
            tracker.stepFailed(i, why)
            stepReceipts[i] = stepReceipts[i] ?: a.receipt(s)
            val reply = if (rule.actions.size == 1) {
                why ?: Lang.t(lang, "That didn't work.", "वह नहीं हो पाया।")
            } else {
                val n = s.actionIndex + 1
                val what = Describe.action(rule.actions[s.actionIndex])
                val prefix = spoken.values.distinct().joinToString(" ").let { if (it.isBlank()) "" else "$it " }
                prefix + Lang.t(lang,
                    "Step $n, $what, didn't work.${why?.let { " $it" } ?: ""} I stopped there.",
                    "कदम $n ($what) नहीं हो पाया।${why?.let { " $it" } ?: ""} वहीं रुक गया।")
            }
            return finish(ReceiptStatus.FAILED, reply, reply)
        }

        private fun finish(status: ReceiptStatus, reply: String, said: String?, handoff: Handoff? = null): RunResult {
            when (status) {
                ReceiptStatus.COMPLETED -> tracker.finish(reply, ok = true)
                ReceiptStatus.FAILED, ReceiptStatus.DECLINED -> tracker.finish(reply.takeIf { status == ReceiptStatus.FAILED }, ok = false)
                else -> Unit
            }
            ledger.finish(req.id)
            record(req, receipts(), status, handoff, reply, startedAt)
            trace(TraceEvent(req.id, req.source, "result", label = req.title, outcome = "$status${if (reply.isNotBlank()) ": $reply" else ""}",
                ms = wallClock() - startedAt))
            return RunResult(status, reply, said, handoff)
        }

        private fun receipts(): List<StepReceipt> = steps.mapIndexed { k, s ->
            stepReceipts[k] ?: StepReceipt(s.label, s.expectation.describe(), "not run", StepStatus.SKIPPED, attempts = 0)
        }
    }

    private sealed interface Rescue {
        data class Next(val index: Int) : Rescue
        data class Failed(val attempt: Attempt) : Rescue
    }

    private data class Attempt(
        val ok: Boolean,
        val spoken: String?,
        val failure: Failure = Failure.RECOVERABLE,
        val handoff: Handoff? = null,
        val observed: String? = null,
        val unconfirmed: Boolean = false,
        val attempts: Int = 1,
        val millis: Long = 0,
    ) {
        fun receipt(s: PlannedStep) = StepReceipt(
            s.label, s.expectation.describe(),
            observed ?: if (ok) "done" else spoken ?: "failed",
            when { !ok -> StepStatus.FAILED; unconfirmed -> StepStatus.UNCONFIRMED; else -> StepStatus.OK },
            attempts, millis,
        )
    }

    private fun join(a: String?, b: String?): String? = listOfNotNull(a?.takeIf { it.isNotBlank() }, b?.takeIf { it.isNotBlank() })
        .joinToString(" ").ifBlank { null }

    companion object {
        /** After a stop, fast gesture actions still in flight are dropped for this long. */
        const val HALT_MS = 1_000L
        /** FR-33: an agent session with no progress for this long ends by itself. */
        const val SESSION_IDLE_MS = 5 * 60_000L
    }
}
