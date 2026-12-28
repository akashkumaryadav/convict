/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.agent.TaskTracker
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.skills.ElementRef
import com.skynet.jarvis.skills.Skill
import com.skynet.jarvis.skills.SkillFeedback
import com.skynet.jarvis.skills.SkillLookup
import com.skynet.jarvis.skills.SkillMatcher
import com.skynet.jarvis.skills.SkillOp
import com.skynet.jarvis.skills.SkillStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** FR-39: a matching skill expands into ordinary verified steps, before the grammar and the model. */
class PlannerSkillTest {
    private val yt = "com.google.android.youtube"
    private val search = Skill(
        id = "yt-search", pkg = yt, app = "YouTube", name = "search {q} on youtube", goalPattern = "search {q} on youtube",
        slots = listOf("q"),
        steps = listOf(
            SkillStep(SkillOp.Open("YouTube", yt)),
            SkillStep(SkillOp.Tap, ElementRef(role = "ImageButton", label = "Search", viewId = "menu_item_1")),
            SkillStep(SkillOp.Type(slot = "q", submit = true), ElementRef(role = "EditText", hint = "Search YouTube", viewId = "search_edit_text")),
            SkillStep(SkillOp.Tap, ElementRef(role = "TextView", viewId = "title", x = 0.5f, y = 0.25f)),
        ),
    )
    private val share = Skill(
        id = "yt-share", pkg = yt, app = "YouTube", name = "share this video on youtube", goalPattern = "share this video on youtube",
        slots = emptyList(),
        steps = listOf(SkillStep(SkillOp.Open("YouTube", yt)), SkillStep(SkillOp.Tap, ElementRef(label = "Send", viewId = "send"))),
    )
    private val lookup = SkillLookup { goal -> SkillMatcher.match(goal, null, listOf(search, share)) }
    private val planner = Planner(skills = lookup)

    @Test fun aMatchingSkillExpandsIntoVerifiedSteps() {
        val steps = planner.plan(listOf(Action.ScreenAct("search lofi on youtube")))
        assertTrue(steps.all { it.step is Step.Skill })
        assertEquals(listOf("Open YouTube", "Tap “Search”", "Type “lofi” and submit", "Tap title"), steps.map { it.label })
        assertEquals(listOf(Expectation.AppInFront("YouTube"), Expectation.ScreenChanged, Expectation.ScreenChanged, Expectation.ScreenChanged),
            steps.map { it.expectation })
        assertEquals("the slot is filled from the goal", "lofi", (steps[2].step as Step.Skill).step.text())
        assertEquals(listOf(0, 1, 2, 3), steps.map { (it.step as Step.Skill).index })
        assertTrue(steps.all { it.actionIndex == 0 })
        assertEquals("YouTube", steps[0].opensApp)
        assertTrue(steps.drop(1).all { it.actsOnScreen })
        assertTrue("typing a search is not outbound", steps.none { it.risk.needsReview })
    }

    @Test fun aSkillComesBeforeTheGrammar() {
        val grammarOnly = Planner().plan(listOf(Action.ScreenAct("search lofi on youtube")))
        assertTrue(grammarOnly.all { it.step is Step.Screen })
        assertTrue(planner.plan(listOf(Action.ScreenAct("search lofi on youtube"))).all { it.step is Step.Skill })
    }

    @Test fun noSkillNoChange() {
        val goal = "in youtube search lofi and tap the first video"
        assertEquals(Planner().plan(listOf(Action.ScreenAct(goal))), planner.plan(listOf(Action.ScreenAct(goal))))
    }

    @Test fun aRiskyButtonInASkillStillNeedsReview() {
        val steps = planner.plan(listOf(Action.ScreenAct("share this video on youtube")))
        assertTrue(steps.last().risk.needsReview)
    }

    // ── replay through the Coordinator ──

    private val probe = FakeProbe()
    private val exec = FakeExecutor(probe)
    private val feedback = object : SkillFeedback {
        val events = mutableListOf<String>()
        override fun succeeded(skillId: String) { events += "ok $skillId" }
        override fun failed(skillId: String, goal: String, step: Int, why: String?) { events += "fail $skillId@$step: $why" }
        override fun lessons(skillId: String): List<String> = listOf("Step 3 (Tap Search): $skillId moved its search icon")
    }
    private val c = Coordinator(
        executor = exec, probe = probe, tracker = TaskTracker(), clock = FakeClock(),
        scope = CoroutineScope(Dispatchers.Unconfined), planner = planner, skillFeedback = feedback,
    )
    private fun run(goal: String, approval: Approval = Approval.Given) =
        runBlocking { withTimeout(5_000) { c.run(Request(Source.VOICE, Rule(actions = listOf(Action.ScreenAct(goal))), approval = approval)) } }

    @Test fun aReplayRunsEveryStepWithoutTheModel() {
        val r = run("search lofi on youtube")
        assertEquals(ReceiptStatus.COMPLETED, r.status)
        assertEquals(4, exec.ran.size)
        assertTrue(exec.ran.all { it is Step.Skill })
        assertEquals(listOf("ok yt-search"), feedback.events)
    }

    @Test fun aMismatchHandsTheRestToTheModel() {
        exec.canFinishWithModel = true
        exec.script = { s, _ -> if (s is Step.Skill && s.index == 2) StepOutcome(false, "I couldn't find the search box.") else null }
        val r = run("search lofi on youtube")
        assertEquals(ReceiptStatus.COMPLETED, r.status)
        val model = exec.ran.last() as Step.ModelGoal
        assertEquals("search lofi on youtube", model.goal)
        assertEquals("the model continues from the step that failed", listOf("open YouTube", "tap “Search”"), model.done)
        assertFalse("steps after the mismatch are not replayed", exec.ran.any { it is Step.Skill && it.index == 3 })
        assertEquals(listOf("fail yt-search@2: I couldn't find the search box."), feedback.events)
    }

    @Test fun theSkillsLessonsGoToTheModelThatFinishesIt() {
        exec.canFinishWithModel = true
        exec.script = { s, _ -> if (s is Step.Skill && s.index == 2) StepOutcome(false, "I couldn't find the search box.") else null }
        run("search lofi on youtube")
        val model = exec.ran.last() as Step.ModelGoal
        assertEquals(listOf("Step 3 (Tap Search): yt-search moved its search icon"), model.lessons)
    }

    @Test fun aGrammarFallbackCarriesNoLessons() {
        exec.canFinishWithModel = true
        exec.script = { s, _ -> if (s is Step.Screen) StepOutcome(false, "Not found.") else null }
        run("in youtube search lofi and tap the first video")
        (exec.ran.lastOrNull() as? Step.ModelGoal)?.let { assertTrue(it.lessons.isEmpty()) }
    }

    @Test fun aMismatchWithoutTheModelFailsAndIsRecorded() {
        exec.script = { s, _ -> if (s is Step.Skill && s.index == 1) StepOutcome(false, "Not found.") else null }
        val r = run("search lofi on youtube")
        assertEquals(ReceiptStatus.FAILED, r.status)
        assertEquals(listOf("fail yt-search@1: Not found."), feedback.events)
    }

    @Test fun aSkillCannotSkipTheReview() {
        val r = run("share this video on youtube", approval = Approval.Voice({ "no" }))
        assertEquals(ReceiptStatus.DECLINED, r.status)
        assertFalse("Send was never pressed", exec.ran.any { it is Step.Skill && it.step.op == SkillOp.Tap })
        assertTrue(feedback.events.isEmpty())
    }
}
