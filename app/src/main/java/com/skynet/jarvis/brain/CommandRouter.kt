/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Lang
import com.skynet.jarvis.core.Perf
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.actsOnYourBehalf
import com.skynet.jarvis.rules.Describe
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.RuleEngine
import com.skynet.jarvis.rules.RuleJson
import com.skynet.jarvis.rules.Trigger

/** How a command was understood — without running it (Debug → Command lab). */
data class Analysis(
    val utterance: String,
    val lang: String,
    val source: String,          // "fast path", "on-device LLM", "not understood", "LLM not installed"
    val rule: Rule?,
    val ruleJson: String?,
    val llmRaw: String?,
    val description: String?,
    val needsConfirmation: Boolean,
    val millis: Long,
    /** Where the time went, e.g. "fast 1ms" or "LLM GPU load-wait 0ms, prefill≈310ms, decode 640ms". */
    val perf: String? = null,
)

/**
 * Utterance → rule → (confirm) → engine.
 * Fast path first (instant, no LLM), then the on-device LLM for anything complex.
 */
class CommandRouter(
    private val compiler: RuleCompiler,
    private val engine: RuleEngine,
) {
    suspend fun analyze(utterance: String): Analysis {
        val start = System.currentTimeMillis()
        val lang = Lang.detect(utterance)
        val fast = FastParser.parse(utterance)
        val fastMs = System.currentTimeMillis() - start
        var raw: String? = null
        var perf = "fast ${fastMs}ms"
        val (rule, source) = when {
            fast != null -> fast to "fast path"
            !compiler.available -> null to "LLM not installed"
            else -> {
                Perf.mark("fast path miss → LLM", "${fastMs}ms")
                val c = compiler.compileDetailed(utterance)
                raw = c.raw
                c.stats?.let { perf += "; LLM ${it.summary()}" }
                c.rule to if (c.rule != null) "on-device LLM" else "not understood"
            }
        }
        return Analysis(
            utterance, lang, source, rule,
            rule?.let { RuleJson.encodeToString(Rule.serializer(), it) },
            raw, rule?.let(Describe::rule), rule?.let(::needsConfirmation) ?: false,
            System.currentTimeMillis() - start, perf,
        ).also {
            DebugLog.log("BRAIN", "\"$utterance\" → ${it.source}${it.description?.let { d -> ": $d" } ?: ""} (${it.millis} ms)")
            Perf.mark("understood (${it.source})", perf)
        }
    }

    /**
     * @param ask speaks a question and returns the user's answer (voice), or auto-confirms (typed UI).
     * @return what to say back.
     */
    suspend fun handle(utterance: String, ask: suspend (String) -> String?): String {
        val ownTurn = !Perf.active          // typed commands: trace them as their own turn
        if (ownTurn) Perf.begin("typed")
        return try { handleInner(utterance, ask) } finally { if (ownTurn) Perf.end() }
    }

    private suspend fun handleInner(utterance: String, ask: suspend (String) -> String?): String {
        val a = analyze(utterance)
        val lang = a.lang
        val rule = a.rule ?: return when (a.source) {
            "LLM not installed" -> Lang.t(lang, "I can only do simple commands until the on-device model is installed.",
                "ऑन-डिवाइस मॉडल इंस्टॉल होने तक मैं सिर्फ़ आसान कमांड कर सकता हूँ।")
            else -> Lang.t(lang, "Sorry, I didn't understand that.", "माफ़ कीजिए, समझ नहीं आया।")
        }

        val description = a.description ?: Describe.rule(rule)
        if (a.needsConfirmation) {
            val answer = ask(Lang.t(lang, "$description. Shall I?", "$description. कर दूँ?"))
            if (!Lang.isYes(answer)) return Lang.t(lang, "Okay, cancelled.", "ठीक है, रद्द कर दिया।")
        }
        return execute(rule, lang)
    }

    /** Runs/saves an already-understood rule (Debug → Execute skips the spoken confirmation). */
    suspend fun execute(rule: Rule, lang: String): String {
        val feedback = engine.add(rule, lang)
        Perf.mark("action dispatched")
        return feedback ?: if (rule.trigger is Trigger.Now) {
            Lang.t(lang, "Done.", "हो गया।")
        } else {
            Lang.t(lang, "Got it. ${Describe.rule(rule)}", "ठीक है। ${Describe.rule(rule)}")
        }
    }

    /** Anything that runs later, or sends something in your name, gets read back first. */
    private fun needsConfirmation(rule: Rule): Boolean =
        rule.trigger !is Trigger.Now ||
            rule.actions.any { it is Action.SendMessage || it is Action.CancelRule || it.actsOnYourBehalf() }
}
