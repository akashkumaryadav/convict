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
import com.skynet.jarvis.exec.Coordinator
import com.skynet.jarvis.exec.Request
import com.skynet.jarvis.exec.RuleSaver
import com.skynet.jarvis.exec.Source
import com.skynet.jarvis.finance.Ledger
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.ZoneId

/**
 * Deterministic trigger → action engine. The LLM only *writes* rules; this saves them and, when a
 * trigger fires, hands the actions to the exec.Coordinator — the same checks, approvals, card and
 * receipt as a voice command (FR-24) — so automations are instant, reliable and don't need the model.
 */
class RuleEngine(
    private val store: RuleStore,
    private val executor: ActionExecutor,
    private val scheduler: Scheduler,
    private val places: Places,
    private val ledger: Ledger,
    private val prefs: Prefs,
    private val coordinator: () -> Coordinator,
) : RuleSaver {
    /** Saves a rule that runs later ("now" rules go straight to the Coordinator). */
    override suspend fun save(rule: Rule) {
        val r = normalize(rule)
        require(r.trigger !is Trigger.Now) { "a \"now\" rule is run, not saved" }
        store.save(r)
        when (val t = r.trigger) {
            is Trigger.Time -> scheduler.schedule(r.id, t)
            is Trigger.PlaceEnter -> places.registerAll()
            else -> Unit
        }
    }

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
            when (RuleControl.firing(rule, now)) {
                RuleControl.Firing.EXPIRED -> { store.delete(rule.id); continue }
                RuleControl.Firing.PAUSED -> continue
                RuleControl.Firing.ACTIVE -> Unit
            }
            val ctx = match(rule, event) ?: continue
            DebugLog.log("RULE", "fired: ${Describe.rule(rule)}")

            // Delete first so a slow action can't let the same once-rule fire twice.
            if (rule.once) store.delete(rule.id)
            if (event is Event.CallEnded) delay(2500) // let the dialer settle before calling again

            // An automation is nobody's voice turn: anything outbound waits for the card / notification.
            coordinator().submit(Request(
                source = Source.RULE, rule = Rule(actions = rule.actions), lang = ctx.lang,
                id = "rule:${rule.id}:${eventKey(event)}", title = Describe.rule(rule), context = ctx,
            )) { r -> r.spoken?.let(executor::speak) }

            val t = rule.trigger
            if (!rule.once && t is Trigger.Time) scheduler.schedule(rule.id, t)
        }
    }

    /**
     * The same event delivered twice within a minute (a re-posted notification, a retried alarm) fires
     * a rule once; the same message again later is a new event.
     */
    private fun eventKey(e: Event): String {
        val minute = System.currentTimeMillis() / 60_000
        return when (e) {
            is Event.NotificationPosted -> "n:${e.key}:${e.text.hashCode()}:$minute"
            else -> "${e::class.simpleName}:${e.hashCode()}:$minute"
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
