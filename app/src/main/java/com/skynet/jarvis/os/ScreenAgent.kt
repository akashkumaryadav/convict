/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import com.skynet.jarvis.agent.StepState
import com.skynet.jarvis.agent.TaskLabels
import com.skynet.jarvis.agent.TaskTracker
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.brain.LlmBrain
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Replies
import com.skynet.jarvis.exec.Untrusted
import kotlinx.coroutines.delay

/**
 * Multi-step goals inside any app ("in YouTube search lofi and play the first video").
 * 1. Deterministic: the goal grammar turns most goals into steps that run in milliseconds each.
 * 2. Fallback: observe (compact snapshot) → the on-device LLM picks ONE next operation → execute,
 *    at most [MAX_LLM_STEPS] times. Every op passes [AgentGuard] first: risky buttons (Send/Pay/Buy/…)
 *    are refused unless the goal asked, and so is anything only on-screen text (FR-19) asked for.
 */
class ScreenAgent(
    private val control: AppControl,
    private val llm: LlmBrain,
    private val tracker: TaskTracker = TaskTracker.shared,
) {

    suspend fun run(goal: String): Outcome {
        DebugLog.log("SCREEN", "goal: $goal")
        Audit.record(Category.ACCESSIBILITY, "Started a screen task", goal.take(80), dedupeMs = 0)
        val done = ArrayList<String>()
        val steps = Grammar.parseGoal(goal)
        var last: Outcome? = null
        if (steps != null) {
            DebugLog.log("SCREEN", "plan: ${steps.joinToString(" → ") { it.brief() }}")
            tracker.plan(goal, steps.map(TaskLabels::cmd))
            for ((k, s) in steps.withIndex()) {
                tracker.planStep(k, StepState.RUNNING)
                val o = runCatching { exec(s, goal, insideApp = k > 0) }.getOrElse { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    if (e is Screen.Unavailable) {
                        tracker.planStep(k, StepState.FAILED, "Accessibility is off")
                        return Outcome.fail(e.message.orEmpty(), "Accessibility में Skynet चालू करें।")
                    }
                    Outcome.fail("Step failed: ${e.message}", "यह कदम नहीं हो पाया।")
                }
                DebugLog.log("SCREEN", "step ${k + 1}/${steps.size} ${s.brief()} → ${if (o.ok) "ok" else "failed: ${o.en}"}")
                if (!o.ok) {
                    tracker.planStep(k, StepState.FAILED, o.en)
                    if (o.refused) return o // safety refusal: never let the LLM retry it
                    last = o
                    break
                }
                tracker.planStep(k, StepState.DONE)
                done += s.brief()
                last = o
                if (k < steps.size - 1) delay(SETTLE_MS)
            }
            if (done.size == steps.size) return last ?: Outcome.ok(Replies.p.done("en"), Replies.p.done("hi"))
        }
        if (!llm.available || !Screen.available) {
            return last ?: Outcome.fail("I don't know how to do that yet.", "यह अभी मुझे नहीं आता।")
        }
        return llmLoop(goal, done)
    }

    private suspend fun exec(s: Cmd, goal: String, insideApp: Boolean): Outcome = when (s) {
        is Cmd.Open -> {
            // Inside an app, "open Subscriptions" usually means a tab; otherwise an app.
            val tab = if (insideApp && Screen.available) Screen.tap(s.app, goal, timeoutMs = 1_200) else null
            if (tab is Screen.TapResult.Tapped) Outcome.ok(Replies.p.opened("en", tab.label), Replies.p.opened("hi", tab.label))
            else {
                val o = control.open(s.app)
                (control.apps.resolve(s.app) as? Resolved.App)?.let { Screen.waitForApp(it.entry.pkg, 4_000) }
                o
            }
        }
        is Cmd.Search -> if (s.app != null) control.open(s.app, s.query) else control.searchHere(s.query)
        is Cmd.Play -> control.play(s.query, s.app)
        is Cmd.Tap -> control.tap(s.target, goal)
        is Cmd.Type -> control.type(s.text, s.submit)
        is Cmd.Scroll -> control.scroll(s.direction)
        is Cmd.System -> control.system(s.command)
        is Cmd.Media -> control.media(s.command)
    }

    private suspend fun llmLoop(goal: String, done: MutableList<String>): Outcome {
        repeat(MAX_LLM_STEPS) { k ->
            val cap = Screen.capture() ?: return Outcome.fail("I can't see the screen.", "स्क्रीन नहीं दिख रही।")
            val reply = llm.generate(AgentProtocol.prompt(goal, done, cap.snap))
            val op = AgentProtocol.parse(reply)
            DebugLog.log("SCREEN", "llm step ${k + 1}: ${reply?.lineSequence()?.firstOrNull()?.take(60)} → $op")
            op ?: return Outcome.fail("I couldn't work out the next step.", "अगला कदम समझ नहीं आया।")
            // FR-19: the model read untrusted screen text; check the op against the owner's goal first.
            val verdict = AgentGuard.check(op, goal, cap.snap)
            if (verdict is AgentGuard.Verdict.Refuse) {
                Audit.record(Category.ACCESSIBILITY, verdict.audit, "goal: ${goal.take(60)}", dedupeMs = 0)
                DebugLog.log("SCREEN", "refused $op: ${verdict.audit}")
                return Outcome(false, verdict.en, verdict.hi, refused = true)
            }
            Audit.record(Category.ACCESSIBILITY, "Screen task step", summary(op), dedupeMs = 0)
            val row = stepLabel(op)?.let(tracker::addStep) ?: -1
            when (op) {
                is AgentOp.Tap -> {
                    val node = (verdict as? AgentGuard.Verdict.Allow)?.node
                        ?: return Outcome.fail("I couldn't find that on screen.", "वो स्क्रीन पर नहीं मिला।")
                    Screen.click(cap, node)
                    done += "tapped \"${node.label.ifBlank { node.viewId }.take(30)}\""
                }
                is AgentOp.Type -> { control.type(op.text, op.submit); done += "typed ${Screen.preview(op.text)}" }
                AgentOp.Enter -> {
                    ScreenMatcher.typingTarget(cap.snap)?.let { Screen.submit(cap, it) }
                    done += "pressed enter"
                }
                is AgentOp.Scroll -> { control.scroll(op.direction); done += "scrolled ${op.direction}" }
                AgentOp.Back -> { control.system("back"); done += "went back" }
                is AgentOp.Open -> { control.open(op.app); delay(1_000); done += "opened ${op.app}" }
                AgentOp.Wait -> { delay(800); done += "waited" }
                AgentOp.Done -> return Outcome.ok(Replies.p.done("en"), Replies.p.done("hi"))
                is AgentOp.Fail -> Untrusted.inline(op.reason, 80).let { why ->
                    return Outcome.fail("I couldn't finish: $why", "पूरा नहीं हो पाया: $why")
                }
            }
            if (row >= 0) tracker.stepDone(row)
            delay(SETTLE_MS)
        }
        return Outcome.fail("I stopped after $MAX_LLM_STEPS steps without finishing.", "$MAX_LLM_STEPS कदमों के बाद रुक गया।")
    }

    /** Card row for a model-chosen step (null = not worth a row). */
    private fun stepLabel(op: AgentOp): String? = when (op) {
        is AgentOp.Tap -> "Tap ${op.text?.let { "“${it.take(30)}”" } ?: "an item"}"
        is AgentOp.Type -> "Type ${Screen.preview(op.text)}"
        AgentOp.Enter -> "Press enter"
        is AgentOp.Scroll -> "Scroll ${op.direction}"
        AgentOp.Back -> "Go back"
        is AgentOp.Open -> "Open ${op.app}"
        AgentOp.Wait, AgentOp.Done, is AgentOp.Fail -> null
    }

    private fun summary(op: AgentOp) = when (op) {
        is AgentOp.Type -> "type ${Screen.preview(op.text)}${if (op.submit) " + enter" else ""}"
        else -> op.toString().take(80)
    }

    /** Step description for logs and the LLM; typed text only as a short preview. */
    private fun Cmd.brief(): String = when (this) {
        is Cmd.Type -> "type ${Screen.preview(text)}${if (submit) " + enter" else ""}"
        else -> toString()
    }

    companion object {
        const val MAX_LLM_STEPS = 6
        const val SETTLE_MS = 450L
    }
}
