/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.finance

import android.content.Context
import com.skynet.jarvis.core.Notifications
import com.skynet.jarvis.core.Prefs
import com.skynet.jarvis.data.TxnEntity
import com.skynet.jarvis.voice.Speaker

/**
 * Built-in money alerts (no rule needed):
 *  • 80% and 100% of a monthly budget (total or per category)
 *  • "Unusual day": today's spend > 2× your 90-day daily average (and > ₹1000)
 */
class BudgetWatcher(
    private val ctx: Context,
    private val prefs: Prefs,
    private val ledger: Ledger,
    private val speaker: Speaker,
) {
    private fun key(category: String?) = "budget_${category ?: "total"}"

    fun setBudget(amount: Double, category: String?) = prefs.putDouble(key(category), amount)
    fun budget(category: String?): Double? = prefs.getDouble(key(category))

    suspend fun check(txn: TxnEntity) {
        if (!txn.isDebit) return
        val month = ledger.periodKey("month")

        for (cat in listOf(null, txn.category)) {
            val limit = budget(cat) ?: continue
            val spent = ledger.spent("month", cat)
            val label = cat ?: "total"
            when {
                spent >= limit && prefs.once("b100_${label}_$month") ->
                    alert("You've crossed your $label budget: ₹${spent.toInt()} of ₹${limit.toInt()} this month.")
                spent >= 0.8 * limit && prefs.once("b80_${label}_$month") ->
                    alert("Heads up: ₹${spent.toInt()} of your ₹${limit.toInt()} $label budget used (${(100 * spent / limit).toInt()}%).")
            }
        }

        val today = ledger.spent("today")
        val last90 = ledger.recent(90).filter { it.isDebit }.sumOf { it.amount }
        val avgDaily = last90 / 90.0
        if (avgDaily > 0 && today > 2 * avgDaily && today > 1000 &&
            prefs.once("unusual_${ledger.periodKey("today")}")
        ) {
            alert("Unusual spending today: ₹${today.toInt()} vs your usual ₹${avgDaily.toInt()} a day.")
        }
    }

    private fun alert(text: String) {
        Notifications.info(ctx, text, "Spending alert")
        speaker.say(text)
    }
}
