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
import com.skynet.jarvis.ui.neo.ToggleRow
import com.skynet.jarvis.ui.neo.Tokens.Space
import com.skynet.jarvis.ui.neo.Tokens.Type
import com.skynet.jarvis.ui.neo.buttonRow
import com.skynet.jarvis.ui.neo.emptyState
import com.skynet.jarvis.ui.neo.glyphText
import com.skynet.jarvis.ui.neo.setIfChanged
import com.skynet.jarvis.ui.neo.toggleRow
import com.skynet.jarvis.voice.JarvisService
import kotlinx.coroutines.launch
import android.view.View
import com.skynet.jarvis.suggest.Suggestion
import com.skynet.jarvis.suggest.SuggestionEngine
import com.skynet.jarvis.ui.neo.chips
import com.skynet.jarvis.ui.neo.enter
import com.skynet.jarvis.ui.neo.exit
import java.time.LocalTime

class HomeScreen(host: MainActivity) : Screen(host) {

    /**
     * FR-44 hierarchy: status → Tap to talk → what's happening (live task / last receipt, suggestions) →
     * shortcuts → spending; then typed questions, automations and recent receipts.
     */
    override fun build(root: LinearLayout): Unit = with(root) {
        label(greeting())
        h1("Say “Convict”")
        muted("or tap below  ·  English · हिन्दी · Hinglish", Space.L)

        // 1 · Status: what is on, as switches.
        lateinit var listen: ToggleRow
        lateinit var gestures: ToggleRow
        card {
            listen = toggleRow("Wake word", listenText(), JarvisService.running) { want ->
                if (!want) { host.stopService(Intent(host, JarvisService::class.java)); true }
                else { host.withPermissions(arrayOf(Manifest.permission.RECORD_AUDIO)) { JarvisService.start(host) }; host.has(Manifest.permission.RECORD_AUDIO) }
            }
            gestures = toggleRow("Hand gestures", gesturesText(), GestureService.running, bottomDp = 0) { want ->
                if (!want) { host.stopService(Intent(host, GestureService::class.java)); true }
                else {
                    host.withPermissions(arrayOf(Manifest.permission.CAMERA)) { host.startForegroundService(Intent(host, GestureService::class.java)) }
                    host.has(Manifest.permission.CAMERA)
                }
            }
        }
        // The services have no change feed: re-check while Home is on screen (never in the background).
        every(700) {
            listen.set(JarvisService.running); listen.subtitle(listenText())
            gestures.set(GestureService.running); gestures.subtitle(gesturesText())
        }

        // 2 · Talk.
        pop("Tap to talk", bottomDp = Space.L) {
            host.withPermissions(arrayOf(Manifest.permission.RECORD_AUDIO)) { JarvisService.start(host, talk = true) }
        }

        // 3 · What's happening.
        happening(this)
        forYou(this)

        // 4 · Shortcuts.
        label("Shortcuts")
        buttonRow("Gesture map" to { host.openGestures() }, "Memory" to { host.openMemory() }, "Receipts" to { host.openReceipts() })

        // 5 · Spending.
        card {
            label("Spent this month")
            val value = text("—", Type.DISPLAY, Neo.TEXT, Neo.bold, bottomDp = Space.XS)
            val sub = muted("", Space.S)
            val meter = MeterView(context).also { add(it, Space.S) }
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

        card(accentTop = Neo.ACCENT) {
            label("Ask Skynet")
            val q = input("“kitna kharcha hua is mahine?”")
            val answer = text("", Type.LEAD, Neo.TEXT, bottomDp = Space.M)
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
            label("Automations")
            val list = column()
            pop("See all", Style.SECONDARY, compact = true, bottomDp = 0) { host.go(MainActivity.TAB_RULES) }
            scope.launch {
                g.ruleStore.observe().collect { rules ->
                    list.removeAllViews()
                    if (rules.isEmpty()) list.emptyState("None yet. Try: “every day at 7 send good morning to Rahul”.")
                    rules.take(3).forEach { r -> list.text("→  ${Describe.rule(r)}", Type.BODY, bottomDp = Space.M) }
                }
            }
        }
        receiptsCard(this)

        text("Skynet ${com.skynet.jarvis.BuildConfig.VERSION_NAME}  ·  ${com.skynet.jarvis.core.Author.COPYRIGHT}",
            Type.LABEL, Neo.SUBTLE, bottomDp = Space.XS).gravity = android.view.Gravity.CENTER
    }

    private fun listenText() = when {
        !JarvisService.running -> "Off — turn on to listen for “Convict”"
        com.skynet.jarvis.voice.VoiceSession.conversationOpen -> "Conversation open — just speak"
        else -> "Listening for “Convict”"
    }

    private fun gesturesText() = if (GestureService.running) "On — front camera, on the phone" else "Off"

    /** The live task while one runs, otherwise the last receipt. Tap for all receipts. */
    private fun happening(root: LinearLayout) = root.card(accentTop = Neo.ACCENT) {
        label("What's happening")
        val headline = text("", Type.LEAD, Neo.TEXT, Neo.medium, bottomDp = Space.XS)
        val detail = muted("", 0)
        isClickable = true; isFocusable = true
        setOnClickListener { host.openReceipts() }
        scope.launch {
            kotlinx.coroutines.flow.combine(com.skynet.jarvis.agent.TaskTracker.shared.state, g.coordinator.receipts.updates) { st, rs -> st.task to rs }
                .collect { (task, receipts) ->
                    val live = task?.takeIf { !it.phase.terminal && it.phase != com.skynet.jarvis.agent.Phase.LISTENING }
                    val last = receipts.firstOrNull { !it.fast }
                    val (h, d) = when {
                        live != null -> glyphText("◐", Neo.ACCENT, live.title) to
                            (if (live.steps.size > 1) "Working · ${live.doneCount} of ${live.steps.size} steps" else "Working…")
                        last != null -> glyphText(com.skynet.jarvis.exec.ReceiptFormat.glyph(last.status), statusColor(last.status), last.title) to
                            "${com.skynet.jarvis.exec.ReceiptFormat.headline(last)} · tap for all receipts"
                        else -> glyphText("○", Neo.SUBTLE, "Nothing yet") to "Each request leaves a receipt: what you asked and what really happened."
                    }
                    headline.setIfChanged(h); detail.setIfChanged(d)
                    contentDescription = "What's happening: $h. $d"
                }
        }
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
        section.label("For you", Neo.ACCENT, bottomDp = Space.M)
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
            text(s.title, Type.TITLE, Neo.TEXT, Neo.medium, bottomDp = Space.XS)
            muted(s.detail, Space.M)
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
            pop("Do it", Style.PRIMARY, compact = true, bottomDp = Space.M) { act(SuggestionEngine.Choice.DO) }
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
        val empty = emptyState("Nothing yet. Each request leaves a receipt: what you asked and what really happened.")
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
