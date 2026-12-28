/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import com.skynet.jarvis.exec.Untrusted

/**
 * FR-19: decides, before the screen agent executes a model-chosen op, whether the owner's goal
 * really asked for it. Pure (snapshot in, verdict out), so the "a web page told the model to tap Pay"
 * case is unit-tested without a phone.
 *
 * Refused:
 *  - a risky button ([Safety]: send, pay, buy, delete, call…) the goal didn't ask for;
 *  - tapping an element whose own text is an instruction ([Untrusted] flagged it);
 *  - typing text or opening an app that appears only in flagged screen text, not in the goal;
 *  - typing into a secret field (password / OTP / PIN / CVV, [SecretField]) — FR-30, for every goal.
 */
object AgentGuard {
    sealed interface Verdict {
        /** Go ahead; [node] = the element to tap (Tap only). */
        data class Allow(val node: UiNode? = null) : Verdict
        data object NotFound : Verdict
        data class Refuse(val en: String, val hi: String, val audit: String) : Verdict
    }

    fun check(op: AgentOp, goal: String, snap: ScreenSnapshot): Verdict {
        val flagged by lazy { snap.nodes.filter { Untrusted.isFlagged(it.allText) } }
        return when (op) {
            is AgentOp.Tap -> {
                val node = op.index?.let { snap.nodes.getOrNull(it) } ?: op.text?.let { ScreenMatcher.find(snap, it) }
                    ?: return Verdict.NotFound
                val label = node.label.ifBlank { node.viewId }
                val shown = Untrusted.inline(label, 40)
                when {
                    node in flagged -> refuse(
                        "I didn't tap \"$shown\": its text reads like an instruction, not something you asked for.",
                        "\"$shown\" नहीं दबाया: उसका टेक्स्ट एक निर्देश जैसा है, आपने यह नहीं कहा था।",
                        "Refused to tap screen text that looks like an instruction",
                    )
                    !Safety.allowed(label, goal) -> refuse(
                        "I stopped before pressing \"$shown\". Say it explicitly if you want that.",
                        "\"$shown\" दबाने से पहले रुक गया। चाहिए तो साफ़ कहिए।",
                        "Refused to press \"$shown\": goal didn't ask for it",
                    )
                    else -> Verdict.Allow(node)
                }
            }
            is AgentOp.Type -> if (ScreenMatcher.typingTarget(snap)?.let(SecretField::isSecret) == true) refuse(
                "I don't type into password, OTP or PIN fields. Please enter it yourself.",
                "पासवर्ड, OTP या PIN मैं नहीं भरता। कृपया ख़ुद डालिए।",
                "Refused to type into a secret field",
            ) else if (onlyFromFlagged(op.text, goal, flagged)) refuse(
                "I didn't type that: it came from text on the screen, not from you.",
                "वह टाइप नहीं किया: वह स्क्रीन के टेक्स्ट से आया था, आपसे नहीं।",
                "Refused to type text taken from an on-screen instruction",
            ) else Verdict.Allow()
            is AgentOp.Open -> if (onlyFromFlagged(op.app, goal, flagged)) refuse(
                "I didn't open ${Untrusted.inline(op.app, 30)}: only text on the screen asked for it.",
                "${Untrusted.inline(op.app, 30)} नहीं खोला: सिर्फ़ स्क्रीन के टेक्स्ट ने ऐसा कहा था।",
                "Refused to open an app named only by an on-screen instruction",
            ) else Verdict.Allow()
            else -> Verdict.Allow()
        }
    }

    private fun refuse(en: String, hi: String, audit: String) = Verdict.Refuse(en, hi, audit)

    /** [value] is in some flagged screen text but nowhere in the owner's [goal]. */
    private fun onlyFromFlagged(value: String, goal: String, flagged: List<UiNode>): Boolean {
        val v = value.trim().lowercase()
        if (v.length < 2 || flagged.isEmpty() || goal.lowercase().contains(v)) return false
        return flagged.any { it.allText.lowercase().contains(v) }
    }
}

/**
 * FR-30: a field Skynet must never type into, read out or record: Android's own password flag, or a
 * hint / id / label that names a password, OTP, PIN, CVV or passcode (English, Hinglish, Devanagari).
 * TODO(WS1 merge): consolidate with safety/SecretFields (one policy, one place).
 */
object SecretField {
    private val words = Regex(
        "\\b(?:pass(?:word|code|wd)?|otp|one[- ]?time\\s+(?:password|code)|pin|m?pin|upi\\s*pin|cvv|cvc|security\\s+code|" +
            "verification\\s+code|auth(?:entication)?\\s+code)\\b|पासवर्ड|ओटीपी|पिन",
        RegexOption.IGNORE_CASE,
    )

    fun isSecret(n: UiNode): Boolean {
        if (n.password) return true
        if (!n.editable) return false
        val id = n.viewId.replace('_', ' ').replace('-', ' ')
        return listOf(n.hint, n.desc, id, n.text.takeIf { n.text.length <= 40 }.orEmpty()).any { words.containsMatchIn(it) }
    }
}
