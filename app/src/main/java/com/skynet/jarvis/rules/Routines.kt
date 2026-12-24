/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.rules

import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Spoken-trigger routines: "movie night" → open YouTube, volume 8, Do Not Disturb on.
 * [match] is checked first for every command (CommandRouter.handle), so a routine phrase wins over the
 * normal grammar; the steps then run through the exec.Coordinator like any command. Phrase routines
 * are cached in memory from the rule store (no DB read per utterance); matching itself is pure
 * ([RoutinePhrases]).
 */
object Routines {
    @Volatile private var cache: List<Rule> = emptyList()

    /** Called when a routine ran (suggestions learn "you usually say movie night on Fridays"). */
    @Volatile var onRoutineRan: ((Rule) -> Unit)? = null

    fun bind(store: RuleStore, scope: CoroutineScope) {
        scope.launch { store.observe().collect { all -> cache = all.filter { it.trigger is Trigger.Phrase } } }
    }

    /** The enabled routine this utterance triggers, or null (then the normal command path runs). */
    fun match(utterance: String): Rule? {
        val c = cache
        if (c.isEmpty() || utterance.isBlank()) return null
        return RoutinePhrases.best(utterance, c)
    }

    /** Display name: the first phrase. */
    fun name(rule: Rule): String = (rule.trigger as? Trigger.Phrase)?.phrases?.firstOrNull() ?: Describe.rule(rule)

    /** Audit + habit learning for a routine that is about to run. */
    fun noteRan(rule: Rule) {
        Audit.record(Category.OTHER, "Ran routine \"${name(rule)}\"",
            rule.actions.joinToString(", ") { Describe.action(it) }.take(160), dedupeMs = 0)
        runCatching { onRoutineRan?.invoke(rule) }
    }
}
