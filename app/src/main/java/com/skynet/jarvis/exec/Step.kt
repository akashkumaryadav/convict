/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.os.Cmd
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.skills.SkillOp
import com.skynet.jarvis.skills.SkillStep

/** One unit of work for the [Executor]. */
sealed interface Step {
    /** A rule action ("open YouTube", "call papa"). */
    data class Do(val action: Action) : Step

    /** One step of a screen goal the grammar understood; [goal] gates risky buttons. */
    data class Screen(val cmd: Cmd, val goal: String, val insideApp: Boolean) : Step

    /**
     * One step of a learned skill (FR-39), replayed without the model; [step] has its slots filled.
     * [index] = its position in the skill (for the lesson when it doesn't match); [goal] gates risky buttons.
     */
    data class Skill(val step: SkillStep, val goal: String, val skillId: String, val index: Int) : Step

    /**
     * The grammar's steps stopped short: the on-device model finishes [goal] from the live screen.
     * [lessons] = what a skill replay learned before (Reflexion), most recent last; they go into its prompt.
     */
    data class ModelGoal(val goal: String, val done: List<String>, val lessons: List<String> = emptyList()) : Step
}

/** A step with everything the loop needs to run, check and explain it (FR-01). */
data class PlannedStep(
    val step: Step,
    val expectation: Expectation,
    val risk: Risk,
    /** Running it twice does no harm (open an app, set an absolute volume): retries allowed. */
    val idempotent: Boolean,
    /** Card row ("Open YouTube"). */
    val label: String,
    /** Spoken name in a failure ("open YouTube"). */
    val describe: String,
    /** Which action of the rule it came from (a screen goal expands into several steps). */
    val actionIndex: Int,
) {
    /** The app this step leaves in front, if any ("open YouTube", "search lofi in YouTube"). */
    val opensApp: String? get() = when (step) {
        is Step.Do -> (step.action as? Action.OpenApp)?.name
        is Step.Screen -> when (val c = step.cmd) {
            is Cmd.Open -> if (step.insideApp) null else c.app
            is Cmd.Search -> c.app
            is Cmd.Play -> c.app
            else -> null
        }
        is Step.Skill -> (step.step.op as? SkillOp.Open)?.app
        is Step.ModelGoal -> null
    }

    /** Acts on whatever is on screen now, so the right app must be in front (FR-14). */
    val actsOnScreen: Boolean get() = when (step) {
        is Step.Do -> step.action is Action.Tap || step.action is Action.TypeText || step.action is Action.Scroll
        is Step.Screen -> step.cmd is Cmd.Tap || step.cmd is Cmd.Type || step.cmd is Cmd.Scroll ||
            (step.cmd is Cmd.Search && step.cmd.app == null)
        is Step.Skill -> step.step.op.let { it == SkillOp.Tap || it is SkillOp.Type || it is SkillOp.Scroll || it == SkillOp.Enter }
        is Step.ModelGoal -> false
    }

    /** The on-screen target it will press, for the ambiguity check. */
    val tapTarget: String? get() = when (step) {
        is Step.Do -> (step.action as? Action.Tap)?.target
        is Step.Screen -> (step.cmd as? Cmd.Tap)?.target
        // Replay finds its element by identity (skills.ElementLocator), which refuses look-alikes itself.
        is Step.Skill -> null
        is Step.ModelGoal -> null
    }
}
