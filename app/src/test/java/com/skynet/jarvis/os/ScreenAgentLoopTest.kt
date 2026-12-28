/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import com.skynet.jarvis.agent.StepState
import com.skynet.jarvis.exec.FakeClock
import com.skynet.jarvis.exec.FakeProbe
import com.skynet.jarvis.exec.Verifier
import com.skynet.jarvis.vision.IconDescriber
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** FR-35/36: the plan–act–reflect loop with a fake model and a fake phone. */
class ScreenAgentLoopTest {

    /** A phone whose screen changes according to [next] (null = the op had no visible effect). */
    private class FakeScreen(var current: ScreenSnapshot, val next: (ScreenSnapshot, AgentOp, UiNode?) -> ScreenSnapshot?) : AgentScreen {
        val performed = ArrayList<AgentOp>()
        override suspend fun capture(): ScreenSnapshot = current
        override suspend fun perform(op: AgentOp, node: UiNode?): Boolean {
            performed += op
            next(current, op, node)?.let { current = it }
            return true
        }
    }

    private class FakeModel(val plan: String? = "1. Open search\n2. Type the query\n3. Play the first video", val step: (String) -> String?) : AgentModel {
        val prompts = ArrayList<Pair<AgentModel.Kind, String>>()
        override suspend fun complete(kind: AgentModel.Kind, dynamic: String): String? {
            prompts += kind to dynamic
            return when (kind) {
                AgentModel.Kind.PLAN -> plan
                AgentModel.Kind.REPLAN -> "Scroll down and look for it"
                AgentModel.Kind.STEP -> step(dynamic)
            }
        }
        fun calls(k: AgentModel.Kind) = prompts.count { it.first == k }
        val stepPrompts get() = prompts.filter { it.first == AgentModel.Kind.STEP }.map { it.second }
    }

    private class FakeUi(val answers: ArrayDeque<Boolean> = ArrayDeque()) : AgentUi {
        var plan: List<String> = emptyList()
        val subgoals = ArrayList<Pair<Int, StepState>>()
        val replanned = ArrayList<Pair<Int, String>>()
        var asked = 0
        val audits = ArrayList<String>()
        override fun plan(subgoals: List<String>) { plan = subgoals }
        override fun subgoal(i: Int, state: StepState) { subgoals += i to state }
        override fun replanned(i: Int, text: String) { replanned += i to text }
        override fun action(label: String): Int = -1
        override fun actionDone(row: Int, ok: Boolean) = Unit
        override fun progress(text: String) = Unit
        override fun audit(what: String, detail: String) { audits += what }
        override suspend fun keepGoing(screens: Int): Boolean { asked++; return answers.removeFirstOrNull() ?: false }
    }

    private fun page(n: Int, vararg extra: UiNode) = ScreenSnapshot("com.example.app", 1080, 2400, listOf(
        UiNode(0, text = "Page $n", clickable = true, l = 0, t = 300, r = 1080, b = 400),
        UiNode(1, desc = "Search", clickable = true, l = 900, t = 80, r = 1000, b = 180),
    ) + extra.mapIndexed { k, x -> x.copy(i = 2 + k) })

    private fun loop(screen: FakeScreen, model: FakeModel, ui: FakeUi, budget: Int = 4, describer: IconDescriber = IconDescriber.NoOp): AgentLoop {
        val probe = FakeProbe().apply { onRead = { p, _ -> p.hash = screen.current.fingerprint() } }
        return AgentLoop(screen, model, ui, Verifier(probe, FakeClock()), budget = { budget }, describer = describer)
    }

    /** Scrolling always shows a new page: the agent makes progress forever. */
    private fun endless() = FakeScreen(page(0)) { cur, op, _ ->
        if (op is AgentOp.Scroll) page(cur.nodes[0].text.removePrefix("Page ").toInt() + 1) else null
    }

    @Test fun budgetReachedAsksAndNoStopsWithHonestSummary() = runBlocking {
        val model = FakeModel { "SCROLL down" }
        val ui = FakeUi(ArrayDeque(listOf(false)))
        val r = loop(endless(), model, ui, budget = 4).run("find the rain video")
        assertEquals(1, ui.asked)
        assertEquals(4, r.screens)
        assertFalse(r.outcome.ok)
        assertTrue(r.outcome.en, r.outcome.en.contains("4 screens"))
        assertTrue(r.outcome.en, r.outcome.en.contains("scrolled down"))
        assertTrue(r.outcome.en, r.outcome.en.contains("Not finished"))
        assertEquals(1 + 4, r.modelCalls) // 1 plan + 1 per screen
    }

    @Test fun yesGivesAnotherBudget() = runBlocking {
        val model = FakeModel { "SCROLL down" }
        val ui = FakeUi(ArrayDeque(listOf(true, false)))
        val r = loop(endless(), model, ui, budget = 4).run("find the rain video")
        assertEquals(2, ui.asked)
        assertEquals(8, r.screens)
        assertEquals(8, model.calls(AgentModel.Kind.STEP))
    }

    @Test fun planIsShownAndNextAdvancesIt() = runBlocking {
        val replies = ArrayDeque(listOf("Think: search first\nTAP 2", "NEXT", "DONE"))
        val screen = FakeScreen(page(0)) { _, op, _ -> if (op is AgentOp.Tap) page(1) else null }
        val ui = FakeUi()
        val r = loop(screen, FakeModel { replies.removeFirst() }, ui).run("search lofi")
        assertTrue(r.outcome.ok)
        assertEquals(3, ui.plan.size)
        assertTrue(ui.subgoals.contains(0 to StepState.DONE))
        assertTrue(ui.subgoals.contains(1 to StepState.RUNNING))
        assertEquals(1, r.steps.size)
    }

    @Test fun stepPromptCarriesPlanCurrentSubgoalAndLastThreeActions() = runBlocking {
        val model = FakeModel { "SCROLL down" }
        loop(endless(), model, FakeUi(), budget = 5).run("find the rain video")
        val p = model.stepPrompts.last()
        assertTrue(p, p.contains("Plan:"))
        assertTrue(p, p.contains("→ now"))
        val recent = p.lineSequence().filter { it.startsWith("- ") }.toList()
        assertEquals(3, recent.size)
    }

    @Test fun aSkillsLessonsGoIntoTheFirstStepPrompt() = runBlocking {
        val replies = ArrayDeque(listOf("TAP 2", "DONE"))
        val screen = FakeScreen(page(0)) { _, op, _ -> if (op is AgentOp.Tap) page(1) else null }
        val model = FakeModel { replies.removeFirst() }
        loop(screen, model, FakeUi()).run("search lofi", done = listOf("open YouTube"),
            lessons = listOf("Step 1 (Tap Library): old tab", "Step 2 (Tap Search): didn't match the screen"))
        val first = model.stepPrompts.first()
        val line = first.lineSequence().single { it.startsWith("Lesson: ") }
        assertTrue(line, line.contains("Step 2 (Tap Search): didn't match the screen"))
        assertTrue("the most recent lesson comes first", line.indexOf("Step 2") < line.indexOf("Step 1").let { if (it < 0) Int.MAX_VALUE else it })
        assertFalse("a lesson is cleared once a step works", model.stepPrompts[1].contains("Lesson:"))
    }

    @Test fun noLessonsNoLessonLine() = runBlocking {
        val model = FakeModel { "DONE" }
        loop(FakeScreen(page(0)) { _, _, _ -> null }, model, FakeUi()).run("search lofi")
        assertFalse(model.stepPrompts.first().contains("Lesson:"))
    }

    @Test fun noChangeAddsReflectionAndReplansOncePerSubgoal() = runBlocking {
        val model = FakeModel { "TAP 1" }        // "Page 0" does nothing
        val screen = FakeScreen(page(0)) { _, _, _ -> null }
        val ui = FakeUi()
        val r = loop(screen, model, ui, budget = 4).run("open the settings page")
        val second = model.stepPrompts[1]
        assertTrue(second, second.contains("Lesson:"))
        assertTrue(second, second.contains("nothing changed"))
        assertEquals(1, model.calls(AgentModel.Kind.REPLAN))
        assertEquals(0 to "Scroll down and look for it", ui.replanned.single())
        assertTrue(model.stepPrompts[1].contains("Scroll down and look for it"))
        // Model calls stay bounded: 1 plan + 1 replan per subgoal + 1 per screen.
        assertTrue(r.modelCalls <= 1 + 3 + r.screens)
    }

    @Test fun deadEndsBackOutAtMostTwice() = runBlocking {
        val model = FakeModel { "TAP 1" }
        val screen = FakeScreen(page(0)) { _, _, _ -> null }
        val r = loop(screen, model, FakeUi(ArrayDeque(listOf(true, true))), budget = 4).run("open the settings page")
        val backs = screen.performed.count { it == AgentOp.Back }
        assertTrue("backs=$backs", backs in 1..2)
        assertEquals(12, r.screens)
        assertFalse(r.outcome.ok)
    }

    @Test fun refusalStopsBeforeActing() = runBlocking {
        val pay = UiNode(0, text = "Pay ₹500", clickable = true, l = 0, t = 1800, r = 1080, b = 1900)
        val screen = FakeScreen(page(0, pay)) { _, _, _ -> page(1) }
        val r = loop(screen, FakeModel { "TAP 3" }, FakeUi()).run("check my order status")
        assertTrue(r.outcome.refused)
        assertTrue(screen.performed.isEmpty())
    }

    @Test fun secretFieldsAreNeverTyped() = runBlocking {
        val pw = UiNode(0, hint = "Password", editable = true, focused = true, password = true, l = 0, t = 600, r = 1080, b = 700)
        val screen = FakeScreen(page(0, pw)) { _, _, _ -> page(1) }
        val r = loop(screen, FakeModel { "TYPE hunter2" }, FakeUi()).run("log in to the app")
        assertTrue(r.outcome.refused)
        assertTrue(screen.performed.isEmpty())
    }

    @Test fun protectedAppsAreLeftAlone() = runBlocking {
        val screen = FakeScreen(page(0).copy(pkg = "in.org.npci.upiapp")) { _, _, _ -> null }
        val model = FakeModel { "TAP 1" }
        val r = loop(screen, model, FakeUi()).run("check balance")
        assertFalse(r.outcome.ok)
        assertEquals(0, model.prompts.size)
        assertTrue(screen.performed.isEmpty())
    }

    @Test fun goalCompletedIsEmittedOnlyOnSuccess() = runBlocking {
        var emitted: Triple<String, String, List<AgentStepRecord>>? = null
        val replies = ArrayDeque(listOf("TAP 1", "TYPE_SUBMIT lofi", "DONE"))
        val screen = FakeScreen(page(0)) { cur, _, _ -> page(cur.nodes[0].text.removePrefix("Page ").toInt() + 1) }
        val l = loop(screen, FakeModel { replies.removeFirst() }, FakeUi())
        l.onGoalCompleted = { g, pkg, steps -> emitted = Triple(g, pkg, steps) }
        assertTrue(l.run("search lofi").outcome.ok)
        val (g, pkg, steps) = emitted!!
        assertEquals("search lofi", g)
        assertEquals("com.example.app", pkg)
        assertEquals(listOf("TAP", "TYPE_SUBMIT"), steps.map { it.op })
        assertEquals("Search", steps[0].label)
        assertEquals("tap", steps[0].role)
        assertTrue("typed text from the goal is a slot", steps[1].textSlot)

        emitted = null
        val failing = loop(FakeScreen(page(0)) { _, _, _ -> null }, FakeModel { "FAIL login needed" }, FakeUi())
        failing.onGoalCompleted = { g2, p2, s2 -> emitted = Triple(g2, p2, s2) }
        assertFalse(failing.run("search lofi").outcome.ok)
        assertNull(emitted)
    }

    @Test fun junkPlanFallsBackToNoPlan() = runBlocking {
        val ui = FakeUi()
        val r = loop(FakeScreen(page(0)) { _, _, _ -> null }, FakeModel(plan = "I cannot") { "DONE" }, ui).run("open it")
        assertTrue(r.outcome.ok)
        assertTrue(ui.plan.isEmpty())
        assertEquals(2, r.modelCalls)
    }

    @Test fun unparseableStepFailsHonestly() = runBlocking {
        val r = loop(FakeScreen(page(0)) { _, _, _ -> null }, FakeModel { "hmm, let me think" }, FakeUi()).run("open it")
        assertFalse(r.outcome.ok)
        assertTrue(r.outcome.en.contains("next step"))
    }

    @Test fun marksAreResolvedToTheRightNode() = runBlocking {
        var tapped: UiNode? = null
        val screen = FakeScreen(page(0)) { _, op, n -> if (op is AgentOp.Tap) { tapped = n; page(1) } else null }
        val replies = ArrayDeque(listOf("TAP 2", "DONE"))
        loop(screen, FakeModel { replies.removeFirst() }, FakeUi()).run("search")
        // Marks are top-to-bottom: [1] = Search (t=80), [2] = Page 0 (t=300).
        assertEquals("Page 0", tapped?.text)
    }

    @Test fun stopCancelsInsteadOfBeingSwallowed() = runBlocking {
        val l = loop(FakeScreen(page(0)) { _, _, _ -> null }, FakeModel { throw kotlinx.coroutines.CancellationException("stop") }, FakeUi())
        val thrown = runCatching { l.run("open it") }.exceptionOrNull()
        assertTrue("$thrown", thrown is kotlinx.coroutines.CancellationException)
    }

    @Test fun aModelErrorIsJustNoAnswer() = runBlocking {
        val r = loop(FakeScreen(page(0)) { _, _, _ -> null }, FakeModel { error("GPU hiccup") }, FakeUi()).run("open it")
        assertFalse(r.outcome.ok)
        assertTrue(r.outcome.en.contains("next step"))
    }
}
