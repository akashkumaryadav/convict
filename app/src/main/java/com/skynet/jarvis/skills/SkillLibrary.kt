/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import com.skynet.jarvis.os.Grammar

/**
 * The skills policy in one place (FR-39, FR-40): what matches a goal ([match], used by the Planner and
 * the router), what a replay's outcome does to a skill ([SkillFeedback]), and what is learned from a
 * goal the agent completed ([onGoalCompleted]) or a demonstration ([saveDemo]). Pure over its store.
 *
 * Self-repair (AutoDroid's UI memory + Reflexion): when a replay stops at step k, the lesson is kept
 * and, if the model then finishes the goal, the skill is rewritten as its first k steps + what the
 * model did. A skill that fails [Skill.MAX_FAIL_STREAK] times in a row is benched (the model runs)
 * until the agent completes that goal again and relearns it.
 */
class SkillLibrary(
    val store: SkillStore,
    /** The app in front (package), for skills whose goal doesn't name their app. */
    private val foreground: () -> String? = { null },
    /** Package → its launcher label ("YouTube"). */
    private val appLabel: (String) -> String? = { null },
    private val now: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
) : SkillLookup, SkillFeedback {

    private class Repair(val skillId: String, val goal: String, val step: Int, val at: Long)
    @Volatile private var repair: Repair? = null

    override fun match(goal: String): SkillMatcher.Match? = match(goal, foreground())

    fun match(goal: String, pkg: String?): SkillMatcher.Match? = SkillMatcher.match(goal, pkg, store.all())

    override fun succeeded(skillId: String) {
        store.succeeded(skillId)
        if (repair?.skillId == skillId) repair = null
    }

    override fun lessons(skillId: String): List<String> = store.get(skillId)?.lessons.orEmpty()

    override fun failed(skillId: String, goal: String, step: Int, why: String?) {
        val s = store.get(skillId) ?: return
        // The step as stored (slots as {q}), without quotes so the lesson scrubber keeps the element's name.
        val what = s.steps.getOrNull(step)?.label(s.slots.associateWith { "{$it}" })?.replace("“", "")?.replace("”", "") ?: "step"
        store.failed(skillId, "Step ${step + 1} ($what): ${why?.takeIf { it.isNotBlank() } ?: "didn't match the screen"}")
        repair = Repair(skillId, goal, step, now())
        log("skill \"${s.name}\" stopped at step ${step + 1}")
    }

    /**
     * The agent finished [goal] in [pkg] with [steps] (`ScreenAgent.onGoalCompleted`). Repairs the skill
     * that just stopped short, or learns / relearns one. A trace that only finished what the grammar
     * started is partial: nothing is learned from it.
     */
    fun onGoalCompleted(goal: String, pkg: String, steps: List<SkillStep>): SkillLearner.Result? {
        val r = repair?.takeIf { it.goal == goal && now() - it.at <= REPAIR_MS }
        repair = null
        if (r != null) {
            val old = store.get(r.skillId) ?: return null
            val values = SkillMatcher.bind(old.goalPattern, goal) ?: SkillMatcher.bind(old.name, goal) ?: emptyMap()
            val prefix = old.steps.take(r.step).map { fillSlots(it, values) }
            return learnInto(goal, old.pkg, old.app, prefix + steps, Skill.SOURCE_AGENT, keep = old)
        }
        if (Grammar.parseGoal(goal)?.isNotEmpty() == true) return null
        val app = appLabel(pkg) ?: return null
        val same = SkillMatcher.match(goal, pkg, store.all().map { it.copy(failStreak = 0) })?.skill?.takeIf { it.pkg == pkg }
        return learnInto(goal, pkg, app, steps, Skill.SOURCE_AGENT, keep = same)
    }

    /** "Watch me" → "done" → a name: saves the demonstration as a skill. */
    fun saveDemo(phrase: String, pkg: String, steps: List<SkillStep>): SkillLearner.Result {
        val app = steps.firstNotNullOfOrNull { (it.op as? SkillOp.Open)?.takeIf { o -> o.pkg == pkg }?.app } ?: appLabel(pkg) ?: pkg
        return learnInto(phrase, pkg, app, steps, Skill.SOURCE_DEMO, keep = null)
    }

    fun rename(id: String, name: String) = store.rename(id, name)
    fun delete(id: String) = store.delete(id)

    private fun learnInto(goal: String, pkg: String, app: String, steps: List<SkillStep>, source: String, keep: Skill?): SkillLearner.Result {
        val r = SkillLearner.learn(goal, pkg, app, steps, source, now())
        if (r is SkillLearner.Result.Learned) {
            val s = keep?.let { k ->
                r.skill.copy(id = k.id, name = if (k.name == k.goalPattern) r.skill.name else k.name, lessons = k.lessons,
                    successCount = k.successCount, failCount = k.failCount, failStreak = 0, createdAt = k.createdAt, lastUsed = now())
            } ?: r.skill
            store.save(s)
            log("${if (keep != null) "updated" else "learned"} skill \"${s.name}\" (${s.steps.size} steps)")
            return SkillLearner.Result.Learned(s)
        }
        log("not learned: $r")
        return r
    }

    /** A slot step back to the text it had (so the learner can generalise the whole trace again). */
    private fun fillSlots(s: SkillStep, values: Map<String, String>): SkillStep {
        val op = s.op
        val typed = if (op is SkillOp.Type && op.slot != null) op.copy(slot = null, literal = values[op.slot] ?: op.slot) else op
        return s.copy(op = typed, target = s.target?.let { it.copy(label = ElementLocator.fill(it.label, values)) })
    }

    companion object {
        /** The model's rescue must finish within this long after the replay stopped to count as a repair. */
        const val REPAIR_MS = 5 * 60_000L
    }
}
