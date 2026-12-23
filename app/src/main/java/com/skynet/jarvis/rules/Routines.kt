/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.rules

import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.brain.SessionContext
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Lang
import com.skynet.jarvis.core.Replies
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Spoken-trigger routines at run time: "movie night" → open YouTube, volume 8, Do Not Disturb on.
 * [handle] is called once, first thing, for every command (CommandRouter.handle), so a routine phrase
 * wins over the normal grammar. Phrase routines are cached in memory from the rule store (no DB read
 * per utterance); matching itself is pure ([RoutinePhrases]).
 */
object Routines {
    @Volatile private var cache: List<Rule> = emptyList()
    @Volatile private var engine: RuleEngine? = null

    /** Called when a routine ran (suggestions learn "you usually say movie night on Fridays"). */
    @Volatile var onRoutineRan: ((Rule) -> Unit)? = null

    fun bind(store: RuleStore, engine: RuleEngine, scope: CoroutineScope) {
        this.engine = engine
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

    /**
     * Runs the routine the utterance names; null when it names none.
     * @param ask speaks a question and returns the answer (voice) or auto-confirms (typed UI).
     */
    suspend fun handle(utterance: String, session: SessionContext? = null, ask: suspend (String) -> String?): String? {
        val rule = match(utterance) ?: return null
        DebugLog.log("BRAIN", "\"$utterance\" → routine \"${name(rule)}\" (${rule.actions.size} steps)")
        return run(rule, Lang.detect(utterance), session, ask)
    }

    /** Runs a routine's steps in order; sensitive steps (messages, calls, payments…) are read back first. */
    suspend fun run(rule: Rule, lang: String, session: SessionContext? = null, ask: suspend (String) -> String?): String {
        val e = engine ?: return Lang.t(lang, "Skynet is still starting up.", "Skynet अभी शुरू हो रहा है।")
        if (needsConfirmation(rule.actions)) {
            val answer = ask(Replies.p.confirm(lang, Describe.rule(rule)))
            if (!Lang.isYes(answer)) return Replies.p.cancelled(lang)
        }
        noteRan(rule)
        return runSteps(e, rule.actions, lang, session, log = false)
    }

    /**
     * Step by step: each waits until it took effect; the first failed step (e.g. StepFailed: contact not
     * found) stops the chain and says which one. Shared by routines and accepted suggestions.
     */
    suspend fun runSteps(
        e: RuleEngine, actions: List<Action>, lang: String, session: SessionContext? = null, log: Boolean = true,
    ): String {
        val spoken = LinkedHashSet<String>()
        for ((i, a) in actions.withIndex()) {
            val r = e.runStep(a, lang, settle = i < actions.size - 1, log = log)
            DebugLog.log("RULE", "routine step ${i + 1}/${actions.size} ${Describe.action(a)} → ${if (r.ok) "ok" else "failed"}")
            if (!r.ok) {
                val why = r.spoken?.let { " $it" } ?: ""
                val prefix = spoken.joinToString(" ").let { if (it.isBlank()) "" else "$it " }
                return prefix + Lang.t(lang,
                    "Step ${i + 1}, ${Describe.action(a)}, didn't work.$why I stopped there.",
                    "कदम ${i + 1} (${Describe.action(a)}) नहीं हो पाया।$why वहीं रुक गया।")
            }
            session?.observe(a)
            r.spoken?.let(spoken::add)
        }
        return spoken.joinToString(" ").ifBlank { Replies.p.ack(actions, lang) }
    }

    /** Audit + habit learning for a routine that is about to run (voice path runs it via CommandRouter). */
    fun noteRan(rule: Rule) {
        Audit.record(Category.OTHER, "Ran routine \"${name(rule)}\"",
            rule.actions.joinToString(", ") { Describe.action(it) }.take(160), dedupeMs = 0)
        runCatching { onRoutineRan?.invoke(rule) }
    }

    /** Engine for UI callers (Rules → Test run, suggestion cards). */
    fun engine(): RuleEngine? = engine

    fun needsConfirmation(actions: List<Action>): Boolean = actions.any(::sensitive)

    fun sensitive(a: Action): Boolean =
        a is Action.SendMessage || a is Action.Call || a is Action.Pay || a is Action.Reply ||
            a is Action.CancelRule || a.actsOnYourBehalf()
}
