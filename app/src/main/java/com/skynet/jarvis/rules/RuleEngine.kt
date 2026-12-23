/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.rules

import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.actions.ActionContext
import com.skynet.jarvis.actions.ActionExecutor
import com.skynet.jarvis.core.Event
import com.skynet.jarvis.core.Prefs
import com.skynet.jarvis.events.MessagingApps
import com.skynet.jarvis.events.Places
import com.skynet.jarvis.finance.Ledger
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.ZoneId

/**
 * Deterministic trigger → action engine. The LLM only *writes* rules; this runs them,
 * so automations are instant, reliable and don't need the model loaded.
 */
class RuleEngine(
    private val store: RuleStore,
    private val executor: ActionExecutor,
    private val scheduler: Scheduler,
    private val places: Places,
    private val ledger: Ledger,
    private val prefs: Prefs,
) {
    /**
     * Told about every command you ran yourself ("now" rules and chain steps) — the suggestion engine
     * learns habits from it, on the phone. Never called for automations firing on their own.
     */
    @Volatile var onExecuted: ((actions: List<Action>, chainStep: Boolean) -> Unit)? = null

    /** Save (or immediately run, for trigger=Now) a rule. Returns spoken feedback, if any. */
    suspend fun add(rule: Rule, lang: String): String? {
        val r = normalize(rule)
        if (r.trigger is Trigger.Now) {
            runCatching { onExecuted?.invoke(r.actions, false) }
            return executor.runAll(r.actions, ActionContext(lang = lang))
        }
        store.save(r)
        when (val t = r.trigger) {
            is Trigger.Time -> scheduler.schedule(r.id, t)
            is Trigger.PlaceEnter -> places.registerAll()
            else -> Unit
        }
        return null
    }

    /** One step of a chained "now" command; see [ActionExecutor.runStep]. */
    suspend fun runStep(a: Action, lang: String, settle: Boolean, log: Boolean = true): ActionExecutor.StepResult =
        executor.runStep(a, ActionContext(lang = lang), settle).also { if (log && it.ok) runCatching { onExecuted?.invoke(listOf(a), true) } }

    private fun normalize(rule: Rule): Rule {
        val zone = ZoneId.systemDefault()
        val endOf = { d: LocalDate -> d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1 }
        val expires = rule.expiresAt ?: when (rule.validFor?.lowercase()) {
            "today" -> endOf(LocalDate.now())
            "tomorrow" -> endOf(LocalDate.now().plusDays(1))
            "week" -> endOf(LocalDate.now().plusDays(7))
            else -> null
        }
        // Repeating schedules and spend alerts are never one-shot, whatever the LLM said.
        val once = when (val t = rule.trigger) {
            is Trigger.Time -> t.repeat == "once"
            is Trigger.Spend, is Trigger.Phrase -> false
            else -> rule.once
        }
        return rule.copy(expiresAt = expires, once = once)
    }

    suspend fun onEvent(event: Event) {
        val now = System.currentTimeMillis()
        for (rule in store.all()) {
            if (rule.expiresAt != null && now > rule.expiresAt) {
                store.delete(rule.id)
                continue
            }
            if (!rule.enabled) continue
            val ctx = match(rule, event) ?: continue
            DebugLog.log("RULE", "fired: ${Describe.rule(rule)}")

            // Delete first so a slow action can't let the same once-rule fire twice.
            if (rule.once) store.delete(rule.id)
            if (event is Event.CallEnded) delay(2500) // let the dialer settle before calling again

            executor.runAll(rule.actions, ctx)?.let { executor.speak(it) }

            val t = rule.trigger
            if (!rule.once && t is Trigger.Time) scheduler.schedule(rule.id, t)
        }
    }

    private suspend fun match(rule: Rule, e: Event): ActionContext? {
        val t = rule.trigger
        return when {
            t is Trigger.Message && e is Event.NotificationPosted -> {
                if (!MessagingApps.matches(t.app, e.pkg)) return null
                if (t.from != null && !executor.memory.matchesSender(t.from, e.title)) return null
                if (t.contains != null && !e.text.contains(t.contains, ignoreCase = true)) return null
                ActionContext(notificationKey = e.key, sender = e.title, incomingText = e.text)
            }
            t is Trigger.CallEnded && e is Event.CallEnded -> ActionContext()
            t is Trigger.Time && e is Event.TimeFired && e.ruleId == rule.id -> {
                if (!scheduler.dayMatches(t.repeat)) {
                    scheduler.schedule(rule.id, t) // e.g. weekday rule woke on Saturday
                    null
                } else ActionContext()
            }
            t is Trigger.PlaceEnter && e is Event.PlaceEntered &&
                e.place.equals(t.place, ignoreCase = true) -> ActionContext()
            t is Trigger.Spend && e is Event.TransactionRecorded && e.txn.isDebit -> {
                val spent = ledger.spent(t.period, t.category)
                val periodKey = ledger.periodKey(t.period)
                if (spent >= t.over && prefs.once("spend_${rule.id}_$periodKey")) {
                    ActionContext(spent = spent)
                } else null
            }
            else -> null
        }
    }
}
