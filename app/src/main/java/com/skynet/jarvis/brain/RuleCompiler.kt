/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import android.util.Log
import com.skynet.jarvis.core.Memory
import com.skynet.jarvis.events.Places
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.RuleJson

/** Natural language → [Rule] using the on-device LLM. */
class RuleCompiler(
    private val llm: LlmBrain,
    private val memory: Memory,
    private val places: Places,
) {
    val available get() = llm.available

    suspend fun compile(utterance: String): Rule? = compileRaw(utterance).second

    /** Returns the model's raw output too — shown in Debug → Command lab. */
    suspend fun compileRaw(utterance: String): Pair<String?, Rule?> {
        val prompt = Prompts.compile(utterance, memory.summary(), places.names().ifEmpty { "(none)" })
        val raw = llm.generate(prompt) ?: return null to null
        Log.d("Skynet", "LLM rule: $raw")
        return raw to parse(raw)
    }

    companion object {
        /** Extracts the first {...} block — small models sometimes add chatter or ```json fences. */
        fun parse(raw: String): Rule? {
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return runCatching { RuleJson.decodeFromString<Rule>(raw.substring(start, end + 1)) }
                .onFailure { Log.w("Skynet", "unparseable rule: $raw", it) }
                .getOrNull()
                ?.takeIf { it.actions.isNotEmpty() }
        }
    }
}
