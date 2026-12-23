/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.suggest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SuggestionPolicyTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day = LocalDate.of(2026, 12, 23)
    private fun at(h: Int, m: Int = 0, d: LocalDate = day) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private val s = Suggestion(id = "habit:1", title = "Open YouTube?", detail = "Because…", timeSensitive = true)

    private fun can(now: Long, sent: List<Long> = emptyList(), never: Set<String> = emptySet(), notified: Map<String, Long> = emptyMap(),
                    sug: Suggestion = s, qs: Int = 23 * 60, qe: Int = 7 * 60) =
        SuggestionPolicy.canNotify(sug, now, sent, never, notified, qs, qe, zone = zone)

    @Test fun quietHoursWrapMidnight() {
        assertTrue(SuggestionPolicy.inQuietHours(23 * 60, 23 * 60, 7 * 60))
        assertTrue(SuggestionPolicy.inQuietHours(2 * 60, 23 * 60, 7 * 60))
        assertFalse(SuggestionPolicy.inQuietHours(7 * 60, 23 * 60, 7 * 60))
        assertFalse(SuggestionPolicy.inQuietHours(22 * 60 + 59, 23 * 60, 7 * 60))
        assertTrue(SuggestionPolicy.inQuietHours(13 * 60, 13 * 60, 14 * 60))
        assertFalse(SuggestionPolicy.inQuietHours(14 * 60, 13 * 60, 14 * 60))
        assertFalse(SuggestionPolicy.inQuietHours(3 * 60, 5 * 60, 5 * 60)) // start == end: never quiet
    }

    @Test fun notInQuietHours() {
        assertTrue(can(at(21)))
        assertFalse(can(at(23, 30)))
        assertFalse(can(at(6, 59)))
        assertTrue(can(at(7)))
        assertTrue(can(at(23, 30), qs = 0, qe = 6 * 60))
    }

    @Test fun maxThreePerDay() {
        val two = listOf(at(9), at(12))
        assertTrue(can(at(18), sent = two))
        assertFalse(can(at(18), sent = two + at(15)))
        assertEquals(3, SuggestionPolicy.sentToday(two + at(15), at(18), zone))
        // Yesterday's don't count.
        val yesterday = day.minusDays(1)
        assertTrue(can(at(9), sent = listOf(at(9, d = yesterday), at(12, d = yesterday), at(20, d = yesterday))))
    }

    @Test fun neverSuggestThisPersists() {
        assertFalse(can(at(12), never = setOf("habit:1")))
        assertFalse(can(at(12), never = setOf("cal"), sug = s.copy(id = "cal:9:1", neverKey = "cal")))
        assertTrue(can(at(12), never = setOf("cal")))
    }

    @Test fun oncePerDayPerSuggestion() {
        assertFalse(can(at(12), notified = mapOf("habit:1" to at(9))))
        assertTrue(can(at(12), notified = mapOf("habit:1" to at(9, d = day.minusDays(1)))))
    }

    @Test fun onlyTimeSensitiveAndUnexpired() {
        assertFalse(can(at(12), sug = s.copy(timeSensitive = false)))
        assertFalse(can(at(12), sug = s.copy(expiresAt = at(11))))
    }

    @Test fun cardsHonourNeverAndNotNow() {
        val now = at(12)
        assertTrue(SuggestionPolicy.canShow(s, now, emptySet(), emptyMap()))
        assertFalse(SuggestionPolicy.canShow(s, now, setOf("habit:1"), emptyMap()))
        assertFalse(SuggestionPolicy.canShow(s, now, emptySet(), mapOf("habit:1" to at(0, d = day.plusDays(1)))))
        assertTrue(SuggestionPolicy.canShow(s, now, emptySet(), mapOf("habit:1" to at(9))))
    }
}
