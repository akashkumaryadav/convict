/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import android.text.InputType
import android.widget.LinearLayout
import com.skynet.jarvis.rules.Describe
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.Trigger
import com.skynet.jarvis.ui.MainActivity
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.NeoPopButton.Style
import com.skynet.jarvis.ui.neo.card
import com.skynet.jarvis.ui.neo.chips
import com.skynet.jarvis.ui.neo.column
import com.skynet.jarvis.ui.neo.h1
import com.skynet.jarvis.ui.neo.input
import com.skynet.jarvis.ui.neo.label
import com.skynet.jarvis.ui.neo.muted
import com.skynet.jarvis.ui.neo.pop
import com.skynet.jarvis.ui.neo.text
import kotlinx.coroutines.launch

class RulesScreen(host: MainActivity) : Screen(host) {
    private val examples = listOf(
        "If mom messages today, reply I'll call you at 8",
        "Papa ko call karna jab meri call khatam ho",
        "Har roz subah 7 baje Rahul aur Priya ko good morning bhejo",
        "Alert me if I spend more than 3000 on food this week",
    )

    override fun build(root: LinearLayout): Unit = with(root) {
        label("Automations")
        h1("Rules")
        muted("Describe what should happen — in English, Hindi or Hinglish.", 18)

        card(accentTop = Neo.ACCENT) {
            label("New automation")
            val q = input("When … then …", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
            chips(examples.map { it.take(28) + "…" }, selected = -1) { q.setText(examples[it]) }
            val preview = column()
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
                }
            }
        }

        label("Active", bottomDp = 10)
        val list = column()
        scope.launch {
            g.ruleStore.observe().collect { rules ->
                list.removeAllViews()
                if (rules.isEmpty()) list.muted("No automations yet.")
                rules.forEach { r -> list.ruleCard(r) }
            }
        }
    }

    private fun LinearLayout.explainFailure(source: String) =
        muted(if (source == "LLM not installed") "That needs the on-device brain — Setup → Models." else "Couldn't understand that. Try rephrasing.")

    private fun LinearLayout.ruleCard(r: Rule) = card {
        label(Describe.trigger(r.trigger), Neo.MUTED)
        text(r.actions.joinToString("\n") { "→  " + Describe.action(it) }, 15f, Neo.TEXT, Neo.medium, bottomDp = 8)
        val tags = buildList {
            add(if (r.once) "Runs once" else "Repeats")
            r.validFor?.let { add("Valid $it") }
            if (r.trigger is Trigger.Time) add("Scheduled")
        }
        muted(tags.joinToString("  ·  "), 10)
        pop("Delete", Style.SECONDARY, compact = true, bottomDp = 0) {
            scope.launch { g.ruleStore.delete(r.id); g.scheduler.cancel(r.id) }
        }
    }
}
