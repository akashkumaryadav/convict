/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import com.skynet.jarvis.ui.neo.Tokens.Type
import android.view.View
import android.widget.LinearLayout
import com.skynet.jarvis.exec.PreviewVerdict
import com.skynet.jarvis.exec.RulePreview
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.RuleControl
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.chips
import com.skynet.jarvis.ui.neo.column
import com.skynet.jarvis.ui.neo.enter
import com.skynet.jarvis.ui.neo.exit
import com.skynet.jarvis.ui.neo.label
import com.skynet.jarvis.ui.neo.muted
import com.skynet.jarvis.ui.neo.status
import com.skynet.jarvis.ui.neo.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** FR-23: the dry-run panel. Each step, what it should change, and whether it runs, asks, needs an unlock or is blocked. */
fun LinearLayout.previewPanel(p: RulePreview) {
    removeAllViews()
    label("Preview · nothing runs", Neo.ACCENT, bottomDp = 8)
    if (p.paused) status(null, "Paused: it won't run until you resume it.", 8)
    p.steps.forEachIndexed { i, s ->
        val ok = when (s.verdict) { PreviewVerdict.RUNS -> true; PreviewVerdict.BLOCKED -> false; else -> null }
        status(ok, "${i + 1}  ${s.label}  ·  ${s.verdict.label}", 2)
        val notes = buildList {
            if (s.expected != "—") add("expect: ${s.expected}")
            if (s.checksScreen) add("checks the screen when it runs")
            s.blocker?.let { add(it) }
        }
        muted(notes.joinToString("  ·  ").ifEmpty { " " }, 8).setPadding(Neo.dp(context, 22), 0, 0, 0)
    }
    when {
        p.blockers.isNotEmpty() -> text("Fix first: " + p.blockers.joinToString(" "), Type.SMALL, Neo.CRIT_TEXT, bottomDp = 0)
        p.asksFirst -> muted("Steps marked “would ask first” read back and wait for your yes.", 0)
        else -> muted("Ready: every step can run as things are now.", 0)
    }
}

/**
 * Pause / Resume, Preview and Delete for one routine or automation (FR-23), plus [extra] actions.
 * Delete asks first. Changes go through [RuleControl] (alarms follow, access log notes it).
 */
fun Screen.ruleControls(parent: LinearLayout, list: LinearLayout, card: View, r: Rule, extra: List<Pair<String, () -> Unit>> = emptyList()) {
    val panel = parent.column().apply { visibility = View.GONE; smoothList() }
    val names = listOf(if (r.enabled) "Pause" else "Resume", "Preview") + extra.map { it.first } + "Delete"
    parent.chips(names, selected = -1) { i ->
        when (i) {
            0 -> scope.launch {
                g.ruleControl.setEnabled(r, !r.enabled)
                host.toast(if (r.enabled) "Paused: it won't run until you resume it" else "Resumed")
            }
            1 -> if (panel.visibility == View.VISIBLE) panel.exit(sinkDp = 0) { panel.visibility = View.GONE }
                else scope.launch {
                    val p = withContext(Dispatchers.Default) { g.coordinator.preview(r) }
                    panel.previewPanel(p)
                    panel.enter(riseDp = 6)
                }
            names.lastIndex -> host.confirm("Delete this ${RuleControl.kind(r)}?", "“${RuleControl.name(r)}”\n\nIt stops for good. You can pause it instead.", "Delete") {
                list.removeAnimated(card)
                scope.launch { g.ruleControl.delete(r) }
            }
            else -> extra[i - 2].second()
        }
    }
}
