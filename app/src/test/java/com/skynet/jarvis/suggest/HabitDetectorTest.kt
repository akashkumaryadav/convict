/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.suggest

import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class HabitDetectorTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val yt = listOf(Action.OpenApp("YouTube"))
    private val ytKey = "yt"

    private fun at(date: LocalDate, h: Int, m: Int) = date.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private fun cmd(date: LocalDate, h: Int, m: Int, key: String = ytKey, actions: List<Action> = yt) =
        LogEntry(at(date, h, m), key, LogEntry.KIND_CMD, "open YouTube", actions)

    // Wednesday 2026-12-23
    private val today = LocalDate.of(2026, 12, 23)
    private val now = at(today, 8, 0)

    @Test fun threeOfSevenDaysIsAHabit() {
        val log = listOf(cmd(today.minusDays(1), 21, 10), cmd(today.minusDays(3), 20, 50), cmd(today.minusDays(6), 21, 30))
        val h = HabitDetector.detect(log, now, zone).single()
        assertEquals(3, h.days)
        assertEquals(21 * 60 + 10, h.minute)
        assertEquals(Pattern.DAILY, h.pattern)
        assertTrue(h.explain(), h.explain().contains("around 21:10"))
        assertEquals(Trigger.Time(21, 10, "daily"), h.asTimeTrigger())
    }

    @Test fun twoDaysIsNot() {
        val log = listOf(cmd(today.minusDays(1), 21, 0), cmd(today.minusDays(2), 21, 0))
        assertTrue(HabitDetector.detect(log, now, zone).isEmpty())
    }

    @Test fun timesTooFarApartAreNot() {
        // 09:00, 11:00, 13:00 — never three within ±45 min.
        val log = listOf(cmd(today.minusDays(1), 9, 0), cmd(today.minusDays(2), 11, 0), cmd(today.minusDays(3), 13, 0))
        assertTrue(HabitDetector.detect(log, now, zone).isEmpty())
    }

    @Test fun manyTimesOneDayCountsOnce() {
        val d = today.minusDays(1)
        val log = listOf(cmd(d, 21, 0), cmd(d, 21, 5), cmd(d, 21, 10), cmd(today.minusDays(2), 21, 0))
        assertTrue(HabitDetector.detect(log, now, zone).isEmpty())
    }

    @Test fun olderThanAWeekIgnored() {
        val log = listOf(cmd(today.minusDays(8), 21, 0), cmd(today.minusDays(9), 21, 0), cmd(today.minusDays(1), 21, 0))
        assertTrue(HabitDetector.detect(log, now, zone).none { it.pattern != Pattern.WEEKLY })
    }

    @Test fun weekdaysPattern() {
        // Mon 21, Tue 22, Fri 18 Dec at ~9:00 — all weekdays.
        val log = listOf(cmd(LocalDate.of(2026, 12, 21), 9, 0), cmd(LocalDate.of(2026, 12, 22), 9, 10), cmd(LocalDate.of(2026, 12, 18), 8, 50))
        val h = HabitDetector.detect(log, now, zone).single()
        assertEquals(Pattern.WEEKDAYS, h.pattern)
        assertEquals("Because you usually do this on weekdays around 9:00", h.explain())
        assertEquals(Trigger.Time(9, 0, "weekdays"), h.asTimeTrigger())
        assertFalse(h.appliesOn(LocalDate.of(2026, 12, 26))) // Saturday
    }

    @Test fun aroundMidnight() {
        val log = listOf(cmd(today.minusDays(1), 23, 50), cmd(today.minusDays(2), 0, 10), cmd(today.minusDays(4), 23, 40))
        val h = HabitDetector.detect(log, now, zone).single()
        assertTrue(HabitDetector.minuteDiff(h.minute, 23 * 60 + 55) <= 20)
    }

    @Test fun weeklyRoutineNudge() {
        // Movie night on the last two Fridays (11 & 18 Dec) around 21:00.
        fun movie(d: LocalDate, h: Int, m: Int) = LogEntry(at(d, h, m), "routine:r1", LogEntry.KIND_ROUTINE, "movie night", yt, "r1")
        val log = listOf(movie(LocalDate.of(2026, 12, 11), 21, 0), movie(LocalDate.of(2026, 12, 18), 21, 20))
        val h = HabitDetector.detect(log, now, zone).single()
        assertEquals(Pattern.WEEKLY, h.pattern)
        assertEquals(DayOfWeek.FRIDAY, h.weekday)
        assertEquals("Because you usually say \"movie night\" around 21:00 on Fridays", h.explain())
        assertNull(h.asTimeTrigger())
        // Due on Friday 25 Dec at 20:45, not on Thursday.
        assertTrue(HabitDetector.isDue(h, at(LocalDate.of(2026, 12, 25), 20, 45), zone))
        assertFalse(HabitDetector.isDue(h, at(LocalDate.of(2026, 12, 24), 20, 45), zone))
    }

    @Test fun dueWindowAndNextDue() {
        val log = listOf(cmd(today.minusDays(1), 21, 0), cmd(today.minusDays(2), 21, 0), cmd(today.minusDays(3), 21, 0))
        val h = HabitDetector.detect(log, now, zone).single()
        assertFalse(HabitDetector.isDue(h, at(today, 20, 0), zone))
        assertTrue(HabitDetector.isDue(h, at(today, 20, 40), zone))
        assertTrue(HabitDetector.isDue(h, at(today, 21, 10), zone))
        assertFalse(HabitDetector.isDue(h, at(today, 21, 30), zone))
        assertEquals(at(today, 20, 30), HabitDetector.nextDue(h, now, zone))
        assertEquals(at(today.plusDays(1), 20, 30), HabitDetector.nextDue(h, at(today, 22, 0), zone))
    }

    @Test fun doneTodaySuppresses() {
        val log = listOf(cmd(today.minusDays(1), 21, 0), cmd(today.minusDays(2), 21, 0), cmd(today.minusDays(3), 21, 0))
        val h = HabitDetector.detect(log, now, zone).single()
        assertFalse(HabitDetector.doneToday(h, log, at(today, 20, 50), zone))
        assertTrue(HabitDetector.doneToday(h, log + cmd(today, 20, 45), at(today, 20, 50), zone))
    }

    @Test fun differentCommandsAreSeparate() {
        val torch = listOf(Action.SystemCmd("flashlight_on"))
        val log = listOf(
            cmd(today.minusDays(1), 21, 0), cmd(today.minusDays(2), 21, 0, "torch", torch), cmd(today.minusDays(3), 21, 0),
        )
        assertTrue(HabitDetector.detect(log, now, zone).isEmpty())
    }

    @Test fun afterEventHabit() {
        val ev = { d: LocalDate -> LogEntry(at(d, 19, 0), Events.ARRIVED_HOME, LogEntry.KIND_CTX) }
        val log = listOf(
            ev(today.minusDays(1)), cmd(today.minusDays(1), 19, 5),
            ev(today.minusDays(2)), cmd(today.minusDays(2), 19, 15),
            ev(today.minusDays(3)), cmd(today.minusDays(3), 20, 30), // too late, doesn't count
        )
        val h = HabitDetector.afterEvent(log, Events.ARRIVED_HOME, at(today, 19, 0), zone).single()
        assertEquals(2, h.days)
        assertEquals("Because you often do this after getting home", h.explain())
        assertTrue(HabitDetector.afterEvent(log.take(2), Events.ARRIVED_HOME, at(today, 19, 0), zone).isEmpty())
    }

    @Test fun ctxEntriesAreNotHabitsThemselves() {
        val ev = { d: LocalDate -> LogEntry(at(d, 19, 0), Events.ARRIVED_HOME, LogEntry.KIND_CTX) }
        assertTrue(HabitDetector.detect((1L..5L).map { ev(today.minusDays(it)) }, now, zone).isEmpty())
    }

    @Suppress("unused") private fun ldt(s: String) = LocalDateTime.parse(s)
}
