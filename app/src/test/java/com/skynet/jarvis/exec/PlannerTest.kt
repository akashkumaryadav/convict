/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.os.Cmd
import com.skynet.jarvis.rules.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannerTest {
    private val planner = Planner()
    private fun exp(a: Action) = planner.plan(listOf(a)).single().expectation

    @Test fun everyActionGetsAnExpectation() {
        assertEquals(Expectation.AppInFront("YouTube"), exp(Action.OpenApp("YouTube")))
        assertEquals(Expectation.QueryVisible("lofi"), exp(Action.OpenApp("YouTube", "lofi")))
        assertEquals(Expectation.VolumeChanged(1), exp(Action.Volume(3)))
        assertEquals(Expectation.VolumeChanged(-1), exp(Action.Volume(-1)))
        assertEquals(Expectation.VolumeIs(50, percent = true), exp(Action.SystemCmd("volume_pct_50")))
        assertEquals(Expectation.VolumeIs(8, percent = false), exp(Action.SystemCmd("volume_level_8")))
        assertEquals(Expectation.TextEntered("hello"), exp(Action.TypeText("hello")))
        assertEquals(Expectation.ScreenChanged, exp(Action.TypeText("hello", submit = true)))
        assertEquals(Expectation.ScreenChanged, exp(Action.Tap("Subscriptions")))
        assertEquals(Expectation.ScreenChanged, exp(Action.Scroll("down")))
        assertEquals(Expectation.Nothing, exp(Action.Call("papa")))
        assertEquals(Expectation.Nothing, exp(Action.Media("pause")))
        assertEquals(Expectation.Nothing, exp(Action.Speak("hi")))
    }

    @Test fun stepsCarryRiskLabelsAndTheirAction() {
        val steps = planner.plan(listOf(Action.OpenApp("youtube"), Action.Call("papa")))
        assertEquals(listOf("Open Youtube", "Call Papa"), steps.map { it.label })
        assertEquals(listOf(Risk.SENSITIVE, Risk.OUTBOUND), steps.map { it.risk })
        assertEquals(listOf(0, 1), steps.map { it.actionIndex })
    }

    @Test fun idempotentOnlyWhenRepeatingIsHarmless() {
        fun idem(a: Action) = planner.plan(listOf(a)).single().idempotent
        assertTrue(idem(Action.OpenApp("youtube")))
        assertTrue(idem(Action.SystemCmd("volume_pct_40")))
        assertTrue(idem(Action.TypeText("hi")))
        assertFalse(idem(Action.TypeText("hi", submit = true)))
        assertFalse(idem(Action.Volume(1)))
        assertFalse(idem(Action.Tap("Like")))
        assertFalse(idem(Action.Media("play_pause")))
        assertFalse(idem(Action.SystemCmd("back")))
        listOf(Action.Call("papa"), Action.SendMessage(listOf("mom"), "hi"), Action.Pay("x", 1.0), Action.Reply("ok"))
            .forEach { assertFalse(it.toString(), idem(it)) }
    }

    /** A screen goal the grammar understands becomes ordinary steps in the same loop (no second loop). */
    @Test fun screenGoalExpandsIntoSteps() {
        val steps = planner.plan(listOf(Action.ScreenAct("in youtube search lofi and tap the first video")))
        assertEquals(
            listOf(Step.Screen(Cmd.Search("lofi", "youtube"), "in youtube search lofi and tap the first video", insideApp = false)),
            steps.take(1).map { it.step },
        )
        assertTrue(steps.size >= 2)
        assertTrue(steps.all { it.actionIndex == 0 })
        assertEquals(Expectation.QueryVisible("lofi"), steps[0].expectation)
        assertEquals("youtube", steps[0].opensApp)
        assertEquals(Expectation.ScreenChanged, steps.last().expectation)
    }

    @Test fun goalsTheGrammarDoesNotKnowStayOneModelStep() {
        val s = planner.plan(listOf(Action.ScreenAct("find the cheapest flight to goa"))).single()
        assertEquals(Step.Do(Action.ScreenAct("find the cheapest flight to goa")), s.step)
        assertEquals(Expectation.Nothing, s.expectation)
    }

    @Test fun onScreenTapRiskComesFromItsLabel() {
        val p = Planner(parseGoal = { listOf(Cmd.Open("amazon"), Cmd.Tap("Buy now")) })
        val steps = p.plan(listOf(Action.ScreenAct("buy headphones")))
        assertEquals(Risk.DESTRUCTIVE, steps[1].risk)
        assertEquals(true, steps[1].step.let { it is Step.Screen && it.insideApp })
    }
}
