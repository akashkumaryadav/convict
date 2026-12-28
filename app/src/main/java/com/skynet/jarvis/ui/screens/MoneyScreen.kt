/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import com.skynet.jarvis.ui.neo.Tokens.Type
import com.skynet.jarvis.ui.neo.emptyState
import android.text.InputType
import android.widget.LinearLayout
import com.skynet.jarvis.ui.MainActivity
import com.skynet.jarvis.ui.neo.MeterView
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.NeoPopButton.Style
import com.skynet.jarvis.ui.neo.add
import com.skynet.jarvis.ui.neo.card
import com.skynet.jarvis.ui.neo.chips
import com.skynet.jarvis.ui.neo.column
import com.skynet.jarvis.ui.neo.input
import com.skynet.jarvis.ui.neo.label
import com.skynet.jarvis.ui.neo.muted
import com.skynet.jarvis.ui.neo.pop
import com.skynet.jarvis.ui.neo.rankedBars
import com.skynet.jarvis.ui.neo.status
import com.skynet.jarvis.ui.neo.text
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Money: one hero figure (spend for the period), a budget meter with its severity also in text,
 * ranked category bars (one hue, direct labels), then the raw transactions (the table view).
 */
class MoneyScreen(host: MainActivity) : Screen(host) {
    private val periods = listOf("today" to "Today", "week" to "This week", "month" to "This month", "last_month" to "Last month")
    private var period = 2

    override fun build(root: LinearLayout): Unit = with(root) {
        label("Money")
        lateinit var content: LinearLayout
        fun render() {
            content.removeAllViews()
            scope.launch { content.fill() }
        }
        chips(periods.map { it.second }, period) { i -> period = i; render() }
        content = column()
        render()

        card {
            label("Monthly budget")
            val b = input(g.budget.budget(null)?.let { "Current: ${Neo.rupees(it)}" } ?: "e.g. 30000", InputType.TYPE_CLASS_NUMBER)
            pop("Save budget", Style.LIGHT, compact = true, bottomDp = 0) {
                b.text.toString().toDoubleOrNull()?.let { g.budget.setBudget(it, null); b.setText(""); b.hint = "Current: ${Neo.rupees(it)}"; render() }
            }
        }
        muted("Read from bank SMS and UPI notifications. Stored only on this phone.")
    }

    private suspend fun LinearLayout.fill() {
        val (key, name) = periods[period]
        val spent = g.ledger.spent(key)
        val cats = g.ledger.byCategory(key)
        val (from, to) = g.ledger.range(key)
        val txns = g.db.txnDao().between(from, to)

        label("Spent · $name")
        // Hero figure: the one number this view leads with.
        text(Neo.rupees(spent), 52f, Neo.TEXT, Neo.bold, bottomDp = 2)
        muted("${txns.count { it.isDebit }} payments", 16)

        if (key == "month") {
            val budget = g.budget.budget(null)
            if (budget != null) {
                val pct = (100 * spent / budget).toInt()
                add(MeterView(context).apply { set(spent, budget) }, 8)
                when {
                    pct >= 100 -> status(false, "Over budget — ${Neo.rupees(spent - budget)} above ${Neo.rupees(budget)}", 18)
                    pct >= 80 -> status(null, "$pct% of ${Neo.rupees(budget)} used — slow down", 18)
                    else -> status(true, "$pct% of ${Neo.rupees(budget)} used · ${Neo.rupees(budget - spent)} left", 18)
                }
            }
        }

        card {
            label("Where it went")
            rankedBars(cats.toList())
        }

        card {
            label("Transactions")
            if (txns.isEmpty()) emptyState("Nothing yet. Payments appear here as bank SMS / UPI alerts arrive.")
            val fmt = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault())
            txns.take(25).forEach { t ->
                val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                val left = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                left.text(t.merchant, Type.BODY, Neo.TEXT, Neo.medium, bottomDp = 0)
                left.text("${t.category} · ${fmt.format(Date(t.timestamp))}", Type.CAPTION, Neo.MUTED, bottomDp = 0)
                row.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(android.widget.TextView(context).apply {
                    text = (if (t.isDebit) "−" else "+ received ") + Neo.rupees(t.amount)
                    setTextColor(Neo.TEXT); textSize = Type.BODY; typeface = Neo.bold
                })
                add(row, 12)
            }
        }
    }
}
