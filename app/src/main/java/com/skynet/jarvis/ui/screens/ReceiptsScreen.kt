/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import com.skynet.jarvis.ui.neo.kicker
import com.skynet.jarvis.ui.neo.Tokens.Type
import com.skynet.jarvis.ui.neo.emptyState
import android.view.View
import android.widget.LinearLayout
import com.skynet.jarvis.exec.Receipt
import com.skynet.jarvis.exec.ReceiptFormat
import com.skynet.jarvis.exec.ReceiptStatus
import com.skynet.jarvis.ui.MainActivity
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.NeoPopButton.Style
import com.skynet.jarvis.ui.neo.card
import com.skynet.jarvis.ui.neo.chips
import com.skynet.jarvis.ui.neo.column
import com.skynet.jarvis.ui.neo.divider
import com.skynet.jarvis.ui.neo.enter
import com.skynet.jarvis.ui.neo.exit
import com.skynet.jarvis.ui.neo.h1
import com.skynet.jarvis.ui.neo.label
import com.skynet.jarvis.ui.neo.mono
import com.skynet.jarvis.ui.neo.muted
import com.skynet.jarvis.ui.neo.pop
import com.skynet.jarvis.ui.neo.smoothLayout
import com.skynet.jarvis.ui.neo.text
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Receipts (FR-21): per request, what was asked, who asked (voice, gesture, routine…), each step's
 * expected vs observed outcome, and how it ended. Tap to expand; delete one or clear all (FR-18).
 */
class ReceiptsScreen(host: MainActivity) : Screen(host) {
    private var filter = 0

    override fun build(root: LinearLayout): Unit = with(root) {
        kicker("Memory")
        h1("Receipts")
        muted("What each request asked for and what really happened. On this phone only; kept 30 days, at most 200. " +
            "Message text and typed text are never stored.", 14)
        val sink = g.coordinator.receipts
        lateinit var render: (List<Receipt>) -> Unit
        // FR-42: up to 200 receipts, built 20 at a time (never every card at once).
        val window = com.skynet.jarvis.ui.neo.ListWindow(pageSize = 20)
        // Filters sit above what they filter.
        chips(listOf("All", "Needs a look", "Hide gestures"), filter) { filter = it; window.reset(); render(sink.recent()) }
        pop("Clear all receipts", Style.SECONDARY, compact = true) {
            host.confirm("Clear all receipts?", "Deletes every receipt on this phone. Your rules, routines and history stay.", "Clear") {
                g.memoryStore.clearReceipts(); host.toast("Receipts cleared")
            }
        }
        // Inside a holder: the screen's entrance cascade only touches top-level views.
        val empty = column().apply { emptyState("Nothing yet. Ask Skynet something and its receipt appears here.") }
        val list = column().apply { smoothList() }
        val rows = KeyedRows<Receipt>(list, { it.id }) { r -> receiptCard(host, r) { confirmDelete(it) } }
        val more = pop("", Style.SECONDARY, compact = true, bottomDp = 0) { window.more(); render(sink.recent()) }
        render = { all ->
            val shown = when (filter) {
                1 -> all.filter(ReceiptFormat::needsLook)
                2 -> all.filter { !it.fast }
                else -> all
            }
            rows.submit(shown.take(window.visible(shown.size)))
            empty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
            val label = window.moreLabel(shown.size)
            more.visibility = if (label == null) View.GONE else View.VISIBLE
            if (label != null) more.label = label
        }
        scope.launch { sink.updates.collect { render(it) } }
    }

    private fun confirmDelete(r: Receipt) =
        host.confirm("Delete this receipt?", r.title, "Delete") { g.memoryStore.deleteReceipt(r.id) }
}

private val stamp get() = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())

fun statusColor(s: ReceiptStatus): Int = when (s) {
    ReceiptStatus.COMPLETED -> Neo.GOOD
    ReceiptStatus.FAILED -> Neo.CRIT
    ReceiptStatus.HANDOFF -> Neo.WARN
    else -> Neo.FAINT
}

/**
 * One receipt: headline + title; tap to show the steps (expected vs observed), the reply and Delete.
 * [flat] = a divided row for use inside another card (Home).
 */
fun receiptCard(ctx: android.content.Context, r: Receipt, flat: Boolean = false, onDelete: ((Receipt) -> Unit)?): View =
    detachedRow(ctx) {
        val body: LinearLayout.() -> Unit = {
            smoothLayout()
            label("${ReceiptFormat.glyph(r.status)}  ${ReceiptFormat.headline(r)}  ·  ${stamp.format(Date(r.startedAt))}", statusColor(r.status))
            text(r.title, Type.LEAD, Neo.TEXT, Neo.medium, bottomDp = 2)
            val details = column {
                if (r.steps.isNotEmpty()) mono(r.steps.joinToString("\n") { ReceiptFormat.step(it) }, 8)
                r.handoff?.let { text("✋  $it", Type.SMALL, Neo.WARN, bottomDp = 6) }
                r.reply?.takeIf { it.isNotBlank() }?.let { muted("Said: $it", 8) }
                if (onDelete != null) pop("Delete", Style.SECONDARY, compact = true, bottomDp = 0) { onDelete(r) }
            }
            details.visibility = View.GONE
            contentDescription = "${r.title}, ${ReceiptFormat.headline(r)}. Tap for details."
            setOnClickListener {
                if (details.visibility == View.VISIBLE) details.exit(sinkDp = 0) { details.visibility = View.GONE }
                else details.enter(riseDp = 4)
            }
            if (flat) divider()
        }
        if (flat) column(block = body) else card(accentTop = statusColor(r.status), block = body)
    }
