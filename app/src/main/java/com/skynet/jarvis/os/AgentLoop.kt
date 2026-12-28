/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import com.skynet.jarvis.agent.StepState
import com.skynet.jarvis.core.Replies
import com.skynet.jarvis.exec.Expectation
import com.skynet.jarvis.exec.Untrusted
import com.skynet.jarvis.exec.Verification
import com.skynet.jarvis.exec.Verifier
import com.skynet.jarvis.vision.IconDescriber

/** Port: the phone's screen (accessibility on Android, a fake in tests). */
interface AgentScreen {
    /** A fresh snapshot of the window in front, or null when it can't be read. */
    suspend fun capture(): ScreenSnapshot?
    /** Performs [op]; [node] = the guard-approved element (Tap). False = it couldn't be done at all. */
    suspend fun perform(op: AgentOp, node: UiNode?): Boolean
}

/** Port: the on-device model. [dynamic] follows the kind's static prefix ([AgentProtocol]). */
interface AgentModel {
    enum class Kind { PLAN, STEP, REPLAN }
    suspend fun complete(kind: Kind, dynamic: String): String?
}

/** Port: the task card, voice confirmation and audit log. */
interface AgentUi {
    /** The plan's subgoals become the card's rows (empty = no plan: one row per action instead). */
    fun plan(subgoals: List<String>)
    fun subgoal(i: Int, state: StepState)
    fun replanned(i: Int, text: String)
    /** A card row for one action (no-plan mode); returns its index. */
    fun action(label: String): Int
    fun actionDone(row: Int, ok: Boolean)
    /** The muted line under the steps ("Screen 3 of 8 · Tapping “Search”"). */
    fun progress(text: String)
    fun audit(what: String, detail: String)
    /** FR-35: "I've looked at N screens. Keep going?" — voice and card; false = stop. */
    suspend fun keepGoing(screens: Int): Boolean
}

/**
 * One verified step of a completed goal, by element role / label / view id (never coordinates), for
 * WS4 skills (FR-39). [text] is the typed text; [textSlot] = it came from the goal (a parameter).
 */
data class AgentStepRecord(
    val op: String,
    val role: String = "",
    val label: String = "",
    val viewId: String = "",
    val text: String? = null,
    val textSlot: Boolean = false,
    val pkg: String = "",
    /** The element acted on (for TYPE/ENTER: the typing target) and the screen size, for skills (FR-39). */
    val node: UiNode? = null,
    val screenW: Int = 0,
    val screenH: Int = 0,
)

data class AgentResult(val outcome: Outcome, val screens: Int, val modelCalls: Int, val steps: List<AgentStepRecord>)

/**
 * FR-35/36/37: the screen agent's plan → act → reflect loop, pure over its ports.
 *
 *  - Plan (Mobile-Agent-v2): one short call up front, ≤5 subgoals ([PlanParser]); junk = no plan.
 *  - Act (ReAct, Set-of-Mark): each step sends the plan, the current subgoal, the last 3 actions with
 *    their outcomes and the pruned, numbered screen; the model answers one op ("TAP 3").
 *    [AgentGuard] checks every op first (risky buttons, injected text, secret fields).
 *  - Reflect (Reflexion): the [Verifier] observes whether the op changed the screen. If not, a one-line
 *    lesson goes into the next prompt and the current subgoal is replanned (once per subgoal); two
 *    stalls in a row = dead end → BACK (at most [MAX_BACKS] times per task).
 *  - Budget (FR-35): after [budget] screens, ask "Keep going?"; yes → another [budget], no → stop with
 *    an honest summary.
 *
 * Model calls are bounded: screens + 1 plan + ≤1 replan per subgoal (≤5).
 */
class AgentLoop(
    private val screen: AgentScreen,
    private val model: AgentModel,
    private val ui: AgentUi,
    private val verifier: Verifier,
    private val budget: () -> Int = { DEFAULT_BUDGET },
    private val describer: IconDescriber = IconDescriber.NoOp,
    private val isProtected: (String) -> Boolean = ProtectedAppsHook::isProtected,
) {
    /** WS4 hook: a goal finished with verified steps (only on success, never on failure / refusal / stop). */
    @Volatile var onGoalCompleted: ((goal: String, pkg: String, steps: List<AgentStepRecord>) -> Unit)? = null

    /** [lessons]: a skill replay's stored lessons (oldest first); they open the first step prompt's "Lesson:" line. */
    suspend fun run(goal: String, done: List<String> = emptyList(), lessons: List<String> = emptyList()): AgentResult =
        Run(goal, done, lessons).go()

    private inner class Run(val goal: String, done: List<String>, lessons: List<String>) {
        val per = budget().coerceIn(MIN_BUDGET, MAX_BUDGET)
        var allowance = per
        var screens = 0
        var calls = 0
        var backs = 0
        var stalls = 0
        var current = 0
        var lesson: String? = AgentProtocol.lessonLine(lessons)
        var plan: MutableList<String> = mutableListOf()
        lateinit var replanned: BooleanArray
        val recent = ArrayDeque<String>().apply { done.takeLast(3).forEach { addLast(it) } }
        val records = ArrayList<AgentStepRecord>()
        val did = ArrayList<String>()

        suspend fun go(): AgentResult {
            var snap = screen.capture() ?: return end(Outcome.fail("I can't see the screen.", "स्क्रीन नहीं दिख रही।"))
            if (isProtected(snap.pkg)) return protectedApp()
            plan = PlanParser.parse(ask(AgentModel.Kind.PLAN, AgentProtocol.planDynamic(goal, snap.pkg))).toMutableList()
            replanned = BooleanArray(plan.size)
            ui.plan(plan.toList())
            if (plan.isNotEmpty()) ui.subgoal(0, StepState.RUNNING)

            while (true) {
                if (screens >= allowance) {
                    if (!ui.keepGoing(screens)) return end(stopped())
                    allowance += per
                }
                if (screens > 0) snap = screen.capture() ?: return end(Outcome.fail("I can't see the screen.", "स्क्रीन नहीं दिख रही।"))
                screens++
                if (isProtected(snap.pkg)) return protectedApp()

                val marks = ScreenPruner.prune(snap, described = describe(snap))
                ui.progress("Screen $screens of $allowance" + (plan.getOrNull(current)?.let { " · step ${current + 1} of ${plan.size}" } ?: ""))
                val ctx = AgentContext(plan.toList(), current, recent.toList(), lesson)
                val reply = ask(AgentModel.Kind.STEP, AgentProtocol.stepDynamic(goal, ctx, marks))
                val parsed = AgentProtocol.parse(reply)
                    ?: return end(Outcome.fail("I couldn't work out the next step.", "अगला कदम समझ नहीं आया।"))

                when (parsed) {
                    AgentOp.Done -> return success(snap)
                    AgentOp.Next -> { nextSubgoal(); continue }
                    is AgentOp.Fail -> Untrusted.inline(parsed.reason, 80).let { why ->
                        return end(Outcome.fail("I couldn't finish: $why", "पूरा नहीं हो पाया: $why"))
                    }
                    else -> Unit
                }
                // Mark number → the real node; a number that isn't on screen is a wrong step, not a crash.
                val op = if (parsed is AgentOp.Tap && parsed.index != null) {
                    val node = marks.node(parsed.index)
                    if (node == null) { stalled("picked [${parsed.index}], which isn't on the screen", "pick a listed number"); continue }
                    AgentOp.Tap(node.i, null)
                } else parsed

                val verdict = AgentGuard.check(op, goal, snap)
                if (verdict is AgentGuard.Verdict.Refuse) {
                    ui.audit(verdict.audit, "goal: ${goal.take(60)}")
                    return end(Outcome(false, verdict.en, verdict.hi, refused = true))
                }
                val node = (verdict as? AgentGuard.Verdict.Allow)?.node
                if (op is AgentOp.Tap && node == null) { stalled("couldn't find \"${Untrusted.inline(op.text, 30)}\"", "pick a listed number"); continue }

                val what = describe(op, node)
                ui.audit("Screen task step", what)
                val row = if (plan.isEmpty()) ui.action(label(op, node)) else -1
                ui.progress("Screen $screens of $allowance · ${what.replaceFirstChar { it.uppercase() }}")
                val before = snap.fingerprint()
                val ok = screen.perform(op, node) && progressed(op, before)
                if (row >= 0) ui.actionDone(row, ok)
                remember("$what → ${if (ok) "screen changed" else "nothing changed"}")
                if (ok) {
                    did += what
                    records += record(op, node, snap)
                    stalls = 0
                    lesson = null
                } else {
                    stalled(what, "try a different element, SCROLL, or BACK")
                }
            }
        }

        private suspend fun ask(kind: AgentModel.Kind, dynamic: String): String? {
            calls++
            return orNull { model.complete(kind, dynamic) }
        }

        private suspend fun describe(snap: ScreenSnapshot): Map<Int, String> =
            if (!describer.enabled) emptyMap()
            else orNull { describer.describe(snap, ScreenPruner.unlabeled(snap)) } ?: emptyMap()

        /** Did [op] visibly take effect? Unchecked (no accessibility probe) counts as yes: no claim either way. */
        private suspend fun progressed(op: AgentOp, before: Int): Boolean {
            val e = when (op) {
                AgentOp.Wait -> return true
                is AgentOp.Type -> if (op.submit) Expectation.ScreenChanged else Expectation.TextEntered(op.text)
                is AgentOp.Open -> Expectation.AppInFront(op.app)
                else -> Expectation.ScreenChanged
            }
            return verifier.verify(e, Verifier.Baseline(hash = before)) !is Verification.NotObserved
        }

        /** Reflexion: one lesson line; replan the subgoal once; two stalls in a row = back out of the dead end. */
        private suspend fun stalled(what: String, hint: String) {
            stalls++
            val l = "$what, nothing changed → $hint"
            lesson = l
            if (plan.isNotEmpty() && current < plan.size && !replanned[current]) {
                replanned[current] = true
                PlanParser.line(ask(AgentModel.Kind.REPLAN, AgentProtocol.replanDynamic(goal, plan[current], l)))?.let {
                    plan[current] = it
                    ui.replanned(current, it)
                }
            }
            if (stalls >= 2 && backs < MAX_BACKS) {
                backs++
                stalls = 0
                if (screen.perform(AgentOp.Back, null)) remember("went back (dead end)")
            }
        }

        private fun nextSubgoal() {
            if (plan.isEmpty() || current >= plan.size) return
            ui.subgoal(current, StepState.DONE)
            remember("finished step ${current + 1}")
            current++
            lesson = null
            stalls = 0
            if (current < plan.size) ui.subgoal(current, StepState.RUNNING)
        }

        private fun remember(s: String) {
            recent.addLast(s)
            while (recent.size > 3) recent.removeFirst()
        }

        private fun success(snap: ScreenSnapshot): AgentResult {
            for (k in current until plan.size) ui.subgoal(k, StepState.DONE)
            if (records.isNotEmpty()) {
                val pkg = records.first().pkg.ifBlank { snap.pkg }
                runCatching { onGoalCompleted?.invoke(goal, pkg, records.toList()) }
            }
            return end(Outcome.ok(Replies.p.done("en"), Replies.p.done("hi")))
        }

        private fun protectedApp() = end(Outcome(false,
            "That's a protected app, so I stay out of it. Please carry on yourself.",
            "यह सुरक्षित ऐप है, मैं इसमें कुछ नहीं करता। कृपया ख़ुद आगे बढ़िए।", refused = true))

        /** FR-35 "no": what was done, and what wasn't. */
        private fun stopped(): Outcome {
            val doneTxt = did.takeLast(4).joinToString(", ").ifEmpty { "nothing yet" }
            val left = plan.drop(current).joinToString(", ").ifEmpty { goal.take(60) }
            return Outcome.fail(
                "I stopped after $screens screens. Done: $doneTxt. Not finished: $left.",
                "$screens स्क्रीन के बाद रुक गया। हो गया: ${did.size} कदम। बाकी: $left।",
            )
        }

        private fun end(o: Outcome) = AgentResult(o, screens, calls, records.toList())

        private fun record(op: AgentOp, node: UiNode?, snap: ScreenSnapshot): AgentStepRecord {
            val pkg = snap.pkg
            val field = if (op is AgentOp.Type || op == AgentOp.Enter) ScreenMatcher.typingTarget(snap) else node
            val r = when (op) {
                is AgentOp.Tap -> AgentStepRecord("TAP", node?.let(ScreenPruner::roleOf).orEmpty(), node?.label?.ifBlank { node.viewId.replace('_', ' ') }.orEmpty(), node?.viewId.orEmpty(), pkg = pkg)
                is AgentOp.Type -> AgentStepRecord(if (op.submit) "TYPE_SUBMIT" else "TYPE", text = op.text,
                    textSlot = goal.contains(op.text.trim(), ignoreCase = true), pkg = pkg)
                is AgentOp.Scroll -> AgentStepRecord("SCROLL", text = op.direction, pkg = pkg)
                is AgentOp.Open -> AgentStepRecord("OPEN", label = op.app, pkg = pkg)
                AgentOp.Back -> AgentStepRecord("BACK", pkg = pkg)
                AgentOp.Enter -> AgentStepRecord("ENTER", pkg = pkg)
                else -> AgentStepRecord("WAIT", pkg = pkg)
            }
            return r.copy(node = field, screenW = snap.width, screenH = snap.height)
        }
    }

    /** "tapped “Search”" — for the recent-steps list, the receipt summary and the audit log (no typed text). */
    private fun describe(op: AgentOp, node: UiNode?): String = when (op) {
        is AgentOp.Tap -> "tapped “${Untrusted.inline(node?.label?.ifBlank { node.viewId }, 30)}”"
        is AgentOp.Type -> "typed ${AgentProtocol.preview(op.text)}${if (op.submit) " and submitted" else ""}"
        AgentOp.Enter -> "pressed enter"
        is AgentOp.Scroll -> "scrolled ${op.direction}"
        AgentOp.Back -> "went back"
        is AgentOp.Open -> "opened ${Untrusted.inline(op.app, 30)}"
        AgentOp.Wait -> "waited"
        else -> op.toString().take(40)
    }

    /** Card row (no-plan mode). */
    private fun label(op: AgentOp, node: UiNode?): String = when (op) {
        is AgentOp.Tap -> "Tap ${node?.label?.takeIf { it.isNotBlank() }?.let { "“${it.take(30)}”" } ?: "an item"}"
        is AgentOp.Type -> "Type ${AgentProtocol.preview(op.text)}"
        AgentOp.Enter -> "Press enter"
        is AgentOp.Scroll -> "Scroll ${op.direction}"
        AgentOp.Back -> "Go back"
        is AgentOp.Open -> "Open ${op.app}"
        else -> "Wait"
    }

    companion object {
        /** A failing port is "no answer"; Stop (cancellation) still stops. */
        internal suspend fun <T> orNull(block: suspend () -> T?): T? = try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

        const val DEFAULT_BUDGET = 8
        const val MIN_BUDGET = 4
        const val MAX_BUDGET = 20
        const val MAX_BACKS = 2
    }
}
