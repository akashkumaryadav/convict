/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.suggest

import android.content.Context
import android.util.Log
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Describe
import com.skynet.jarvis.rules.RuleJson
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/** What habit learning remembers, as the Memory screen sees it (inspect, delete one, delete all). */
interface HabitStore {
    fun all(): List<LogEntry>
    fun delete(entry: LogEntry)
    fun clear()
}

/**
 * Skynet's own activity log for habit learning: what you asked it to do and when. App-private file,
 * never exported, never leaves the phone; 35 days / 3000 entries at most. Message texts, typed text,
 * payments and taps are never logged (see [learnable]).
 */
class HabitLog(ctx: Context) : HabitStore {
    private val file = File(ctx.filesDir, "habit_log.json")
    private val lock = Any()
    private var entries: MutableList<LogEntry>? = null
    private val listSer = ListSerializer(LogEntry.serializer())

    private fun loaded(): MutableList<LogEntry> {
        entries?.let { return it }
        val list = runCatching { if (file.exists()) RuleJson.decodeFromString(listSer, file.readText()) else emptyList() }
            .onFailure { Log.w("Skynet", "habit log unreadable, starting fresh", it) }
            .getOrDefault(emptyList())
        return list.toMutableList().also { entries = it }
    }

    override fun all(): List<LogEntry> = synchronized(lock) { loaded().toList() }

    /** Forget one entry (Memory screen, FR-18). */
    override fun delete(entry: LogEntry) = synchronized(lock) {
        val list = loaded()
        if (list.remove(entry)) save(list, System.currentTimeMillis())
    }

    /**
     * A command you ran. Chain steps arriving within [MERGE_MS] of each other become one entry
     * ("open YouTube, then volume 8"), so a chain is learned as a whole.
     */
    fun command(actions: List<Action>, step: Boolean, now: Long = System.currentTimeMillis()) {
        val keep = actions.filter(::learnable)
        if (keep.isEmpty() || keep.size != actions.size) return
        synchronized(lock) {
            val list = loaded()
            val last = list.lastOrNull()
            val merged = if (step && last != null && last.kind == LogEntry.KIND_CMD && lastWasStep && now - lastStepAt < MERGE_MS) {
                list.removeAt(list.size - 1)
                last.actions + keep
            } else keep
            lastWasStep = step
            lastStepAt = now
            list += entry(merged, if (step && merged.size > keep.size) last!!.t else now)
            save(list, now)
        }
    }

    fun routine(ruleId: String, name: String, actions: List<Action>, now: Long = System.currentTimeMillis()) = synchronized(lock) {
        lastWasStep = false
        val list = loaded()
        list += LogEntry(now, "routine:$ruleId", LogEntry.KIND_ROUTINE, name, actions, ruleId)
        save(list, now)
    }

    fun event(key: String, now: Long = System.currentTimeMillis()) = synchronized(lock) {
        val list = loaded()
        list += LogEntry(now, key, LogEntry.KIND_CTX)
        save(list, now)
    }

    override fun clear() = synchronized(lock) { entries = mutableListOf(); file.delete(); Unit }

    private var lastWasStep = false
    private var lastStepAt = 0L

    private fun entry(actions: List<Action>, t: Long) = LogEntry(
        t, keyOf(actions), LogEntry.KIND_CMD, actions.joinToString(", then ") { Describe.action(it) }, actions,
    )

    private fun save(list: MutableList<LogEntry>, now: Long) {
        val cutoff = now - KEEP_DAYS * 24 * 3600_000L
        list.removeAll { it.t < cutoff }
        while (list.size > MAX_ENTRIES) list.removeAt(0)
        runCatching { file.writeText(RuleJson.encodeToString(listSer, list)) }
            .onFailure { Log.w("Skynet", "habit log write failed", it) }
    }

    companion object {
        const val KEEP_DAYS = 35
        const val MAX_ENTRIES = 3000
        const val MERGE_MS = 90_000L

        private val LEARNABLE_SYSTEM = setOf(
            "dnd_on", "dnd_off", "flashlight_on", "flashlight_off", "mute", "unmute", "lock", "wifi", "bluetooth",
        )

        fun keyOf(actions: List<Action>): String = RuleJson.encodeToString(ListSerializer(Action.serializer()), actions)

        /** Only things that are sensible to suggest again, and not private content. */
        fun learnable(a: Action): Boolean = when (a) {
            is Action.SystemCmd -> a.command.startsWith("volume_") || a.command in LEARNABLE_SYSTEM
            is Action.OpenApp, is Action.Media, is Action.Volume, is Action.ScreenAct,
            is Action.GestureMode, is Action.Call, is Action.SpendQuery -> true
            else -> false // messages, replies, payments, taps, typing, scrolling, rule edits
        }
    }
}
