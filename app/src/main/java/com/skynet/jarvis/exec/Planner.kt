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
import com.skynet.jarvis.skills.ElementLocator
import com.skynet.jarvis.skills.SkillLookup
import com.skynet.jarvis.skills.SkillMatcher
import com.skynet.jarvis.skills.SkillOp
import com.skynet.jarvis.skills.SkillStep
import com.skynet.jarvis.skills.SkillSteps

/**
 * Actions → ordered steps, each with its expected outcome, risk and retry safety (FR-01). Pure.
 * A screen goal the grammar understands expands into ordinary steps, so it runs in the same loop
 * (verified, stoppable, on the card) instead of a second loop inside the screen agent.
 * A learned skill (FR-39) comes first: its steps replay without the model, each verified the same way.
 */
class Planner(
    private val parseGoal: (String) -> List<Cmd>? = Grammar::parseGoal,
    private val skills: SkillLookup = SkillLookup.NONE,
) {

    fun plan(actions: List<Action>): List<PlannedStep> = actions.flatMapIndexed { i, a ->
        if (a is Action.ScreenAct) skills.match(a.goal)?.let { m -> return@flatMapIndexed skillSteps(m, a.goal, i) }
        val cmds = (a as? Action.ScreenAct)?.let { parseGoal(it.goal) }?.takeIf { it.isNotEmpty() }
        cmds?.mapIndexed { k, c -> screenStep(c, a.goal, insideApp = k > 0, index = i) } ?: listOf(step(a, i))
    }

    /** A skill's steps with the goal's slot values filled in; the same risk policy as any other step. */
    private fun skillSteps(m: SkillMatcher.Match, goal: String, index: Int): List<PlannedStep> =
        m.skill.steps.mapIndexed { k, raw ->
            val s = fill(raw, m.values)
            val label = s.label()
            PlannedStep(
                step = Step.Skill(s, goal, m.skill.id, k), expectation = expectation(s), risk = risk(s),
                idempotent = s.op is SkillOp.Open || (s.op as? SkillOp.Type)?.submit == false,
                label = label, describe = label.replaceFirstChar { it.lowercase() }, actionIndex = index,
            )
        }

    private fun fill(s: SkillStep, values: Map<String, String>): SkillStep {
        val op = s.op
        val typed = if (op is SkillOp.Type && op.slot != null) op.copy(slot = null, literal = values[op.slot].orEmpty()) else op
        return SkillStep(typed, s.target?.let { t -> t.copy(label = ElementLocator.fill(t.label, values), hint = ElementLocator.fill(t.hint, values)) })
    }

    private fun expectation(s: SkillStep): Expectation = when (val op = s.op) {
        is SkillOp.Open -> Expectation.AppInFront(op.app)
        is SkillOp.Type -> if (op.submit) Expectation.ScreenChanged else Expectation.TextEntered(s.text().orEmpty())
        SkillOp.Tap, is SkillOp.Scroll, SkillOp.Back, SkillOp.Enter -> Expectation.ScreenChanged
    }

    /** Through [Risk] like every other step: a Send button or a submitted message still gets a review. */
    private fun risk(s: SkillStep): Risk = when (val op = s.op) {
        is SkillOp.Open, is SkillOp.Scroll -> Risk.SENSITIVE
        SkillOp.Tap -> Risk.of(Action.Tap(listOf(s.target?.label, s.target?.viewId?.replace('_', ' ')).filterNot { it.isNullOrBlank() }.joinToString(" ")))
        is SkillOp.Type -> Risk.of(Action.TypeText(s.text().orEmpty(), op.submit && !SkillSteps.isSearchField(s.target)))
        SkillOp.Enter -> Risk.of(Action.TypeText("", submit = !SkillSteps.isSearchField(s.target)))
        SkillOp.Back -> Risk.of(Action.SystemCmd("back"))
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
