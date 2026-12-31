/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import com.skynet.jarvis.ui.neo.kicker
import com.skynet.jarvis.ui.neo.Tokens.Type
import com.skynet.jarvis.ui.neo.emptyState
import com.skynet.jarvis.ui.neo.pagedList
import android.view.View
import android.widget.LinearLayout
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.core.MemoryStore
import com.skynet.jarvis.rules.Describe
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.RuleControl
import com.skynet.jarvis.rules.Trigger
import com.skynet.jarvis.suggest.SuggestionEngine
import com.skynet.jarvis.ui.MainActivity
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.NeoPopButton.Style
import com.skynet.jarvis.ui.neo.card
import com.skynet.jarvis.ui.neo.chips
import com.skynet.jarvis.ui.neo.column
import com.skynet.jarvis.ui.neo.divider
import com.skynet.jarvis.ui.neo.h1
import com.skynet.jarvis.ui.neo.label
import com.skynet.jarvis.ui.neo.muted
import com.skynet.jarvis.ui.neo.pop
import com.skynet.jarvis.ui.neo.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Memory (FR-18): everything Skynet remembers about you, on this phone — inspect it, correct it, delete
 * it. Nicknames, places, routines and automations, receipts, the access history, learned habits and
 * your custom gestures. Every delete asks first.
 */
class MemoryScreen(host: MainActivity) : Screen(host) {
    private val m: MemoryStore get() = g.memoryStore
    private val stamp = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())

    override fun build(root: LinearLayout): Unit = with(root) {
        kicker("Your data")
        h1("Memory")
        muted("What Skynet remembers, all on this phone. Correct anything, or delete it.", 18)
        people(this)
        places(this)
        rules(this)
        skills(this)
        receipts(this)
        access(this)
        habits(this)
        card {
            label("Custom gestures")
            muted("Your recorded gestures and what each one does live in the gesture map.", 10)
            pop("Open gesture map", Style.SECONDARY, compact = true, bottomDp = 0) { host.openGestures() }
        }
    }

    /** A row: title, subtitle, then its action chips; divider below. */
    private fun LinearLayout.item(title: String, subtitle: String?, actions: List<Pair<String, (View) -> Unit>>): View =
        column {
            text(title, Type.LEAD, Neo.TEXT, Neo.medium, bottomDp = 2)
            subtitle?.let { muted(it, 6) }
            val me = this
            chips(actions.map { it.first }, selected = -1) { i -> actions[i].second(me) }
            divider()
        }

    private fun ask(title: String, what: String, then: () -> Unit) = host.confirm(title, what, "Delete", then)

    // ── people ──

    private fun people(root: LinearLayout) = root.card(accentTop = Neo.ACCENT) {
        label("Nicknames")
        muted("Who “mom”, “boss” or “bhai” means. Change the contact or delete the nickname.", 10)
        val list = column().apply { smoothList() }
        fun refresh() {
            scope.launch {
                val all = m.aliases()
                list.removeAllViews()
                if (all.isEmpty()) list.emptyState("None saved. Add them in Setup → People.")
                all.forEach { a ->
                    list.item("${a.alias}  →  ${a.displayName}", "number ending ${a.phone.filter(Char::isDigit).takeLast(4)}", listOf(
                        "Change contact" to { _ ->
                            host.pickContact { c -> scope.launch { m.retargetAlias(a.alias, c); host.toast("${a.alias} → ${c.name}"); refresh() } }
                        },
                        "Delete" to { row ->
                            ask("Delete nickname “${a.alias}”?", "Skynet will look the name up in your contacts again.") {
                                list.removeAnimated(row); scope.launch { m.deleteAlias(a.alias) }
                            }
                        },
                    ))
                }
            }
        }
        refresh()
    }

    // ── places ──

    private fun places(root: LinearLayout) = root.card {
        label("Saved places")
        muted("Rename a place, fix its UPI ID, or delete it (its arrival trigger stops).", 10)
        val list = column().apply { smoothList() }
        fun refresh() {
            scope.launch {
                val all = m.places()
                list.removeAllViews()
                if (all.isEmpty()) list.emptyState("None saved. Add them in Setup → Places.")
                all.forEach { p ->
                    list.item(p.name, p.upiId?.let { "UPI $it" + (p.payeeName?.let { n -> " · $n" } ?: "") } ?: "No UPI ID", listOf(
                        "Rename" to { _ ->
                            scope.launch {
                                val to = askText("Rename “${p.name}”", p.name, "New name") ?: return@launch
                                if (m.renamePlace(p.name, to)) refresh() else host.toast("That name is empty or already used")
                            }
                        },
                        "Edit UPI ID" to { _ ->
                            scope.launch {
                                val upi = askText("UPI ID for “${p.name}”", p.upiId.orEmpty(), "store@ybl (empty = none)") ?: return@launch
                                if (m.setPlaceUpi(p.name, upi)) refresh() else host.toast("That doesn't look like a UPI ID (name@bank)")
                            }
                        },
                        "Delete" to { row ->
                            ask("Delete place “${p.name}”?", "Automations that trigger on arriving there stop firing.") {
                                list.removeAnimated(row); scope.launch { m.deletePlace(p.name) }
                            }
                        },
                    ))
                }
            }
        }
        refresh()
    }

    // ── routines and automations ──

    private fun rules(root: LinearLayout) = root.card {
        label("Routines & automations")
        muted("Pause, preview or delete. Create and edit them on the Rules tab.", 10)
        val list = column().apply { smoothList() }
        val rows = KeyedRows<Rule>(list, { it.id }) { r -> ruleRow(list, r) }
        val empty = emptyState("None yet.")
        scope.launch {
            m.rules.observe().collect { all ->
                rows.submit(all)
                empty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
            }
        }
        pop("Open Rules", Style.SECONDARY, compact = true, bottomDp = 0) { host.go(MainActivity.TAB_RULES) }
    }

    private fun ruleRow(list: LinearLayout, r: Rule): View = detachedRow(host) {
        column {
            val kind = if (r.trigger is Trigger.Phrase) "Routine" else "Automation"
            label("$kind${if (r.enabled) "" else " · paused"}", if (r.enabled) Neo.MUTED else Neo.SUBTLE, bottomDp = 2)
            text(if (r.trigger is Trigger.Phrase) "“${RuleControl.name(r)}”" else Describe.rule(r), 15f,
                if (r.enabled) Neo.TEXT else Neo.MUTED, Neo.medium, bottomDp = 6)
            ruleControls(this, list, this, r)
            divider()
        }
    }

    // ── skills (FR-39, FR-40) ──

    private fun skills(root: LinearLayout) = root.card {
        label("Skills")
        muted("Things Skynet learned to do in your apps, from a finished task or from “watch me”. They replay " +
            "without the AI, each step checked; if the screen changed, the AI takes over from there. Passwords " +
            "and what you typed are never stored.", 10)
        // FR-42: skills can grow; built a page at a time (app headings count as rows).
        val render = pagedList<Any>(pageSize = 15, empty = "None yet. Say “watch me”, do something once, then say “done”.") { item ->
            if (item is String) label(item, Neo.ACCENT, bottomDp = 4) else skillRow(this, item as com.skynet.jarvis.skills.Skill)
        }
        fun refresh(all: Map<String, List<com.skynet.jarvis.skills.Skill>>) =
            render(all.flatMap { (app, skills) -> listOf<Any>(app) + skills })
        scope.launch { m.skills?.store?.skills?.collect { refresh(m.skillsByApp()) } ?: refresh(emptyMap()) }
    }

    private fun skillRow(list: LinearLayout, s: com.skynet.jarvis.skills.Skill) {
        val stats = buildList {
            add("${s.steps.size} steps")
            add("✓ ${s.successCount}  ✗ ${s.failCount}")
            add(if (s.lastUsed > 0) "used ${stamp.format(Date(s.lastUsed))}" else "not used yet")
            if (s.benched) add("paused: kept failing")
            if (s.source == com.skynet.jarvis.skills.Skill.SOURCE_DEMO) add("from watch me")
        }.joinToString(" · ")
        list.item("“${s.name}”", stats, listOf(
            "Preview" to { _ ->
                val steps = s.steps.mapIndexed { i, st -> "${i + 1}. ${st.label(s.slots.associateWith { "{$it}" })}" }.joinToString("\n")
                val lessons = if (s.lessons.isEmpty()) "" else "\n\nLessons:\n" + s.lessons.joinToString("\n") { "• $it" }
                host.confirm("“${s.name}”", steps + lessons, "OK") {}
            },
            "Rename" to { _ ->
                scope.launch {
                    val to = askText("Rename skill", s.name, "What you say to run it ({q} = a blank)") ?: return@launch
                    if (!m.renameSkill(s.id, to)) host.toast("The name can't be empty")
                }
            },
            "Delete" to { row ->
                ask("Delete skill “${s.name}”?", "Skynet will use the AI for this again (and may relearn it).") {
                    list.removeAnimated(row); m.deleteSkill(s.id)
                }
            },
        ))
    }

    // ── receipts ──

    private fun receipts(root: LinearLayout) = root.card {
        label("Receipts")
        val count = muted("", 10)
        scope.launch {
            m.receipts.updates.collect { all ->
                count.text = if (all.isEmpty()) "No receipts." else "${all.size} receipt(s), newest ${stamp.format(Date(all.first().startedAt))}. Kept 30 days, at most 200."
            }
        }
        chips(listOf("Open receipts", "Clear all"), selected = -1) { i ->
            if (i == 0) host.openReceipts()
            else ask("Clear all receipts?", "Deletes every receipt on this phone.") { m.clearReceipts() }
        }
    }

    // ── access history ──

    private fun access(root: LinearLayout) = root.card {
        label("Access history")
        muted("Each time Skynet touched your data. Delete single entries or all of it. Kept 90 days.", 10)
        if (!Audit.ready) emptyState("Not available yet.")
        else {
            // FR-42: up to 200 entries, built 15 at a time.
            val render = pagedList<com.skynet.jarvis.audit.AuditEntry>(pageSize = 15, empty = "Nothing recorded.") { e ->
                val list = this
                val cat = runCatching { Category.valueOf(e.category) }.getOrDefault(Category.OTHER)
                item(e.what + (e.detail?.let { " — $it" } ?: ""), "${cat.label} · ${stamp.format(Date(e.time))}", listOf(
                    "Delete" to { row -> ask("Delete this entry?", e.what) { list.removeAnimated(row); scope.launch { m.deleteAccess(e.id) } } },
                ))
            }
            scope.launch { Audit.dao().observe(200).collect { render(it) } }
        }
        pop("Clear access history", Style.SECONDARY, compact = true, bottomDp = 0) {
            ask("Clear the whole access history?", "Deletes every entry. New accesses are still recorded.") { scope.launch { m.clearAccess() } }
        }
    }

    // ── learned habits ──

    private fun habits(root: LinearLayout) = root.card {
        label("Learned habits")
        muted("What Skynet noted to suggest things (commands you gave it, routines you said, events like arriving home). " +
            "Message text, typing and payments are never noted.", 10)
        // FR-42: a page at a time; older entries are one "Show more" away (they used to be unreachable past 40).
        val render = pagedList<com.skynet.jarvis.suggest.LogEntry>(pageSize = 20, empty = "Nothing learned yet.") { e ->
            val list = this
            item(MemoryStore.habitLabel(e), stamp.format(Date(e.t)), listOf(
                "Delete" to { row ->
                    ask("Forget this?", MemoryStore.habitLabel(e)) {
                        list.removeAnimated(row); scope.launch(Dispatchers.IO) { m.deleteHabit(e) }
                    }
                },
            ))
        }
        fun refresh() {
            scope.launch { render(withContext(Dispatchers.IO) { m.habits() }) }
        }
        refresh()
        val blocked = SuggestionEngine.neverCount()
        if (blocked > 0) pop("Show $blocked blocked suggestion(s) again", Style.SECONDARY, compact = true) {
            SuggestionEngine.resetNever(); host.toast("Blocked suggestions can appear again")
        }
        pop("Forget everything learned", Style.SECONDARY, compact = true, bottomDp = 0) {
            ask("Forget learned habits?", "Deletes Skynet's on-device activity log used for suggestions. Your rules and routines stay.") {
                scope.launch(Dispatchers.IO) { m.clearHabits(); withContext(Dispatchers.Main) { refresh() } }
            }
        }
    }
}
