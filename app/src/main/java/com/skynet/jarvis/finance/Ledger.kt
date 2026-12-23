/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.finance

import com.skynet.jarvis.data.TxnDao
import com.skynet.jarvis.data.TxnEntity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Local-only spending ledger. Nothing here ever leaves the phone. */
class Ledger(private val dao: TxnDao) {
    private val zone = ZoneId.systemDefault()

    /** Returns null for duplicates (same debit reported by both the bank SMS and the UPI app). */
    suspend fun record(p: ParsedTxn, source: String, at: Long = System.currentTimeMillis()): TxnEntity? {
        if (p.isDebit && dao.recentDebit(p.amount, at - 15 * 60_000) != null) return null
        val t = TxnEntity(
            amount = p.amount, isDebit = p.isDebit, merchant = p.merchant,
            category = p.category, source = source, timestamp = at, raw = p.raw,
        )
        return t.copy(id = dao.insert(t))
    }

    suspend fun spent(period: String, category: String? = null): Double =
        debits(period).filter { category == null || it.category.equals(category, true) }.sumOf { it.amount }

    suspend fun byCategory(period: String): Map<String, Double> =
        debits(period).groupBy { it.category }.mapValues { (_, v) -> v.sumOf { it.amount } }

    suspend fun recent(days: Long): List<TxnEntity> {
        val to = System.currentTimeMillis()
        return dao.between(to - days * 86_400_000L, to)
    }

    private suspend fun debits(period: String): List<TxnEntity> {
        val (from, to) = range(period)
        return dao.between(from, to).filter { it.isDebit }
    }

    fun range(period: String): Pair<Long, Long> {
        val today = LocalDate.now()
        val start = when (period) {
            "today" -> today
            "week" -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            "last_month" -> today.minusMonths(1).withDayOfMonth(1)
            else -> today.withDayOfMonth(1)
        }
        val end = if (period == "last_month") today.withDayOfMonth(1) else today.plusDays(1)
        return start.atStartOfDay(zone).toInstant().toEpochMilli() to
            end.atStartOfDay(zone).toInstant().toEpochMilli() - 1
    }

    /** Stable id for "this period", used to fire alerts at most once per period. */
    fun periodKey(period: String): String {
        val d = LocalDate.now()
        return when (period) {
            "today" -> d.toString()
            "week" -> d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()
            else -> "${d.year}-${d.monthValue}"
        }
    }
}
