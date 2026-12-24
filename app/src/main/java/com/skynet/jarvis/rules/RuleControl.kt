/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.rules

import kotlinx.coroutines.flow.Flow

/** Port: exact alarms for time rules (the Android [Scheduler]; a fake in tests). */
interface Alarms {
    fun schedule(ruleId: String, t: Trigger.Time)
    fun cancel(ruleId: String)
}

/**
 * Pause, resume and delete routines and automations (FR-23), and the one answer to "may this rule
 * fire now?" that the RuleEngine, the scheduler and boot rescheduling all ask. Paused = `enabled=false`:
 * kept, shown, never matched (see [RoutinePhrases.best]), never fired, no alarm set.
 */
class RuleControl(
    private val store: RuleStore,
    private val alarms: Alarms,
    /** Access-log line for each change. */
    private val note: (String) -> Unit = {},
) {
    enum class Firing { ACTIVE, PAUSED, EXPIRED }

    fun observe(): Flow<List<Rule>> = store.observe()
    suspend fun all(): List<Rule> = store.all()

    suspend fun setEnabled(rule: Rule, on: Boolean): Rule {
        val r = (store.get(rule.id) ?: rule).copy(enabled = on)
        store.save(r)
        (r.trigger as? Trigger.Time)?.let { if (on) alarms.schedule(r.id, it) else alarms.cancel(r.id) }
        note("${if (on) "Resumed" else "Paused"} ${kind(r)} \"${name(r)}\"")
        return r
    }

    suspend fun delete(rule: Rule) {
        store.delete(rule.id)
        alarms.cancel(rule.id)
        note("Deleted ${kind(rule)} \"${name(rule)}\"")
    }

    /** After boot or turning Skynet back on: alarms for active time rules only. */
    suspend fun rescheduleAll() {
        for (r in store.all()) {
            val t = r.trigger as? Trigger.Time ?: continue
            if (firing(r, System.currentTimeMillis()) == Firing.ACTIVE) alarms.schedule(r.id, t) else alarms.cancel(r.id)
        }
    }

    companion object {
        fun firing(rule: Rule, now: Long): Firing = when {
            rule.expiresAt != null && now > rule.expiresAt -> Firing.EXPIRED
            !rule.enabled -> Firing.PAUSED
            else -> Firing.ACTIVE
        }

        fun kind(r: Rule) = if (r.trigger is Trigger.Phrase) "routine" else "automation"

        /** Short display name: a routine's first phrase, else the description. */
        fun name(r: Rule): String = (r.trigger as? Trigger.Phrase)?.phrases?.firstOrNull() ?: Describe.rule(r).take(60)
    }
}
