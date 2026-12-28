/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.exec.Step
import com.skynet.jarvis.os.AppControl
import com.skynet.jarvis.os.Outcome
import com.skynet.jarvis.os.Safety
import com.skynet.jarvis.os.Screen
import com.skynet.jarvis.os.ScreenMatcher
import kotlinx.coroutines.delay

/**
 * Performs one replayed skill step on the phone (FR-39). Finds the element by identity
 * ([ElementLocator]) on the live screen; when it isn't there, fails so the Coordinator hands the rest
 * of the goal to the model. Never types into a secret field and never presses a risky button the goal
 * didn't ask for (the same [Safety] check as the agent). Verification is the Coordinator's job.
 */
class SkillRunner(private val control: AppControl) {

    suspend fun run(s: Step.Skill): Outcome {
        val step = s.step
        return when (val op = step.op) {
            is SkillOp.Open -> control.open(op.app)
            SkillOp.Tap -> tap(step, s.goal)
            is SkillOp.Type -> type(step, op)
            SkillOp.Enter -> {
                val (cap, field) = find(step, typing = true) ?: return notFound(step)
                if (Screen.submit(cap, field)) ok() else notFound(step)
            }
            is SkillOp.Scroll -> control.scroll(op.dir)
            SkillOp.Back -> control.system("back")
        }
    }

    private suspend fun tap(step: SkillStep, goal: String): Outcome {
        val (cap, node) = find(step, typing = false) ?: return notFound(step)
        val label = node.label.ifBlank { node.viewId }
        if (!Safety.allowed(label, goal)) {
            Audit.record(Category.ACCESSIBILITY, "Refused to press \"${label.take(40)}\"", "skill replay; goal didn't ask for it", dedupeMs = 0)
            return Outcome(false, "I didn't press \"${label.take(40)}\" because you didn't ask for that.",
                "\"${label.take(40)}\" नहीं दबाया, क्योंकि आपने वो नहीं कहा था।", refused = true)
        }
        return if (Screen.click(cap, node)) ok() else notFound(step)
    }

    private suspend fun type(step: SkillStep, op: SkillOp.Type): Outcome {
        val text = op.literal.orEmpty()
        if (text.isEmpty()) return Outcome.fail("I didn't know what to type.", "क्या लिखना है, पता नहीं चला।")
        val hit = find(step, typing = true) ?: Screen.waitFor(800) { ScreenMatcher.typingTarget(it.snap) }
        val (cap, field) = hit ?: return notFound(step)
        if (SecretField.isSecret(field)) {
            return Outcome(false, "That's a password or code box: please type it yourself.", "यह पासवर्ड/कोड की जगह है: इसे आप खुद लिखें।", refused = true)
        }
        if (!Screen.setText(cap, field, text)) return notFound(step)
        if (op.submit) { delay(120); Screen.submit(cap, field) }
        return ok()
    }

    /** Polls the live screen for the step's element (the screen may still be loading). */
    private suspend fun find(step: SkillStep, typing: Boolean) = step.target?.let { ref ->
        Screen.waitFor(FIND_MS) { ElementLocator.find(it.snap, ref, typing = typing) }
    }.also { if (it == null) DebugLog.log("SKILL", "not found: ${step.label()}") }

    private fun ok() = Outcome(true, "", "")

    private fun notFound(step: SkillStep) = Outcome.fail(
        "I couldn't find ${step.target?.describe() ?: "that"} on the screen.",
        "स्क्रीन पर ${step.target?.describe() ?: "वो"} नहीं मिला।",
    )

    companion object {
        const val FIND_MS = 2_500L
    }
}
