/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.agent.TaskLabels
import com.skynet.jarvis.os.Cmd
import com.skynet.jarvis.os.Grammar
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Describe

/**
 * Actions → ordered steps, each with its expected outcome, risk and retry safety (FR-01). Pure.
 * A screen goal the grammar understands expands into ordinary steps, so it runs in the same loop
 * (verified, stoppable, on the card) instead of a second loop inside the screen agent.
 */
class Planner(private val parseGoal: (String) -> List<Cmd>? = Grammar::parseGoal) {

    fun plan(actions: List<Action>): List<PlannedStep> = actions.flatMapIndexed { i, a ->
        val cmds = (a as? Action.ScreenAct)?.let { parseGoal(it.goal) }?.takeIf { it.isNotEmpty() }
        cmds?.mapIndexed { k, c -> screenStep(c, a.goal, insideApp = k > 0, index = i) } ?: listOf(step(a, i))
    }

    private fun step(a: Action, index: Int) = PlannedStep(
        step = Step.Do(a), expectation = expectation(a), risk = Risk.of(a), idempotent = idempotent(a),
        label = TaskLabels.step(a), describe = Describe.action(a), actionIndex = index,
    )

    private fun screenStep(c: Cmd, goal: String, insideApp: Boolean, index: Int): PlannedStep {
        val label = TaskLabels.cmd(c)
        return PlannedStep(
            step = Step.Screen(c, goal, insideApp), expectation = expectation(c, insideApp), risk = risk(c),
            idempotent = idempotent(c), label = label, describe = label.replaceFirstChar { it.lowercase() }, actionIndex = index,
        )
    }

    private fun expectation(a: Action): Expectation = when (a) {
        is Action.OpenApp -> a.query?.takeIf { it.isNotBlank() }?.let { Expectation.QueryVisible(it) } ?: Expectation.AppInFront(a.name)
        is Action.Volume -> if (a.steps == 0) Expectation.Nothing else Expectation.VolumeChanged(if (a.steps > 0) 1 else -1)
        is Action.SystemCmd -> system(a.command)
        is Action.TypeText -> if (a.submit) Expectation.ScreenChanged else Expectation.TextEntered(a.text)
        is Action.Tap, is Action.Scroll -> Expectation.ScreenChanged
        else -> Expectation.Nothing
    }

    private fun expectation(c: Cmd, insideApp: Boolean): Expectation = when (c) {
        is Cmd.Open -> if (insideApp) Expectation.ScreenChanged else Expectation.AppInFront(c.app)
        is Cmd.Search -> Expectation.QueryVisible(c.query)
        is Cmd.Tap, is Cmd.Scroll -> Expectation.ScreenChanged
        is Cmd.Type -> if (c.submit) Expectation.ScreenChanged else Expectation.TextEntered(c.text)
        is Cmd.System -> system(c.command)
        is Cmd.Play, is Cmd.Media -> Expectation.Nothing
    }

    private fun system(command: String): Expectation {
        val n = command.substringAfterLast('_').toIntOrNull()
        return when {
            n != null && command.startsWith("volume_pct_") -> Expectation.VolumeIs(n, percent = true)
            n != null && command.startsWith("volume_level_") -> Expectation.VolumeIs(n, percent = false)
            else -> Expectation.Nothing
        }
    }

    private fun risk(c: Cmd): Risk = when (c) {
        is Cmd.Tap -> Risk.of(Action.Tap(c.target))
        is Cmd.Type -> Risk.of(Action.TypeText(c.text, c.submit))
        is Cmd.System -> Risk.of(Action.SystemCmd(c.command))
        is Cmd.Media -> Risk.of(Action.Media(c.command))
        is Cmd.Open, is Cmd.Search, is Cmd.Play, is Cmd.Scroll -> Risk.SENSITIVE
    }

    /** Toggles and relative moves are not safe to repeat (a second Back leaves the app). */
    private val nonIdempotentSystem = setOf("back", "recents", "recent_apps", "screenshot", "split_screen")

    private fun idempotent(a: Action): Boolean = when (a) {
        is Action.OpenApp, is Action.SpendQuery, Action.ListRules, is Action.Remember, is Action.SetBudget, is Action.GestureMode -> true
        is Action.TypeText -> !a.submit
        is Action.SystemCmd -> a.command !in nonIdempotentSystem
        else -> false // relative volume, media toggles, taps, scrolls, speech, anything outbound
    }

    private fun idempotent(c: Cmd): Boolean = when (c) {
        is Cmd.Open, is Cmd.Search -> true
        is Cmd.Type -> !c.submit
        is Cmd.System -> c.command !in nonIdempotentSystem
        is Cmd.Play, is Cmd.Tap, is Cmd.Scroll, is Cmd.Media -> false
    }
}
