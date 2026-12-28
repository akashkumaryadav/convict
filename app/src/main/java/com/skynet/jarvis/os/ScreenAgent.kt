/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import com.skynet.jarvis.agent.StepState
import com.skynet.jarvis.agent.TaskTracker
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.brain.LlmBrain
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Lang
import com.skynet.jarvis.core.Replies
import com.skynet.jarvis.exec.Approval
import com.skynet.jarvis.exec.Clock
import com.skynet.jarvis.exec.DeviceProbe
import com.skynet.jarvis.exec.Verifier
import com.skynet.jarvis.vision.IconDescriber
import kotlinx.coroutines.delay

/**
 * Multi-step goals inside any app ("in YouTube search lofi and play the first video").
 * 1. Deterministic: exec.Planner turns goals the grammar understands into ordinary steps, which the
 *    exec.Coordinator runs one by one through [exec] (verified, stoppable, on the task card).
 * 2. Fallback ([run] for goals the grammar doesn't know, [finish] when the grammar's steps fell short):
 *    the on-device model plans, acts and reflects on the live screen ([AgentLoop], FR-35…38): a short
 *    plan on the card, one op per pruned, numbered screen, each verified, a "Keep going?" every
 *    [budget] screens. Every op passes [AgentGuard] first: risky buttons (Send/Pay/Buy/…) are refused
 *    unless the goal asked, and so is anything only on-screen text (FR-19) asked for, and typing into
 *    password / OTP / PIN fields (FR-30).
 * This class is the Android side (accessibility, the model, the task card); the loop itself is pure.
 */
class ScreenAgent(
    private val control: AppControl,
    private val llm: LlmBrain,
    private val tracker: TaskTracker = TaskTracker.shared,
    /** Observes whether an op took effect (exec.AndroidProbe on the phone). */
    private val probe: DeviceProbe,
    /** FR-35: screens per "Keep going?" (Prefs, 4–20). */
    private val budget: () -> Int = { AgentLoop.DEFAULT_BUDGET },
    /** FR-38: names unlabelled icons from crops (NoOp unless a vision model is on). */
    private val describer: IconDescriber = IconDescriber.NoOp,
) {
    /** WS4 (skills): a goal the model completed, with its verified steps. Emitted on success only. */
    @Volatile var onGoalCompleted: ((goal: String, pkg: String, steps: List<AgentStepRecord>) -> Unit)? = null

    /** A goal the grammar doesn't understand: the on-device model drives it from the live screen. */
    suspend fun run(goal: String, ask: (suspend (String) -> String?)? = null): Outcome = finish(goal, emptyList(), ask)

    /**
     * The model finishes [goal]; [done] = steps already completed (for its prompt). [ask] speaks a
     * question and listens (voice commands); without it, "Keep going?" waits on the card.
     */
    suspend fun finish(goal: String, done: List<String>, ask: (suspend (String) -> String?)? = null, lessons: List<String> = emptyList()): Outcome {
        DebugLog.log("SCREEN", "goal: $goal${if (done.isEmpty()) "" else " (after ${done.joinToString(", ")})"}")
        Audit.record(Category.ACCESSIBILITY, "Started a screen task", goal.take(80), dedupeMs = 0)
        if (!llm.available || !Screen.available) {
            return Outcome.fail("I don't know how to do that yet.", "यह अभी मुझे नहीं आता।")
        }
        val loop = AgentLoop(AndroidScreen(), LlmModel(), CardUi(goal, ask), Verifier(probe, Clock.System), budget, describer)
        loop.onGoalCompleted = onGoalCompleted
        val r = loop.run(goal, done, lessons)
        DebugLog.log("SCREEN", "goal ${if (r.outcome.ok) "done" else "ended"}: ${r.screens} screens, ${r.modelCalls} model calls, ${r.steps.size} verified steps")
        return r.outcome
    }

    /** One grammar step of a screen goal (the Coordinator verifies its effect). */
    suspend fun exec(s: Cmd, goal: String, insideApp: Boolean): Outcome = when (s) {
        is Cmd.Open -> {
            // Inside an app, "open Subscriptions" usually means a tab; otherwise an app.
            val tab = if (insideApp && Screen.available) Screen.tap(s.app, goal, timeoutMs = 1_200) else null
            if (tab is Screen.TapResult.Tapped) Outcome.ok(Replies.p.opened("en", tab.label), Replies.p.opened("hi", tab.label))
            else control.open(s.app)
        }
        is Cmd.Search -> if (s.app != null) control.open(s.app, s.query) else control.searchHere(s.query)
        is Cmd.Play -> control.play(s.query, s.app)
        is Cmd.Tap -> control.tap(s.target, goal)
        is Cmd.Type -> control.type(s.text, s.submit)
        is Cmd.Scroll -> control.scroll(s.direction)
        is Cmd.System -> control.system(s.command)
        is Cmd.Media -> control.media(s.command)
    }

    /** Accessibility eyes and fingers; [last] = the capture the loop is acting on. */
    private inner class AndroidScreen : AgentScreen {
        private var last: Screen.Capture? = null

        override suspend fun capture(): ScreenSnapshot? = Screen.capture()?.also { last = it }?.snap

        override suspend fun perform(op: AgentOp, node: UiNode?): Boolean {
            val cap = last
            return when (op) {
                is AgentOp.Tap -> cap != null && node != null && Screen.click(cap, node)
                is AgentOp.Type -> control.type(op.text, op.submit).ok
                AgentOp.Enter -> cap?.let { c -> ScreenMatcher.typingTarget(c.snap)?.let { Screen.submit(c, it) } } ?: false
                is AgentOp.Scroll -> control.scroll(op.direction).ok
                AgentOp.Back -> control.system("back").ok
                is AgentOp.Open -> control.open(op.app).ok
                AgentOp.Wait -> { delay(WAIT_MS); true }
                AgentOp.Next, AgentOp.Done, is AgentOp.Fail -> true
            }
        }
    }

    /** Plan / step / replan calls; the step instructions stay prefilled in the model (prefix cache). */
    private inner class LlmModel : AgentModel {
        override suspend fun complete(kind: AgentModel.Kind, dynamic: String): String? {
            val r = when (kind) {
                AgentModel.Kind.PLAN -> llm.generateCached(AgentProtocol.PLAN_STATIC, dynamic, cache = false, maxChars = 320) {
                    it.lines().count { l -> l.isNotBlank() } > PlanParser.MAX_STEPS
                }
                AgentModel.Kind.REPLAN -> llm.generateCached(AgentProtocol.REPLAN_STATIC, dynamic, cache = false, maxChars = 120) {
                    it.trimStart().contains('\n')
                }
                AgentModel.Kind.STEP -> llm.generateCached(AgentProtocol.STEP_STATIC, dynamic, cache = true,
                    maxChars = AgentProtocol.MAX_REPLY_CHARS, stop = AgentProtocol::complete)
            }
            DebugLog.log("SCREEN", "llm ${kind.name.lowercase()}: ${r?.summary()} · ${r?.raw?.lineSequence()?.firstOrNull { it.isNotBlank() }?.take(60)}" +
                (AgentProtocol.thought(r?.raw)?.let { " · think: $it" } ?: ""))
            return r?.raw
        }
    }

    /** The task card: plan rows, a progress line, "Keep going?" by voice and on the card. */
    private inner class CardUi(goal: String, private val ask: (suspend (String) -> String?)?) : AgentUi {
        private val lang = Lang.detect(goal)
        private val rows = ArrayList<Int>()

        override fun plan(subgoals: List<String>) {
            rows.clear()
            subgoals.forEach { rows += tracker.addStep(it, StepState.PENDING) }
        }

        override fun subgoal(i: Int, state: StepState) { rows.getOrNull(i)?.takeIf { it >= 0 }?.let { tracker.step(it, state) } }

        override fun replanned(i: Int, text: String) {
            rows.getOrNull(i)?.takeIf { it >= 0 }?.let { tracker.step(it, StepState.RUNNING, Lang.t(lang, "Trying: $text", "कोशिश: $text")) }
        }

        override fun action(label: String): Int = tracker.addStep(label)

        override fun actionDone(row: Int, ok: Boolean) {
            if (row >= 0) tracker.step(row, if (ok) StepState.DONE else StepState.FAILED, if (ok) null else Lang.t(lang, "Nothing changed", "कुछ नहीं बदला"))
        }

        override fun progress(text: String) = tracker.detail(text)

        override fun audit(what: String, detail: String) {
            Audit.record(Category.ACCESSIBILITY, what, detail, dedupeMs = 0)
            DebugLog.log("SCREEN", "$what: $detail")
        }

        override suspend fun keepGoing(screens: Int): Boolean {
            val q = Lang.t(lang, "I've looked at $screens screens and I'm not done yet. Keep going?",
                "$screens स्क्रीन देख लीं, काम अभी बाकी है। जारी रखूँ?")
            val yes = tracker.confirm(q, Lang.t(lang, "Keep going", "जारी रखो"), Lang.t(lang, "Stop", "रुको"),
                graceMs = if (ask != null) Approval.CARD_GRACE_MS else Approval.CARD_TIMEOUT_MS) { ask?.invoke(q) }
            Audit.record(Category.ACCESSIBILITY, if (yes) "Screen task: keep going" else "Screen task: stopped at the screen budget", "$screens screens", dedupeMs = 0)
            return yes
        }
    }

    companion object {
        const val WAIT_MS = 800L
    }
}
