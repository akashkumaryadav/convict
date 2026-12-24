/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.rules

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.skynet.jarvis.events.AlarmReceiver
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Exact alarms for time-triggered rules ("every day at 7am"). Survives doze. */
class Scheduler(private val ctx: Context) : Alarms {
    private val am = ctx.getSystemService(AlarmManager::class.java)

    override fun schedule(ruleId: String, t: Trigger.Time) {
        val now = LocalDateTime.now()
        var next = now.withHour(t.hour.coerceIn(0, 23)).withMinute(t.minute.coerceIn(0, 59))
            .withSecond(0).withNano(0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        while (!dayMatches(t.repeat, next.toLocalDate())) next = next.plusDays(1)

        val at = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        // USE_EXACT_ALARM is auto-granted for this kind of app; canScheduleExactAlarms() guards older setups.
        if (am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(ruleId))
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(ruleId))
        }
    }

    override fun cancel(ruleId: String) = am.cancel(pi(ruleId))

    fun dayMatches(repeat: String, date: LocalDate = LocalDate.now()): Boolean {
        val weekend = date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY
        return when (repeat) {
            "weekdays" -> !weekend
            "weekends" -> weekend
            else -> true
        }
    }

    private fun pi(ruleId: String) = PendingIntent.getBroadcast(
        ctx, ruleId.hashCode(),
        Intent(ctx, AlarmReceiver::class.java).putExtra(AlarmReceiver.EXTRA_RULE_ID, ruleId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
}
