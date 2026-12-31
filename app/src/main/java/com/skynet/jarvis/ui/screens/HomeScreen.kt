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
import com.skynet.jarvis.ui.neo.emph
import com.skynet.jarvis.ui.neo.handNote
import com.skynet.jarvis.ui.neo.hero
import com.skynet.jarvis.ui.neo.kicker
import com.skynet.jarvis.ui.neo.modePills
import com.skynet.jarvis.ui.neo.stats
import com.skynet.jarvis.ui.neo.terminal
import com.skynet.jarvis.ui.orb.OrbMode
import com.skynet.jarvis.ui.orb.ParticleOrbView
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
        // 1 · The hero: the portfolio's Convict panel, live. The orb follows Skynet's state; tap it to talk.
        hero(this)

        // 2 · Status: what is on, as switches.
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
            orbFollow()
        }

        // 3 · Ask (typed), high on the page.
        askCard(this)

        // 4 · Proactive suggestions.
        forYou(this)

        // 5 · Shortcuts.
        label("Shortcuts")
        buttonRow("Gesture map" to { host.openGestures() }, "Memory" to { host.openMemory() }, "Receipts" to { host.openReceipts() })

        // 6 · Spending.
        card {
            label("Spent this month")
            val value = text("—", Type.DISPLAY, Neo.TEXT, Neo.heading, bottomDp = Space.XS)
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

    private var orb: ParticleOrbView? = null
    private var setPill: ((Int) -> Unit)? = null
    /** A mode you picked from the pills; kept until Skynet's own state changes. */
    private var manualMode: OrbMode? = null
    private var lastAuto: OrbMode? = null

    /**
     * The hero panel: kicker, serif headline, lede, the orb with its mode pills and hand-written hint, the
     * "convict · …" terminal (what Skynet heard and did), and a serif stat row.
     */
    private fun hero(root: LinearLayout) = root.hero {
        kicker("${greeting()} · on-device")
        text(emph("Say *“Convict”*."), Type.HERO, Neo.TEXT, Neo.heading, tracking = Type.TRACK_HEADING, bottomDp = Space.S)
            .apply { isAccessibilityHeading = true; contentDescription = "Say Convict" }
        text(emph("Talk in English, हिन्दी or Hinglish. Wake word, speech, the AI and your hand gestures all run *on this phone*."),
            Type.LEAD, Neo.MUTED, bottomDp = Space.S)

        val o = ParticleOrbView(context).apply {
            onTap = { host.withPermissions(arrayOf(Manifest.permission.RECORD_AUDIO)) { JarvisService.start(host, talk = true) } }
        }
        add(o, Space.S)
        orb = o
        setPill = modePills(OrbMode.entries.map { it.label }, o.mode.ordinal, { i ->
            manualMode = OrbMode.entries[i]; o.mode = OrbMode.entries[i]; setPill?.invoke(i)
        })
        handNote("drag to spin · tap to talk", Space.L)

        val term = terminal("convict · listening")
        term.onType = { o.pulse(0.35f) }
        term.view.isClickable = true
        term.view.setOnClickListener { host.openReceipts() }
        scope.launch {
            kotlinx.coroutines.flow.combine(com.skynet.jarvis.agent.TaskTracker.shared.state, g.coordinator.receipts.updates) { st, rs -> st.task to rs }
                .collect { (task, receipts) ->
                    val line = TerminalLine.of(task, receipts.firstOrNull { !it.fast }, JarvisService.running)
                    term.status(line.status)
                    term.show(line.heard, line.badge, line.outcome)
                    orbFollow()
                }
        }

        val st = stats("—" to "spent this month", "—" to "automations", "100%" to "on-device AI", bottomDp = 0)
        scope.launch {
            val spent = g.ledger.spent("month")
            st[0].set(Neo.rupees(spent))
        }
        scope.launch { g.ruleStore.observe().collect { st[1].set(it.size.toString()) } }
    }

    /** Points the orb at Skynet's state, unless you picked a shape since the state last changed. */
    private fun orbFollow() {
        val o = orb ?: return
        val auto = OrbMode.of(com.skynet.jarvis.agent.TaskTracker.shared.assistant.value, JarvisService.running, GestureService.running)
        if (auto != lastAuto) { lastAuto = auto; manualMode = null }
        val want = manualMode ?: auto
        o.mode = want
        setPill?.invoke(want.ordinal)
    }

    private fun askCard(root: LinearLayout) = root.card {
        label("Ask Skynet")
        val q = input("“kitna kharcha hua is mahine?”")
        val answer = text("", Type.LEAD, Neo.TEXT, bottomDp = Space.M).apply { visibility = View.GONE }
        pop("Send", Style.PRIMARY, compact = true, bottomDp = 0) {
            val t = q.text.toString().trim()
            if (t.isEmpty()) return@pop
            answer.visibility = View.VISIBLE
            answer.text = "…"
            scope.launch {
                answer.text = g.router.handle(t) { question -> answer.text = "$question  → auto-yes (typed)"; "yes" }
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
