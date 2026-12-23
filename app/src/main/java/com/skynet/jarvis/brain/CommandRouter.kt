package com.skynet.jarvis.brain

import com.skynet.jarvis.core.Lang
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Describe
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.RuleEngine
import com.skynet.jarvis.rules.Trigger

/**
 * Utterance → rule → (confirm) → engine.
 * Fast path first (instant, no LLM), then the on-device LLM for anything complex.
 */
class CommandRouter(
    private val compiler: RuleCompiler,
    private val engine: RuleEngine,
) {
    /**
     * @param ask speaks a question and returns the user's answer (voice), or auto-confirms (typed UI).
     * @return what to say back.
     */
    suspend fun handle(utterance: String, ask: suspend (String) -> String?): String {
        val lang = Lang.detect(utterance)
        val fast = FastParser.parse(utterance)
        val rule: Rule = fast
            ?: (if (compiler.available) compiler.compile(utterance) else null)
            ?: return if (compiler.available) {
                Lang.t(lang, "Sorry, I didn't understand that.", "माफ़ कीजिए, समझ नहीं आया।")
            } else {
                Lang.t(lang, "I can only do simple commands until the on-device model is installed.",
                    "ऑन-डिवाइस मॉडल इंस्टॉल होने तक मैं सिर्फ़ आसान कमांड कर सकता हूँ।")
            }

        val description = Describe.rule(rule)
        if (needsConfirmation(rule)) {
            val answer = ask(Lang.t(lang, "$description. Shall I?", "$description. कर दूँ?"))
            if (!Lang.isYes(answer)) return Lang.t(lang, "Okay, cancelled.", "ठीक है, रद्द कर दिया।")
        }

        val feedback = engine.add(rule, lang)
        return feedback ?: if (rule.trigger is Trigger.Now) {
            Lang.t(lang, "Done.", "हो गया।")
        } else {
            Lang.t(lang, "Got it. $description", "ठीक है। $description")
        }
    }

    /** Anything that runs later, or sends something in your name, gets read back first. */
    private fun needsConfirmation(rule: Rule): Boolean =
        rule.trigger !is Trigger.Now ||
            rule.actions.any { it is Action.SendMessage || it is Action.CancelRule }
}
