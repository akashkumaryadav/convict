/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import android.Manifest
import android.content.Intent
import android.widget.LinearLayout
import com.skynet.jarvis.gestures.GestureService
import com.skynet.jarvis.rules.Describe
import com.skynet.jarvis.ui.MainActivity
import com.skynet.jarvis.ui.neo.MeterView
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.NeoPopButton.Style
import com.skynet.jarvis.ui.neo.add
import com.skynet.jarvis.ui.neo.card
import com.skynet.jarvis.ui.neo.column
import com.skynet.jarvis.ui.neo.h1
import com.skynet.jarvis.ui.neo.input
import com.skynet.jarvis.ui.neo.label
import com.skynet.jarvis.ui.neo.muted
import com.skynet.jarvis.ui.neo.pop
import com.skynet.jarvis.ui.neo.text
import com.skynet.jarvis.voice.JarvisService
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import android.view.View
import com.skynet.jarvis.suggest.Suggestion
import com.skynet.jarvis.suggest.SuggestionEngine
import com.skynet.jarvis.ui.neo.chips
import com.skynet.jarvis.ui.neo.enter
import com.skynet.jarvis.ui.neo.exit
import java.time.LocalTime

class HomeScreen(host: MainActivity) : Screen(host) {

    override fun build(root: LinearLayout): Unit = with(root) {
        label(greeting())
        h1("Say “Convict”")
        muted("or tap below  ·  English · हिन्दी · Hinglish", 22)

        pop("Tap to talk") {
            host.withPermissions(arrayOf(Manifest.permission.RECORD_AUDIO)) { JarvisService.start(host, talk = true) }
        }

        val listen = pop("", Style.SECONDARY) {
            if (JarvisService.running) host.stopService(Intent(host, JarvisService::class.java))
            else host.withPermissions(arrayOf(Manifest.permission.RECORD_AUDIO)) { JarvisService.start(host) }
        }
        val gestures = pop("", Style.SECONDARY, bottomDp = 8) {
            if (GestureService.running) host.stopService(Intent(host, GestureService::class.java))
            else host.withPermissions(arrayOf(Manifest.permission.CAMERA)) {
                host.startForegroundService(Intent(host, GestureService::class.java))
            }
        }
        pop("Gesture map", Style.SECONDARY, compact = true, bottomDp = 22) { host.openGestures() }
        scope.launch {
            while (isActive) {
                listen.label = when {
                    !JarvisService.running -> "○ Not listening — tap to start"
                    com.skynet.jarvis.voice.VoiceSession.conversationOpen -> "● Conversation open — just speak"
                    else -> "● Listening — tap to stop"
                }
                gestures.label = if (GestureService.running) "✋ Gestures on — tap to stop" else "✋ Gestures off — tap to start"
                delay(700)
            }
        }

        forYou(this)

        card(accentTop = Neo.ACCENT) {
            label("Ask Skynet")
            val q = input("“kitna kharcha hua is mahine?”")
            val answer = text("", 15f, Neo.TEXT, bottomDp = 10)
            pop("Send", Style.LIGHT, compact = true, bottomDp = 0) {
                val t = q.text.toString().trim()
                if (t.isEmpty()) return@pop
                answer.text = "…"
                scope.launch {
                    answer.text = g.router.handle(t) { question -> answer.text = "$question  → auto-yes (typed)"; "yes" }
                }
            }
        }

        card {
            label("Spent this month")
            val value = text("—", 32f, Neo.TEXT, Neo.bold, bottomDp = 4)
            val sub = muted("", 10)
            val meter = MeterView(context).also { add(it, 6) }
            scope.launch {
                val spent = g.ledger.spent("month")
                val budget = g.budget.budget(null)
                value.text = Neo.rupees(spent)
                if (budget != null) {
                    meter.set(spent, budget)
                    val pct = (100 * spent / budget).toInt()
                    sub.text = "$pct% of ${Neo.rupees(budget)} budget"
                } else {
                    meter.visibility = android.view.View.GONE
                    sub.text = "No budget set — Money tab"
                }
            }
        }

        card {
            label("Automations")
            val list = column()
            pop("See all", Style.SECONDARY, compact = true, bottomDp = 0) { host.go(MainActivity.TAB_RULES) }
            scope.launch {
                g.ruleStore.observe().collect { rules ->
                    list.removeAllViews()
                    if (rules.isEmpty()) list.muted("None yet. Try: “every day at 7 send good morning to Rahul”.")
                    rules.take(3).forEach { r -> list.text("→  ${Describe.rule(r)}", 14f, bottomDp = 10) }
                }
            }
        }
        receiptsCard(this)

        text("Skynet ${com.skynet.jarvis.BuildConfig.VERSION_NAME}  ·  ${com.skynet.jarvis.core.Author.COPYRIGHT}",
            11f, Neo.FAINT, bottomDp = 4).gravity = android.view.Gravity.CENTER
    }

    override fun onShown() {
        scope.launch { SuggestionEngine.refresh(SuggestionEngine.REASON_APP_OPEN) }
    }

    /**
     * "For you": proactive suggestions learned on the phone. Cards cascade in; acting on one (or
     * dismissing it) lets it leave with exit() while the list closes the gap.
     */
    private fun forYou(root: LinearLayout) {
        // A margin-less holder, so the screen's entrance cascade never un-hides an empty section.
        val holder = LinearLayout(root.context).apply { orientation = LinearLayout.VERTICAL }
        root.addView(holder, LinearLayout.LayoutParams(-1, -2))
        val section = holder.column().apply { visibility = View.GONE }
        section.label("For you", Neo.ACCENT, bottomDp = 10)
        val list = section.column().apply { smoothList() }
        val rows = KeyedRows<Suggestion>(list, { it.id }) { s -> suggestionCard(list, s) }
        scope.launch {
            SuggestionEngine.cards.collect { cards ->
                rows.submit(cards)
                val show = cards.isNotEmpty()
                if (show && section.visibility != View.VISIBLE) { section.visibility = View.VISIBLE; section.enter() }
                else if (!show && section.visibility == View.VISIBLE) section.exit { section.visibility = View.GONE }
            }
        }
    }

    private fun suggestionCard(list: LinearLayout, s: Suggestion): View = detachedRow(host) {
        card(accentTop = if (s.timeSensitive) Neo.ACCENT else Neo.DATA) {
            label(when (s.source) {
                Suggestion.SOURCE_ROUTINE -> "Routine"
                Suggestion.SOURCE_CONTEXT -> "Right now"
                Suggestion.SOURCE_CALENDAR -> "Calendar"
                else -> "Habit"
            }, Neo.MUTED)
            text(s.title, 17f, Neo.TEXT, Neo.medium, bottomDp = 4)
            muted(s.detail, 12)
            val me = this
            fun act(choice: SuggestionEngine.Choice) {
                scope.launch {
                    val confirm: suspend (String) -> Boolean = { title ->
                        askYesNo(title, s.actions.joinToString("\n") { "• " + Describe.action(it) }, "Do it")
                    }
                    if (choice == SuggestionEngine.Choice.DO && com.skynet.jarvis.exec.Risk.needsReview(s.actions) && !confirm(s.title)) return@launch
                    list.removeAnimated(me)
                    val r = SuggestionEngine.act(s.id, choice) { true }
                    when (choice) {
                        SuggestionEngine.Choice.NEVER -> host.toast("Okay — Skynet won't suggest that again.")
                        else -> r?.takeIf { it.isNotBlank() }?.let(host::toast)
                    }
                }
            }
            pop("Do it", Style.PRIMARY, compact = true, bottomDp = 10) { act(SuggestionEngine.Choice.DO) }
            val more = buildList {
                if (s.routine != null) add("Make it a routine" to SuggestionEngine.Choice.ROUTINE)
                add("Not now" to SuggestionEngine.Choice.NOT_NOW)
                add("Never suggest this" to SuggestionEngine.Choice.NEVER)
            }
            chips(more.map { it.first }, selected = -1) { i -> act(more[i].second) }
        }
    }

    /** FR-21: the last few receipts; tap one for its steps. Links to all receipts and to Memory (FR-18). */
    private fun receiptsCard(root: LinearLayout) = root.card {
        label("Recent receipts")
        val list = column().apply { smoothList() }
        val rows = KeyedRows<com.skynet.jarvis.exec.Receipt>(list, { it.id }) { r -> receiptCard(host, r, flat = true, onDelete = null) }
        val empty = muted("Nothing yet. Each request leaves a receipt: what you asked and what really happened.")
        scope.launch {
            g.coordinator.receipts.updates.collect { all ->
                val shown = all.filter { !it.fast }.take(3)
                rows.submit(shown)
                empty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
            }
        }
        chips(listOf("All receipts", "Memory"), selected = -1) { i -> if (i == 0) host.openReceipts() else host.openMemory() }
    }

    private fun greeting(): String = when (LocalTime.now().hour) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        in 17..21 -> "Good evening"
        else -> "Up late"
    }
}
