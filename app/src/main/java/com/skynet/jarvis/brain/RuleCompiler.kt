/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import android.util.Log
import com.skynet.jarvis.core.Memory
import com.skynet.jarvis.events.Places
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.RuleJson
import com.skynet.jarvis.rules.Trigger

/** Natural language → [Rule] using the on-device LLM. */
class RuleCompiler(
    private val llm: LlmBrain,
    private val memory: Memory,
    private val places: Places,
) {
    val available get() = llm.available
    /** FR-12: the model's state, for the router's "why the AI couldn't help" reply. */
    val status: ModelStatus get() = llm.status

    /** Raw model output, parsed rule, and LLM timings. */
    data class Compiled(val raw: String?, val rule: Rule?, val stats: LlmBrain.JsonResult?)

    suspend fun compile(utterance: String): Rule? = compileDetailed(utterance).rule

    /** Returns the model's raw output too — shown in Debug → Command lab. */
    suspend fun compileRaw(utterance: String): Pair<String?, Rule?> =
        compileDetailed(utterance).let { it.raw to it.rule }

    /** @param context conversation context line ([SessionContext.promptHint]) for follow-up turns. */
    suspend fun compileDetailed(utterance: String, context: String? = null): Compiled {
        // FR-12: a load already in progress gets a few seconds; after that the reply says "still loading".
        if (!llm.status.awaitSettled(ModelStatus.LOAD_WAIT_MS)) return Compiled(null, null, null)
        val dynamic = Prompts.compileDynamic(utterance, memory.summary(), places.names().ifEmpty { "(none)" }, context = context)
        var res = llm.generateJson(dynamic) ?: return Compiled(null, null, null)
        var rule = res.raw?.let { parse(it) }?.let { fixTrigger(utterance, it) }
        // A cloned (prefix-cached) session that produced garbage: don't trust cloning again.
        if (rule == null && res.prefixCached) {
            llm.disablePrefixCache()
            res = llm.generateJson(dynamic) ?: return Compiled(null, null, null)
            rule = res.raw?.let { parse(it) }?.let { fixTrigger(utterance, it) }
        }
        Log.d("Skynet", "LLM rule: ${res.raw}")
        llm.status.compiled(timedOut = res.timedOut, planned = rule != null, raw = res.raw)
        return Compiled(res.raw, rule, res)
    }

    companion object {
        /** Extracts the first complete {...} object — small models sometimes add chatter or ```json fences. */
        fun parse(raw: String): Rule? {
            val json = JsonExtract.bestEffort(raw) ?: return null
            return runCatching { RuleJson.decodeFromString<Rule>(json) }
                .onFailure { Log.w("Skynet", "unparseable rule: $raw", it) }
                .getOrNull()
                ?.takeIf { it.actions.isNotEmpty() }
        }

        /**
         * Guard against the classic small-model mistake: "message Vishwa hi" compiled as
         * "WHEN Vishwa messages → reply hi". With no conditional word in the command, a message
         * trigger is wrong — it becomes "send to Vishwa now". (Still read back for confirmation.)
         */
        fun fixTrigger(utterance: String, rule: Rule): Rule {
            val t = rule.trigger as? Trigger.Message ?: return rule
            if (Prompts.conditionalCue.containsMatchIn(utterance)) return rule
            val to = t.from ?: return rule
            val actions = rule.actions.map { a ->
                if (a is Action.Reply && a.text != null) Action.SendMessage(listOf(to), a.text) else a
            }
            if (actions.any { it is Action.Reply }) return rule // instruction-only replies: can't convert safely
            return rule.copy(description = "", trigger = Trigger.Now, actions = actions, once = true, validFor = null)
        }
    }
}
