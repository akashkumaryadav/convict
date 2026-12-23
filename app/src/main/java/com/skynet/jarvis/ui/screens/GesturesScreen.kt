/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.gestures.GestureActions
import com.skynet.jarvis.gestures.GestureCommands
import com.skynet.jarvis.gestures.GestureKind
import com.skynet.jarvis.gestures.GestureMap
import com.skynet.jarvis.gestures.GestureMapping
import com.skynet.jarvis.gestures.GestureTarget
import com.skynet.jarvis.gestures.MapScope
import com.skynet.jarvis.gestures.TargetType
import com.skynet.jarvis.ui.MainActivity
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.NeoPopButton
import com.skynet.jarvis.ui.neo.NeoPopButton.Style
import com.skynet.jarvis.ui.neo.card
import com.skynet.jarvis.ui.neo.chips
import com.skynet.jarvis.ui.neo.column
import com.skynet.jarvis.ui.neo.h1
import com.skynet.jarvis.ui.neo.label
import com.skynet.jarvis.ui.neo.muted
import com.skynet.jarvis.ui.neo.pop
import com.skynet.jarvis.ui.neo.status
import com.skynet.jarvis.ui.neo.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Gesture map editor: what each gesture does globally and per app (app beats global beats default).
 * Targets are built-ins or any command phrase, run through the normal command pipeline.
 */
class GesturesScreen(
    host: MainActivity,
    private val preselect: GestureKind? = null,
    preselectPkg: String? = null,
) : Screen(host) {
    /** null = Global. */
    private var scopePkg: String? = preselectPkg?.takeIf { it != host.packageName && it != "unknown" }
    private val actions by lazy { GestureActions(host.applicationContext) }
    private lateinit var body: LinearLayout
    private val labels = HashMap<String, String>()
    private var autoOpened = false

    override fun build(root: LinearLayout): Unit = with(root) {
        GestureMap.load(host)
        label("Gestures")
        h1("Gesture map")
        muted("Pick what each hand gesture does — everywhere, or only inside one app. " +
            "An app's own choice beats Global; anything unset uses the default.", 16)
        pop("← Back", Style.SECONDARY, compact = true) { host.onBackPressedDispatcher.onBackPressed() }
        body = column()
        render()
    }

    private fun appLabel(pkg: String): String = labels.getOrPut(pkg) {
        runCatching {
            val pm = host.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
    }

    private fun render() {
        body.removeAllViews()
        val map = GestureMap.current
        body.scopeCard(map)
        body.sensitivityCard()
        GestureKind.entries.forEach { body.gestureCard(it, map) }
        body.card(accentTop = Neo.CRIT) {
            label("Reset")
            muted("Back to the built-in gestures: swipe = next/back, knob = volume, pinch = play/pause, " +
                "✌ = screenshot, 👍 = confirm, 👎 = cancel, fist = exit.")
            pop("Reset everything to defaults", Style.DANGER, compact = true, bottomDp = 0) {
                host.confirm("Reset all gestures?", "Removes every global and per-app mapping.", "Reset") {
                    GestureMap.resetAll(host); scopePkg = null; render()
                }
            }
        }
        if (preselect != null && !autoOpened) {
            autoOpened = true
            body.post { pickTarget(preselect) }
        }
    }

    // ───────────────────────── scope ─────────────────────────
    private fun LinearLayout.scopeCard(map: GestureMapping) = card(accentTop = Neo.ACCENT) {
        label("Scope")
        val pkgs = (map.apps.keys + listOfNotNull(scopePkg)).distinct().sortedBy { appLabel(it).lowercase() }
        val options = listOf("Global") + pkgs.map(::appLabel) + "+ App…"
        val selected = scopePkg?.let { pkgs.indexOf(it) + 1 } ?: 0
        chips(options, selected) { i ->
            when (i) {
                0 -> { scopePkg = null; render() }
                options.lastIndex -> pickApp()
                else -> { scopePkg = pkgs[i - 1]; render() }
            }
        }
        val pkg = scopePkg
        if (pkg == null) {
            muted("Editing the global map — used in every app unless that app has its own choice.", 0)
        } else {
            muted("Editing ${appLabel(pkg)} ($pkg). Unset gestures fall back to Global.")
            pop("Reset this app", Style.SECONDARY, compact = true, bottomDp = 0) {
                GestureMap.resetScope(host, pkg); render()
            }
        }
    }

    private fun pickApp() {
        scope.launch {
            val apps = withContext(Dispatchers.Default) {
                val pm = host.packageManager
                pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
                    .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                    .filter { it.first != host.packageName }
                    .distinctBy { it.first }
                    .sortedBy { it.second.lowercase() }
            }
            apps.forEach { (p, l) -> labels[p] = l }
            AlertDialog.Builder(host, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Gestures for which app?")
                .setItems(apps.map { it.second }.toTypedArray()) { _, i -> scopePkg = apps[i].first; render() }
                .setNegativeButton("Cancel") { _, _ -> render() }
                .show()
        }
    }

    // ───────────────────────── sensitivity ─────────────────────────
    private fun LinearLayout.sensitivityCard() = card {
        label("Sensitivity")
        chips(listOf("Strict", "Normal", "Relaxed"), g.prefs.gestureSensitivity) { g.prefs.gestureSensitivity = it }
        muted("Strict = longer holds, bigger swipes, fewer accidents. Relaxed = snappier. " +
            "Applies next time gesture mode starts.", 0)
    }

    // ───────────────────────── one gesture ─────────────────────────
    private fun LinearLayout.gestureCard(kind: GestureKind, map: GestureMapping) =
        card(accentTop = if (kind == preselect) Neo.ACCENT else null) {
            text("${kind.emoji}  ${kind.label}", 17f, Neo.TEXT, Neo.heading, caps = true, tracking = 0.06f, bottomDp = 2)
            muted(kind.how + if (kind.needsArm) " · after arming (hold open palm)" else "", 10)
            val pkg = scopePkg
            val r = map.resolve(kind, pkg)
            val origin = when (r.scope) {
                MapScope.APP -> "set for this app"
                MapScope.GLOBAL -> if (pkg == null) "set globally" else "from Global"
                MapScope.DEFAULT -> "default"
            }
            status(if (r.target.type == TargetType.NONE) null else true, "${r.target.label}  ·  $origin", 4)
            if (r.target.type == TargetType.COMMAND) {
                val note = muted("", 4)
                val text = r.target.command.orEmpty()
                GestureCommands.cached(text)?.let { note.text = describeAnalysis(it) } ?: scope.launch {
                    note.text = "Checking…"
                    note.text = describeAnalysis(GestureCommands.prepare(text))
                }
            }
            val explicit = map.at(pkg, kind) != null
            buttons(
                "Change" to { pickTarget(kind) },
                "Test" to { test(kind) },
                if (explicit) (if (pkg == null) "Default" else "Use global") to {
                    GestureMap.set(host, pkg, kind, null); render()
                } else null,
            )
        }

    private fun describeAnalysis(a: com.skynet.jarvis.brain.Analysis): String = when {
        a.rule == null -> "Not understood (${a.source}) — try rephrasing, e.g. “open YouTube”."
        GestureCommands.outbound(a) -> "Understood: ${a.description} · asks before running (👍 or notification)"
        else -> "Understood: ${a.description} · ${a.source}, ${a.millis} ms"
    }

    private fun LinearLayout.buttons(vararg items: Pair<String, () -> Unit>?) {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        items.filterNotNull().forEachIndexed { i, (label, onClick) ->
            val b = NeoPopButton(context, label, if (i == 0) Style.PRIMARY else Style.SECONDARY, compact = true)
            b.setOnClickListener { onClick() }
            row.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) leftMargin = Neo.dp(context, 8)
            })
        }
        addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    // ───────────────────────── pickers ─────────────────────────
    private fun pickTarget(kind: GestureKind) {
        val knob = kind == GestureKind.KNOB_CW || kind == GestureKind.KNOB_CCW
        // Knob steps repeat quickly, so list the targets that make sense per step first.
        val types = TargetType.entries.sortedBy { if (knob && !it.rotary) 1 else 0 }
        val where = scopePkg?.let { appLabel(it) } ?: "everywhere"
        AlertDialog.Builder(host, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("${kind.emoji} ${kind.label} — $where")
            .setItems(types.map { it.label }.toTypedArray()) { _, i ->
                val t = types[i]
                if (t == TargetType.COMMAND) askCommand(kind) else save(kind, GestureTarget.of(t))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun askCommand(kind: GestureKind) {
        val current = GestureMap.current.at(scopePkg, kind)?.command.orEmpty()
        val input = EditText(host).apply {
            hint = "e.g. open YouTube · torch on · call papa"
            setText(current)
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(Neo.TEXT); setHintTextColor(Neo.FAINT)
            val p = Neo.dp(host, 20); setPadding(p, p, p, p)
        }
        AlertDialog.Builder(host, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("${kind.emoji} ${kind.label} runs…")
            .setMessage("Any command you could say to Skynet. Messages, calls and payments always ask first.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isNotEmpty()) save(kind, GestureTarget.command(text))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun save(kind: GestureKind, target: GestureTarget) {
        GestureMap.set(host, scopePkg, kind, target)
        render()
    }

    /** Runs the mapping that would fire. Screen actions wait 3 s so you can switch to the target app. */
    private fun test(kind: GestureKind) {
        val target = GestureMap.resolve(kind, scopePkg).target
        val delayMs = if (target.type.screen) 3_000L else 0L
        if (delayMs > 0) host.toast("Running “${target.label}” in 3 s — switch to ${scopePkg?.let(::appLabel) ?: "the app"} now")
        g.scope.launch(Dispatchers.Main) {
            delay(delayMs)
            // After the delay, act on the real app in front; instant tests use the scope being edited.
            val pkg = if (delayMs > 0) actions.foregroundApp() else scopePkg ?: actions.foregroundApp()
            val plan = actions.plan(kind, pkg)
            DebugLog.log("GESTURE", "[test] ${kind.label} in $pkg → ${plan.description}")
            plan.run()
        }
    }
}
