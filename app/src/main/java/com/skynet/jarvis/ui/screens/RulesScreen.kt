/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import com.skynet.jarvis.exec.Approval
import com.skynet.jarvis.exec.Request
import com.skynet.jarvis.exec.Risk
import com.skynet.jarvis.exec.Source
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.brain.FastParser
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Describe
import com.skynet.jarvis.rules.RoutinePhrases
import com.skynet.jarvis.rules.Routines
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.Trigger
import com.skynet.jarvis.ui.MainActivity
import com.skynet.jarvis.ui.neo.Motion
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.NeoPopButton.Style
import com.skynet.jarvis.ui.neo.card
import com.skynet.jarvis.ui.neo.chips
import com.skynet.jarvis.ui.neo.column
import com.skynet.jarvis.ui.neo.enter
import com.skynet.jarvis.ui.neo.h1
import com.skynet.jarvis.ui.neo.input
import com.skynet.jarvis.ui.neo.label
import com.skynet.jarvis.ui.neo.muted
import com.skynet.jarvis.ui.neo.pop
import com.skynet.jarvis.ui.neo.slider
import com.skynet.jarvis.ui.neo.text
import kotlinx.coroutines.launch

class RulesScreen(host: MainActivity) : Screen(host) {
    private val examples = listOf(
        "When I say movie night, open YouTube, set volume to 8 and turn on do not disturb",
        "If mom messages today, reply I'll call you at 8",
        "Papa ko call karna jab meri call khatam ho",
        "Har roz subah 7 baje Rahul aur Priya ko good morning bhejo",
        "Alert me if I spend more than 3000 on food this week",
    )

    private lateinit var editorHost: LinearLayout

    override fun build(root: LinearLayout): Unit = with(root) {
        label("Automations")
        h1("Rules")
        muted("Describe what should happen — in English, Hindi or Hinglish.", 18)

        card(accentTop = Neo.ACCENT) {
            label("New automation")
            val q = input("When … then …", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
            chips(examples.map { it.take(28) + "…" }, selected = -1) { q.setText(examples[it]) }
            val preview = column().apply { smoothList() }
            pop("Understand it", Style.PRIMARY, compact = true, bottomDp = 0) {
                val t = q.text.toString().trim()
                if (t.isEmpty()) return@pop
                preview.removeAllViews()
                preview.muted("Thinking…")
                scope.launch {
                    val a = g.router.analyze(t)
                    preview.removeAllViews()
                    val rule = a.rule
                    if (rule == null) {
                        preview.explainFailure(a.source)
                        return@launch
                    }
                    preview.label("Skynet understood (${a.source}, ${a.millis} ms)", Neo.ACCENT)
                    preview.text(a.description ?: "", 16f, Neo.TEXT, Neo.medium, bottomDp = 12)
                    preview.pop("Confirm", Style.LIGHT, compact = true) {
                        scope.launch {
                            val reply = g.router.execute(rule, a.lang)
                            preview.removeAllViews(); preview.muted(reply); q.setText("")
                        }
                    }
                    preview.enterChildrenSoft()
                }
            }
        }

        // ── Routines: "when I say movie night" ──
        label("Routines", bottomDp = 4)
        muted("Say a phrase, Skynet runs the steps in order. Messages and calls still ask first.", 10)
        editorHost = column().apply { smoothList() }
        val newBtn = pop("New routine", Style.PRIMARY, compact = true, bottomDp = 14) { openEditor(null) }
        val routineEmpty = column().muted("No routines yet. Try: “when I say movie night, open YouTube and set volume to 8”.", 14)
        val routines = column().apply { smoothList() }
        val routineRows = KeyedRows<Rule>(routines, { it.id }) { r -> routineCard(routines, r) }

        label("Active automations", bottomDp = 10)
        val empty = column().muted("No automations yet.", 14)
        val list = column().apply { smoothList() }
        val ruleRows = KeyedRows<Rule>(list, { it.id }) { r -> ruleCard(list, r) }
        scope.launch {
            g.ruleStore.observe().collect { rules ->
                val (phrase, other) = rules.partition { it.trigger is Trigger.Phrase }
                routineRows.submit(phrase)
                ruleRows.submit(other)
                routineEmpty.visibility = if (phrase.isEmpty()) View.VISIBLE else View.GONE
                empty.visibility = if (other.isEmpty()) View.VISIBLE else View.GONE
            }
        }
        newBtn.contentDescription = "New routine"
    }

    private fun LinearLayout.enterChildrenSoft() {
        for (i in 0 until childCount) getChildAt(i).enter(delayMs = Motion.STAGGER * minOf(i, 6), riseDp = 6)
    }

    private fun LinearLayout.explainFailure(source: String) =
        muted(if (source == "LLM not installed") "That needs the on-device brain — Setup → Models." else "Couldn't understand that. Try rephrasing.")

    // ── automation cards ──

    private fun ruleCard(list: LinearLayout, r: Rule): View = detachedRow(host) {
        card {
            label(Describe.trigger(r.trigger), Neo.MUTED)
            text(r.actions.joinToString("\n") { "→  " + Describe.action(it) }, 15f, Neo.TEXT, Neo.medium, bottomDp = 8)
            val tags = buildList {
                add(if (r.once) "Runs once" else "Repeats")
                r.validFor?.let { add("Valid $it") }
                if (r.trigger is Trigger.Time) add("Scheduled")
            }
            muted(tags.joinToString("  ·  "), 10)
            val me = this
            pop("Delete", Style.SECONDARY, compact = true, bottomDp = 0) {
                list.removeAnimated(me)
                scope.launch { g.ruleStore.delete(r.id); g.scheduler.cancel(r.id) }
            }
        }
    }

    private fun routineCard(list: LinearLayout, r: Rule): View = detachedRow(host) {
        card(accentTop = if (r.enabled) Neo.ACCENT else Neo.FAINT) {
            val phrases = (r.trigger as Trigger.Phrase).phrases
            label(if (r.enabled) "Routine · say" else "Routine · paused", if (r.enabled) Neo.MUTED else Neo.FAINT)
            text(phrases.joinToString("  ·  ") { "“$it”" }, 18f, if (r.enabled) Neo.TEXT else Neo.MUTED, Neo.heading, bottomDp = 8)
            r.actions.forEachIndexed { i, a ->
                text("${i + 1}  ${Describe.action(a)}" + if (Risk.of(a).needsReview) "  · asks first" else "", 14f,
                    if (r.enabled) Neo.TEXT else Neo.MUTED, Neo.medium, bottomDp = 4)
            }
            val result = muted("", 6).apply { visibility = View.GONE }
            chips(listOf("On", "Paused"), if (r.enabled) 0 else 1) { i ->
                scope.launch { g.ruleStore.save(r.copy(enabled = i == 0)) }
            }
            val me = this
            chips(listOf("Edit", "Test run", "Delete"), selected = -1) { i ->
                when (i) {
                    0 -> openEditor(r)
                    1 -> testRun(r.actions, result)
                    2 -> {
                        list.removeAnimated(me)
                        scope.launch {
                            g.ruleStore.delete(r.id)
                            Audit.record(Category.OTHER, "Deleted routine \"${Routines.name(r)}\"", dedupeMs = 0)
                        }
                    }
                }
            }
        }
    }

    private fun testRun(actions: List<Action>, out: TextView) {
        if (actions.isEmpty()) return
        scope.launch {
            val review = Risk.needsReview(actions)
            if (review && !askYesNo("Run these steps?",
                    actions.joinToString("\n") { "• " + Describe.action(it) } + "\n\nSome steps reach other people.", "Run")) return@launch
            out.text = "Running…"
            if (out.visibility != View.VISIBLE) { out.visibility = View.VISIBLE; out.enter(riseDp = 4) }
            Audit.record(Category.OTHER, "Test-ran a routine (${actions.size} steps)", dedupeMs = 0)
            val reply = g.coordinator.run(Request(Source.UI, Rule(actions = actions), title = "Test run",
                approval = if (review) Approval.Given else Approval.Card())).reply
            out.text = reply
            out.enter(riseDp = 4)
        }
    }

    // ── routine editor ──

    private val stepTypes = listOf(
        "Any command", "Open app", "Search in app", "Media", "Volume", "System", "Tap", "Type", "Say", "Notify", "Message", "Call",
    )
    private val systemChoices = listOf(
        "Do Not Disturb on" to "dnd_on", "Do Not Disturb off" to "dnd_off", "Torch on" to "flashlight_on",
        "Torch off" to "flashlight_off", "Mute" to "mute", "Unmute" to "unmute", "Lock" to "lock", "Home" to "home",
        "Back" to "back", "Screenshot" to "screenshot", "Wi-Fi" to "wifi", "Bluetooth" to "bluetooth",
    )

    private fun openEditor(existing: Rule?) {
        // One editor at a time: the old one leaves, the new one rises in.
        for (i in 0 until editorHost.childCount) editorHost.removeAnimated(editorHost.getChildAt(i))
        val steps = existing?.actions?.toMutableList() ?: mutableListOf()
        lateinit var editor: View
        editor = detachedRow(host) {
            card(accentTop = Neo.ACCENT) {
                label(if (existing == null) "New routine" else "Edit routine")
                text("When I say…", 14f, Neo.TEXT, Neo.medium)
                val phraseIn = input("movie night, film time, मूवी नाइट")
                existing?.let { phraseIn.setText((it.trigger as Trigger.Phrase).phrases.joinToString(", ")) }
                muted("Several phrases? Separate them with commas. Any language or script.", 12)

                text("…do these steps, in order", 14f, Neo.TEXT, Neo.medium)
                val stepList = column().apply { smoothList() }
                val noSteps = muted("No steps yet — add one below.", 10)
                fun renumber() {
                    for (i in 0 until stepList.childCount) (stepList.getChildAt(i).tag as? TextView)?.text =
                        "${i + 1}  ${Describe.action(steps[i])}" + if (Risk.of(steps[i]).needsReview) "  · asks first" else ""
                    noSteps.visibility = if (steps.isEmpty()) View.VISIBLE else View.GONE
                }
                fun stepRow(a: Action): View {
                    val row = LinearLayout(host).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        background = Neo.box(Neo.SURFACE_2, Neo.STROKE, 1, host)
                        val p = Neo.dp(host, 10); setPadding(p, p / 2, p / 2, p / 2)
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Neo.dp(host, 6) }
                    }
                    val t = TextView(host).apply { setTextColor(Neo.TEXT); textSize = 14f; typeface = Neo.medium }
                    row.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
                    row.tag = t
                    fun icon(glyph: String, desc: String, onClick: () -> Unit) = row.addView(TextView(host).apply {
                        text = glyph; contentDescription = desc; setTextColor(Neo.MUTED); textSize = 16f; gravity = Gravity.CENTER
                        val p = Neo.dp(host, 10); setPadding(p, p / 2, p, p / 2)
                        setOnClickListener { onClick() }
                    })
                    icon("↑", "Move up") {
                        val i = stepList.indexOfChild(row)
                        if (i > 0) { steps.add(i - 1, steps.removeAt(i)); stepList.removeViewAt(i); stepList.addView(row, i - 1); renumber() }
                    }
                    icon("↓", "Move down") {
                        val i = stepList.indexOfChild(row)
                        if (i in 0 until steps.size - 1) { steps.add(i + 1, steps.removeAt(i)); stepList.removeViewAt(i); stepList.addView(row, i + 1); renumber() }
                    }
                    icon("✕", "Remove step") {
                        val i = stepList.indexOfChild(row)
                        if (i >= 0) { steps.removeAt(i); stepList.removeAnimated(row) { renumber() } }
                    }
                    t.text = Describe.action(a)
                    return row
                }
                fun addStep(a: Action) {
                    steps += a
                    val row = stepRow(a)
                    stepList.addView(row)
                    row.enter(riseDp = 6)
                    renumber()
                }
                steps.forEach { a -> stepList.addView(stepRow(a)) }
                renumber()

                label("Add a step", bottomDp = 8)
                val form = column().apply { smoothList() }
                chips(stepTypes, selected = -1) { i -> showForm(form, stepTypes[i], ::addStep) }

                text("Status", 14f, Neo.TEXT, Neo.medium)
                var enabled = existing?.enabled ?: true
                chips(listOf("On", "Paused"), if (enabled) 0 else 1) { enabled = it == 0 }
                val msg = muted("", 8).apply { visibility = View.GONE }
                fun say(t: String) { msg.text = t; if (msg.visibility != View.VISIBLE) { msg.visibility = View.VISIBLE; msg.enter(riseDp = 4) } }

                pop("Save routine", Style.PRIMARY, compact = true) {
                    val phrases = phraseIn.text.toString().split(',', '،').flatMap { RoutinePhrases.phrases(it) }.distinct()
                    when {
                        phrases.isEmpty() -> { say("Add the phrase you'll say."); return@pop }
                        steps.isEmpty() -> { say("Add at least one step."); return@pop }
                    }
                    val clash = phrases.firstOrNull { FastParser.parse(it) != null }
                    val rule = (existing ?: Rule(actions = steps.toList(), once = false))
                        .copy(trigger = Trigger.Phrase(phrases), actions = steps.toList(), once = false, enabled = enabled, description = "")
                    scope.launch {
                        g.ruleStore.save(rule)
                        Audit.record(Category.OTHER, "Saved routine \"${phrases.first()}\"", "${steps.size} steps", dedupeMs = 0)
                        host.toast(if (clash != null) "Saved. Note: “$clash” is also a normal command — the routine will run instead."
                            else "Saved. Say “${phrases.first()}” any time.")
                        editorHost.removeAnimated(editor)
                    }
                }
                pop("Test run", Style.LIGHT, compact = true) { testRun(steps.toList(), msg) }
                pop("Cancel", Style.SECONDARY, compact = true, bottomDp = 0) { editorHost.removeAnimated(editor) }
            }
        }
        editorHost.addView(editor)
        editor.enter()
        editor.post { editor.requestRectangleOnScreen(android.graphics.Rect(0, 0, editor.width, Neo.dp(host, 200))) }
    }

    /** The small form for one step type; [add] appends the step. */
    private fun showForm(form: LinearLayout, type: String, add: (Action) -> Unit) {
        val old = (0 until form.childCount).map { form.getChildAt(it) }
        val panel = detachedRow(host) {
            column {
                when (type) {
                    "Any command" -> {
                        val t = input("e.g. “youtube pe lofi search karo”")
                        muted("Anything Skynet understands instantly, even several steps (“open Spotify and play”).", 8)
                        pop("Add", Style.LIGHT, compact = true, bottomDp = 4) {
                            val parsed = FastParser.parse(t.text.toString())
                            if (parsed == null || parsed.trigger !is Trigger.Now) host.toast("Couldn't understand that as a step. Try a simpler command.")
                            else parsed.actions.forEach(add).also { t.setText("") }
                        }
                    }
                    "Open app" -> {
                        val t = input("App name (any language)")
                        addButton(add) { t.text.toString().trim().takeIf { it.isNotEmpty() }?.let { Action.OpenApp(it) }.also { t.setText("") } }
                    }
                    "Search in app" -> {
                        val app = input("App (YouTube, Spotify…)")
                        val q = input("Search for")
                        addButton(add) {
                            val a = app.text.toString().trim(); val s = q.text.toString().trim()
                            if (a.isEmpty() || s.isEmpty()) null else Action.OpenApp(a, s).also { q.setText("") }
                        }
                    }
                    "Media" -> chips(listOf("Play", "Pause", "Next", "Previous", "Stop"), -1) { i ->
                        add(Action.Media(listOf("play", "pause", "next", "previous", "stop")[i]))
                    }
                    "Volume" -> {
                        var level = 8
                        slider("Volume level", 8f, 0f, 15f, 1f, { "%.0f / 15".format(it) }) { level = it.toInt() }
                        addButton(add) { Action.SystemCmd("volume_level_$level") }
                    }
                    "System" -> chips(systemChoices.map { it.first }, -1) { i -> add(Action.SystemCmd(systemChoices[i].second)) }
                    "Tap" -> {
                        val t = input("Text of the button to tap")
                        addButton(add) { t.text.toString().trim().takeIf { it.isNotEmpty() }?.let { Action.Tap(it) }.also { t.setText("") } }
                    }
                    "Type" -> {
                        val t = input("Text to type")
                        var submit = false
                        chips(listOf("Just type", "Type and press Enter"), 0) { submit = it == 1 }
                        addButton(add) { t.text.toString().takeIf { it.isNotBlank() }?.let { Action.TypeText(it, submit) }.also { t.setText("") } }
                    }
                    "Say" -> {
                        val t = input("What Skynet should say")
                        addButton(add) { t.text.toString().trim().takeIf { it.isNotEmpty() }?.let { Action.Speak(it) }.also { t.setText("") } }
                    }
                    "Notify" -> {
                        val t = input("Notification text")
                        addButton(add) { t.text.toString().trim().takeIf { it.isNotEmpty() }?.let { Action.Notify(it) }.also { t.setText("") } }
                    }
                    "Message" -> {
                        val to = input("To (name or alias)")
                        val body = input("Message")
                        muted("Skynet reads it back and asks before sending.", 8)
                        addButton(add) {
                            val w = to.text.toString().trim(); val b = body.text.toString().trim()
                            if (w.isEmpty() || b.isEmpty()) null else Action.SendMessage(listOf(w), b).also { body.setText("") }
                        }
                    }
                    "Call" -> {
                        val to = input("Who (name or alias)")
                        muted("Skynet asks before calling.", 8)
                        addButton(add) { to.text.toString().trim().takeIf { it.isNotEmpty() }?.let { Action.Call(it) }.also { to.setText("") } }
                    }
                }
            }
        }
        old.forEach { form.removeAnimated(it) }
        form.addView(panel)
        panel.enter(delayMs = if (old.isNotEmpty()) Motion.SHORT / 2 else 0, riseDp = 6)
    }

    /** "Add step" button: [make] returns the step, or null when the form isn't filled in yet. */
    private fun LinearLayout.addButton(add: (Action) -> Unit, make: () -> Action?) {
        pop("Add step", Style.LIGHT, compact = true, bottomDp = 4) { make()?.let(add) }
    }
}
