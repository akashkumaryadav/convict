/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.suggest

import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.Trigger
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId

/**
 * A proactive suggestion card / notification. Everything needed to act on it is inside, so a
 * notification button still works after the process restarted.
 */
@Serializable
data class Suggestion(
    val id: String,
    val title: String,
    /** Why — always shown ("Because you usually do this on weekdays around 9:00"). */
    val detail: String,
    /** What "Do it" runs, in order. */
    val actions: List<Action> = emptyList(),
    /** "Make it a routine": saved as a time-triggered rule with [actions]. */
    val routine: Trigger.Time? = null,
    /** Saved alongside "Do it" (e.g. Do Not Disturb off again when the meeting ends). */
    val followUp: Rule? = null,
    /** "Never suggest this" blocks this key for good. */
    val neverKey: String = id,
    val source: String = SOURCE_HABIT,
    /** Worth a (rate-limited, quiet) notification, not just a card. */
    val timeSensitive: Boolean = false,
    val createdAt: Long = 0,
    val expiresAt: Long = Long.MAX_VALUE,
) {
    companion object {
        const val SOURCE_HABIT = "habit"
        const val SOURCE_ROUTINE = "routine"
        const val SOURCE_CONTEXT = "context"
        const val SOURCE_CALENDAR = "calendar"
    }
}

/** Pure limits for proactive notifications — unit-tested in SuggestionPolicyTest. */
object SuggestionPolicy {
    const val MAX_PER_DAY = 3
    const val DEFAULT_QUIET_START = 23 * 60
    const val DEFAULT_QUIET_END = 7 * 60

    /** Quiet hours [start, end) in minutes of the day; may wrap midnight. start == end → never quiet. */
    fun inQuietHours(minuteOfDay: Int, start: Int, end: Int): Boolean = when {
        start == end -> false
        start < end -> minuteOfDay in start until end
        else -> minuteOfDay >= start || minuteOfDay < end
    }

    /** Notifications already sent today (local date of [now]). */
    fun sentToday(sent: List<Long>, now: Long, zone: ZoneId = ZoneId.systemDefault()): Int {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return sent.count { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() == today }
    }

    /**
     * May a proactive notification go out now? Not in quiet hours, at most [max] a day, not for a key
     * you blocked, and at most once a day per suggestion id ([notifiedIds]: id → last time).
     */
    fun canNotify(
        s: Suggestion, now: Long, sent: List<Long>, never: Set<String>, notifiedIds: Map<String, Long>,
        quietStart: Int = DEFAULT_QUIET_START, quietEnd: Int = DEFAULT_QUIET_END, max: Int = MAX_PER_DAY,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (!s.timeSensitive || s.neverKey in never || now >= s.expiresAt) return false
        val local = Instant.ofEpochMilli(now).atZone(zone)
        if (inQuietHours(local.hour * 60 + local.minute, quietStart, quietEnd)) return false
        if (sentToday(sent, now, zone) >= max) return false
        val last = notifiedIds[s.id]
        if (last != null && Instant.ofEpochMilli(last).atZone(zone).toLocalDate() == local.toLocalDate()) return false
        return true
    }

    /** May the card show in the app? Blocked keys and "Not now" (snoozed until a time) hide it. */
    fun canShow(s: Suggestion, now: Long, never: Set<String>, snoozedUntil: Map<String, Long>): Boolean =
        s.neverKey !in never && now < s.expiresAt && (snoozedUntil[s.id] ?: 0L) <= now
}
