/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.rules.Describe
import com.skynet.jarvis.rules.Rule

/** What a step would do if the routine ran now (FR-23). */
enum class PreviewVerdict(val label: String) {
    RUNS("runs directly"),
    ASKS_FIRST("would ask first"),
    NEEDS_UNLOCK("needs unlock"),
    BLOCKED("blocked"),
}

data class PreviewStep(
    val label: String,
    val expected: String,
    val risk: Risk,
    val verdict: PreviewVerdict,
    /** Why it can't run now ("Turn on Skynet in Settings → Accessibility…"). */
    val blocker: String? = null,
    /** Acts on whatever is on screen then: the app and target are checked when it runs. */
    val checksScreen: Boolean = false,
)

/** A dry run of a routine or automation: the planned steps, nothing executed. */
data class RulePreview(val title: String, val trigger: String, val paused: Boolean, val steps: List<PreviewStep>) {
    val blockers: List<String> get() = steps.mapNotNull { it.blocker }.distinct()
    val asksFirst: Boolean get() = steps.any { it.verdict == PreviewVerdict.ASKS_FIRST }

    companion object {
        /** Plan + capability preflight for each step, against the phone as it is now. Never executes. */
        fun of(rule: Rule, steps: List<PlannedStep>, preflight: Preflight) = RulePreview(
            title = Describe.rule(rule), trigger = Describe.trigger(rule.trigger), paused = !rule.enabled,
            steps = steps.map { s ->
                val gate = preflight.capabilities(s)
                val verdict = when {
                    gate is Gate.Blocked -> PreviewVerdict.BLOCKED
                    gate is Gate.NeedsUser && gate.handoff == Handoff.Unlock -> PreviewVerdict.NEEDS_UNLOCK
                    s.risk.needsReview -> PreviewVerdict.ASKS_FIRST
                    else -> PreviewVerdict.RUNS
                }
                PreviewStep(s.label, s.expectation.describe(), s.risk, verdict,
                    blocker = (gate as? Gate.Blocked)?.handoff?.en,
                    checksScreen = s.actsOnScreen || s.tapTarget != null)
            },
        )
    }
}
