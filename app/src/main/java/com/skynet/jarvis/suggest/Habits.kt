/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.suggest

import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Trigger
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

/**
 * One line of Skynet's own activity log (on the phone only): a command you ran, a routine you
 * said, or a context event (arrived home, headphones connected). Habits are learned from these.
 */
@Serializable
data class LogEntry(
    val t: Long,
    /** What identifies "the same command": canonical actions JSON, "routine:<id>" or "ctx:<event>". */
    val key: String,
    val kind: String = KIND_CMD,
    val label: String = "",
    val actions: List<Action> = emptyList(),
    val ruleId: String? = null,
) {
    companion object {
        const val KIND_CMD = "cmd"
        const val KIND_ROUTINE = "routine"
        const val KIND_CTX = "ctx"
    }
}

enum class Pattern { DAILY, WEEKDAYS, WEEKLY, AFTER_EVENT }

/** A learned habit: the same command at a similar time on enough days (or after the same event). */
data class Habit(
    val key: String,
    val kind: String,
    val label: String,
    val actions: List<Action>,
    val ruleId: String?,
    /** Typical minute of the day (0–1439). */
    val minute: Int,
    val days: Int,
    val pattern: Pattern,
    val weekday: DayOfWeek? = null,
    /** For [Pattern.AFTER_EVENT]: the context event key ("ctx:arrived_home"). */
    val event: String? = null,
) {
    fun hhmm(): String = "%d:%02d".format(minute / 60, minute % 60)

    /** Plain-language reason shown on every suggestion. */
    fun explain(): String {
        val what = if (kind == LogEntry.KIND_ROUTINE) "say \"$label\"" else "do this"
        return when (pattern) {
            Pattern.WEEKDAYS -> "Because you usually $what on weekdays around ${hhmm()}"
            Pattern.DAILY -> "Because you usually $what around ${hhmm()} ($days of the last 7 days)"
            Pattern.WEEKLY -> "Because you usually $what around ${hhmm()} on " +
                weekday!!.getDisplayName(TextStyle.FULL, Locale.ENGLISH) + "s"
            Pattern.AFTER_EVENT -> "Because you often $what " + when (event) {
                Events.ARRIVED_HOME -> "after getting home"
                Events.LEFT_HOME -> "when you leave home"
                Events.HEADPHONES -> "when you connect headphones"
                Events.CAR -> "when you get in the car"
                else -> "at times like this"
            }
        }
    }

    fun appliesOn(date: LocalDate): Boolean = when (pattern) {
        Pattern.DAILY, Pattern.AFTER_EVENT -> true
        Pattern.WEEKDAYS -> date.dayOfWeek != DayOfWeek.SATURDAY && date.dayOfWeek != DayOfWeek.SUNDAY
        Pattern.WEEKLY -> date.dayOfWeek == weekday
    }

    /** A time-triggered rule that would do this automatically, if the pattern maps to one. */
    fun asTimeTrigger(): Trigger.Time? = when (pattern) {
        Pattern.DAILY -> Trigger.Time(minute / 60, minute % 60, "daily")
        Pattern.WEEKDAYS -> Trigger.Time(minute / 60, minute % 60, "weekdays")
        Pattern.WEEKLY, Pattern.AFTER_EVENT -> null // Trigger.Time has no single-weekday repeat
    }
}

/** Context event keys logged as [LogEntry.KIND_CTX]. */
object Events {
    const val ARRIVED_HOME = "ctx:arrived_home"
    const val LEFT_HOME = "ctx:left_home"
    const val HEADPHONES = "ctx:headphones"
    const val CAR = "ctx:car"
}

/** Pure habit detection over the activity log — unit-tested with synthetic logs (HabitDetectorTest). */
object HabitDetector {
    const val WINDOW_MIN = 45
    const val MIN_DAYS = 3          // of the last 7
    const val LOOKBACK_DAYS = 7L
    const val WEEKS = 4L
    const val AFTER_EVENT_MIN = 20

    private fun minuteOf(t: Long, zone: ZoneId): Int = Instant.ofEpochMilli(t).atZone(zone).let { it.hour * 60 + it.minute }
    private fun dateOf(t: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()

    /** Minutes between two times of day, the short way round midnight. */
    fun minuteDiff(a: Int, b: Int): Int = abs(a - b).let { minOf(it, 1440 - it) }

    private data class Point(val date: LocalDate, val minute: Int)

    /** Best ±[WINDOW_MIN] cluster: one point per day (closest to the centre), as (centre, points). */
    private fun cluster(points: List<Point>): List<Point> {
        var best: List<Point> = emptyList()
        for (c in points) {
            val perDay = points.filter { minuteDiff(it.minute, c.minute) <= WINDOW_MIN }
                .groupBy { it.date }
                .map { (_, ps) -> ps.minBy { minuteDiff(it.minute, c.minute) } }
            if (perDay.size > best.size) best = perDay
        }
        return best
    }

    /** Median minute of day, robust around midnight (values unwrapped relative to the first). */
    private fun typicalMinute(ps: List<Point>): Int {
        val ref = ps.first().minute
        val unwrapped = ps.map { p -> var m = p.minute; if (m - ref > 720) m -= 1440; if (ref - m > 720) m += 1440; m }.sorted()
        return Math.floorMod(unwrapped[(unwrapped.size - 1) / 2], 1440)
    }

    /**
     * Daily habits: the same command within ±45 min on ≥3 of the last 7 days (today excluded, so a
     * habit can be suggested ahead of time today). Weekly habits: the same weekday on ≥2 of the last
     * 4 weeks for routines, ≥3 for commands.
     */
    fun detect(entries: List<LogEntry>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<Habit> {
        val today = dateOf(now, zone)
        val acts = entries.filter { it.kind != LogEntry.KIND_CTX }
        val out = ArrayList<Habit>()
        for ((key, group) in acts.groupBy { it.key }) {
            val latest = group.maxBy { it.t }
            fun habit(ps: List<Point>, pattern: Pattern, weekday: DayOfWeek? = null) = Habit(
                key, latest.kind, latest.label, latest.actions, latest.ruleId, typicalMinute(ps), ps.size, pattern, weekday,
            )
            val week = group.map { Point(dateOf(it.t, zone), minuteOf(it.t, zone)) }
                .filter { it.date.isBefore(today) && !it.date.isBefore(today.minusDays(LOOKBACK_DAYS)) }
            val daily = cluster(week)
            if (daily.size >= MIN_DAYS) {
                val weekdaysOnly = daily.all { it.date.dayOfWeek != DayOfWeek.SATURDAY && it.date.dayOfWeek != DayOfWeek.SUNDAY }
                out += habit(daily, if (weekdaysOnly) Pattern.WEEKDAYS else Pattern.DAILY)
                continue
            }
            val month = group.map { Point(dateOf(it.t, zone), minuteOf(it.t, zone)) }
                .filter { it.date.isBefore(today) && !it.date.isBefore(today.minusWeeks(WEEKS)) }
            val need = if (latest.kind == LogEntry.KIND_ROUTINE) 2 else 3
            month.groupBy { it.date.dayOfWeek }.forEach { (dow, ps) ->
                val c = cluster(ps)
                if (c.size >= need) out += habit(c, Pattern.WEEKLY, dow)
            }
        }
        return out
    }

    /**
     * Commands you ran within [AFTER_EVENT_MIN] minutes after [event] on ≥2 separate occasions in the
     * last 14 days — "after getting home you usually turn on the Wi-Fi panel". Best first.
     */
    fun afterEvent(entries: List<LogEntry>, event: String, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<Habit> {
        val since = now - 14L * 24 * 3600_000
        val events = entries.filter { it.kind == LogEntry.KIND_CTX && it.key == event && it.t in since until now }.map { it.t }
        if (events.size < 2) return emptyList()
        val acts = entries.filter { it.kind != LogEntry.KIND_CTX && it.t >= since }
        val hits = HashMap<String, MutableSet<Long>>()
        val sample = HashMap<String, LogEntry>()
        for (e in events) for (a in acts) {
            if (a.t >= e && a.t - e <= AFTER_EVENT_MIN * 60_000L) {
                hits.getOrPut(a.key) { mutableSetOf() } += e
                sample[a.key] = a
            }
        }
        return hits.filter { it.value.size >= 2 }.entries.sortedByDescending { it.value.size }.map { (k, evs) ->
            val s = sample.getValue(k)
            Habit(k, s.kind, s.label, s.actions, s.ruleId, minuteOf(now, zone), evs.size, Pattern.AFTER_EVENT, event = event)
        }
    }

    /** Did [habit] already happen today near its usual time? Then there's nothing to suggest. */
    fun doneToday(habit: Habit, entries: List<LogEntry>, now: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        val today = dateOf(now, zone)
        return entries.any {
            it.key == habit.key && dateOf(it.t, zone) == today && minuteDiff(minuteOf(it.t, zone), habit.minute) <= WINDOW_MIN * 2
        }
    }

    /**
     * Is it time to suggest [habit]? From [leadMin] minutes before its usual time until [lagMin]
     * after, on a day the pattern applies.
     */
    fun isDue(habit: Habit, now: Long, zone: ZoneId = ZoneId.systemDefault(), leadMin: Int = 30, lagMin: Int = 15): Boolean {
        if (habit.pattern == Pattern.AFTER_EVENT) return false
        if (!habit.appliesOn(dateOf(now, zone))) return false
        val m = minuteOf(now, zone)
        val delta = Math.floorMod(m - habit.minute + 720, 1440) - 720 // signed, -720..719
        return delta in -leadMin..lagMin
    }

    /** Next moment (epoch ms) at which [habit] becomes due ([leadMin] before its time), within 8 days. */
    fun nextDue(habit: Habit, now: Long, zone: ZoneId = ZoneId.systemDefault(), leadMin: Int = 30): Long? {
        if (habit.pattern == Pattern.AFTER_EVENT) return null
        val start = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        for (d in 0..8L) {
            val date = start.plusDays(d)
            if (!habit.appliesOn(date)) continue
            val at = date.atStartOfDay(zone).plusMinutes((habit.minute - leadMin).toLong()).toInstant().toEpochMilli()
            if (at > now) return at
        }
        return null
    }
}
