/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import com.skynet.jarvis.ui.neo.kicker
import com.skynet.jarvis.ui.neo.Tokens.Type
import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.camera.view.PreviewView
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.gestures.Consistency
import com.skynet.jarvis.gestures.CustomGesture
import com.skynet.jarvis.gestures.CustomGestureStore
import com.skynet.jarvis.gestures.CustomKind
import com.skynet.jarvis.gestures.CustomMath
import com.skynet.jarvis.gestures.GestureActions
import com.skynet.jarvis.gestures.GestureCommands
import com.skynet.jarvis.gestures.GestureConfig
import com.skynet.jarvis.gestures.GestureKind
import com.skynet.jarvis.gestures.GestureMap
import com.skynet.jarvis.gestures.GestureMapping
import com.skynet.jarvis.gestures.GesturePlan
import com.skynet.jarvis.gestures.GestureService
import com.skynet.jarvis.gestures.GestureTarget
import com.skynet.jarvis.gestures.HandTracker
import com.skynet.jarvis.gestures.MapScope
import com.skynet.jarvis.gestures.P
import com.skynet.jarvis.gestures.Pose
import com.skynet.jarvis.gestures.Poses
import com.skynet.jarvis.gestures.Resolved
import com.skynet.jarvis.gestures.SeqMath
import com.skynet.jarvis.gestures.SequenceRecorder
import com.skynet.jarvis.gestures.Stroke
import com.skynet.jarvis.gestures.StrokeTracker
import com.skynet.jarvis.gestures.TargetType
import com.skynet.jarvis.ui.MainActivity
import com.skynet.jarvis.ui.debug.LandmarkOverlay
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.NeoPopButton
import com.skynet.jarvis.ui.neo.NeoPopButton.Style
import com.skynet.jarvis.ui.neo.card
import com.skynet.jarvis.ui.neo.chips
import com.skynet.jarvis.ui.neo.column
import com.skynet.jarvis.ui.neo.h1
import com.skynet.jarvis.ui.neo.label
import com.skynet.jarvis.ui.neo.mono
import com.skynet.jarvis.ui.neo.muted
import com.skynet.jarvis.ui.neo.pop
import com.skynet.jarvis.ui.neo.spacer
import com.skynet.jarvis.ui.neo.status
import com.skynet.jarvis.ui.neo.text
import com.skynet.jarvis.ui.neo.breathe
import com.skynet.jarvis.ui.neo.enter
import com.skynet.jarvis.ui.neo.enterChildren
import android.view.View
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections

/**
 * Gesture map editor: what each gesture does globally and per app (app beats global beats default).
 * Targets are built-ins or any command phrase, run through the normal command pipeline.
 * Also records your own gestures (hand poses and drawn motions) — see [CustomGesture].
 */
class GesturesScreen(
    host: MainActivity,
    private val preselect: GestureKind? = null,
    preselectPkg: String? = null,
    /** Open this recorded gesture's own action picker (Debug's "Assign"). */
    private val preselectCustom: String? = null,
) : Screen(host) {
    /** null = Global. */
    private var scopePkg: String? = preselectPkg?.takeIf { it != host.packageName && it != "unknown" }
    private val actions by lazy { GestureActions(host.applicationContext) }
    private lateinit var body: LinearLayout
    private val labels = HashMap<String, String>()
    private var autoOpened = false

    // Recorder state (camera is only open while recording).
    private var tracker: HandTracker? = null
    private var recJob: Job? = null
    private var restartService = false
    @Volatile private var sink: ((List<P>?, Long) -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onHide() = stopRecorder()

    override fun build(root: LinearLayout): Unit = with(root) {
        GestureMap.load(host)
        CustomGestureStore.load(host)
        kicker("Gestures")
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
        body.customSection()
        GestureKind.entries.forEach { body.gestureCard(it, map) }
        body.card(accentTop = Neo.CRIT) {
            label("Reset")
            muted("Back to the built-in gestures: swipe left = back, right = forward, knob / air circle = volume, pinch = play/pause, " +
                "✌ = screenshot, 👍 = confirm, 👎 = cancel, fist = exit.")
            pop("Reset everything to defaults", Style.DANGER, compact = true, bottomDp = 0) {
                host.confirm("Reset all gestures?", "Removes every global and per-app mapping.", "Reset") {
                    GestureMap.resetAll(host); scopePkg = null; render()
                }
            }
        }
        if (!autoOpened) {
            val custom = preselectCustom?.let(CustomGestureStore::byId)
            if (custom != null) { autoOpened = true; body.post { pickTarget(slot(custom)) } }
            else if (preselect != null) { autoOpened = true; body.post { pickTarget(preselect) } }
        }
    }

    // ───────────────────────── scope ─────────────────────────
    private fun LinearLayout.scopeCard(map: GestureMapping) = card(accentTop = Neo.ACCENT) {
        label("Scope")
        val pkgs = (map.appScopes + listOfNotNull(scopePkg)).distinct().sortedBy { appLabel(it).lowercase() }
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
            text("${kind.emoji}  ${kind.label}", Type.TITLE, Neo.TEXT, Neo.heading, caps = true, tracking = 0.06f, bottomDp = 2)
            muted(kind.how + if (kind.needsArm) " · after arming (hold open palm)" else "", 10)
            mappingBlock(slot(kind))
        }

    /** What a slot does in the scope being edited + Change / Test / reset buttons. */
    private fun LinearLayout.mappingBlock(slot: Slot) {
        val pkg = scopePkg
        val r = slot.resolve(pkg)
        val origin = when (r.scope) {
            MapScope.APP -> "set for this app"
            MapScope.GLOBAL -> if (pkg == null) "set globally" else "from Global"
            MapScope.DEFAULT -> if (slot.custom) "not mapped yet" else "default"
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
        val explicit = slot.at(pkg) != null
        buttons(
            "Change" to { pickTarget(slot) },
            "Test" to { test(slot) },
            if (explicit) (if (pkg == null) (if (slot.custom) "Clear" else "Default") else "Use global") to {
                slot.set(pkg, null); render()
            } else null,
        )
    }

    /** A mappable gesture — built-in or recorded — so both share one editor. */
    private class Slot(
        val title: String,
        val rotary: Boolean,
        val custom: Boolean,
        val at: (String?) -> GestureTarget?,
        val resolve: (String?) -> Resolved,
        val set: (String?, GestureTarget?) -> Unit,
        val plan: (String) -> GesturePlan,
    )

    private fun slot(kind: GestureKind) = Slot(
        "${kind.emoji} ${kind.label}",
        kind == GestureKind.KNOB_CW || kind == GestureKind.KNOB_CCW || kind == GestureKind.CIRCLE_CW || kind == GestureKind.CIRCLE_CCW, false,
        { GestureMap.current.at(it, kind) }, { GestureMap.current.resolve(kind, it) },
        { p, t -> GestureMap.set(host, p, kind, t) }, { actions.plan(kind, it) },
    )

    private fun slot(c: CustomGesture) = Slot(
        "✦ ${c.name}", false, true,
        { GestureMap.current.atCustom(it, c.id) }, { GestureMap.current.resolveCustom(c.id, it) },
        { p, t -> GestureMap.setCustom(host, p, c.id, t) }, { actions.planCustom(c.id, it) },
    )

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
    private fun pickTarget(kind: GestureKind) = pickTarget(slot(kind))

    private fun pickTarget(slot: Slot) {
        // Knob steps repeat quickly, so list the targets that make sense per step first.
        val types = TargetType.entries.sortedBy { if (slot.rotary && !it.rotary) 1 else 0 }
        val where = scopePkg?.let { appLabel(it) } ?: "everywhere"
        AlertDialog.Builder(host, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("${slot.title} — $where")
            .setItems(types.map { it.label }.toTypedArray()) { _, i ->
                val t = types[i]
                if (t == TargetType.COMMAND) askCommand(slot) else save(slot, GestureTarget.of(t))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun askCommand(slot: Slot) {
        val current = slot.at(scopePkg)?.command.orEmpty()
        val input = EditText(host).apply {
            hint = "e.g. open YouTube · torch on · call papa"
            setText(current)
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(Neo.TEXT); setHintTextColor(Neo.SUBTLE)
            val p = Neo.dp(host, 20); setPadding(p, p, p, p)
        }
        AlertDialog.Builder(host, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("${slot.title} runs…")
            .setMessage("Any command you could say to Skynet. Messages, calls and payments always ask first.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isNotEmpty()) save(slot, GestureTarget.command(text))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun save(slot: Slot, target: GestureTarget) {
        slot.set(scopePkg, target)
        render()
    }

    /** Runs the mapping that would fire. Screen actions wait 3 s so you can switch to the target app. */
    private fun test(slot: Slot) {
        val target = slot.resolve(scopePkg).target
        val delayMs = if (target.type.screen) 3_000L else 0L
        if (delayMs > 0) host.toast("Running “${target.label}” in 3 s — switch to ${scopePkg?.let(::appLabel) ?: "the app"} now")
        g.scope.launch(Dispatchers.Main) {
            delay(delayMs)
            // After the delay, act on the real app in front; instant tests use the scope being edited.
            val pkg = if (delayMs > 0) actions.foregroundApp() else scopePkg ?: actions.foregroundApp()
            val plan = slot.plan(pkg)
            DebugLog.log("GESTURE", "[test] ${slot.title} in $pkg → ${plan.description}")
            plan.run()
        }
    }

    // ───────────────────────── your gestures ─────────────────────────
    private fun LinearLayout.customSection() {
        val list = CustomGestureStore.current
        card(accentTop = Neo.ACCENT) {
            label("Your gestures")
            muted("Record your own: a sequence — a short movement of your whole hand (open palm → fist → open palm, " +
                "a wave, turning your hand over, counting 1-2-3) — a still hand pose (e.g. 🤘), or a shape you draw " +
                "with your index fingertip. Then pick what it does, like any other gesture. Templates stay on this phone.", 10)
            pop("Record new gesture", Style.PRIMARY, compact = true, bottomDp = 0) { newGestureDialog() }
        }
        list.forEach { customCard(it) }
    }

    private fun LinearLayout.customCard(c: CustomGesture) = card {
        text("✦  ${c.name}", Type.TITLE, Neo.TEXT, Neo.heading, caps = true, tracking = 0.06f, bottomDp = 2)
        muted(when (c.kind) {
            CustomKind.POSE -> "Hand pose · hold still briefly · " + if (c.needsArm) "after arming (hold open palm)" else "works any time"
            CustomKind.MOTION -> "Motion · draw it with your index fingertip after arming"
            CustomKind.SEQUENCE -> "Sequence · ${"%.1f".format(c.durations.average().takeIf { !it.isNaN() }?.div(1000) ?: 1.0)} s of movement · " +
                if (c.needsArm) "after arming (hold open palm)" else "works any time"
        }, 6)
        if (c.kind == CustomKind.SEQUENCE) {
            addView(SkeletonReplayView(context, c.takes.first(), c.durations.firstOrNull() ?: 1_000L),
                LinearLayout.LayoutParams(Neo.dp(context, 120), Neo.dp(context, 120)).apply { bottomMargin = Neo.dp(context, 8) })
        }
        status(
            when (c.consistency) { Consistency.GOOD -> true; Consistency.OK -> null; Consistency.POOR -> false },
            "${c.consistency.label.substringBefore(" —")} · spread ${"%.2f".format(c.spread)} · match under ${"%.2f".format(c.threshold)}", 8,
        )
        mappingBlock(slot(c))
        spacer(14)
        label("Sensitivity", bottomDp = 4)
        chips(listOf("Strict", "Normal", "Relaxed"), c.sensitivity) { i ->
            CustomGestureStore.edit(host, c.id) { it.copy(sensitivity = i) }; render()
        }
        if (c.kind == CustomKind.POSE || c.kind == CustomKind.SEQUENCE) {
            chips(listOf("After arming", "Any time"), if (c.needsArm) 0 else 1) { i ->
                CustomGestureStore.edit(host, c.id) { it.copy(needsArm = i == 0) }; render()
            }
        }
        buttons(
            "Re-record" to { record(c.name, c.kind, c) },
            "Rename" to { rename(c) },
            "Delete" to {
                host.confirm("Delete “${c.name}”?", "Removes the recording and its mappings.", "Delete") {
                    CustomGestureStore.delete(host, c.id); render()
                }
            },
        )
    }

    private fun nameInput(current: String) = EditText(host).apply {
        hint = "e.g. Rock on · Circle · Check mark"
        setText(current)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        setTextColor(Neo.TEXT); setHintTextColor(Neo.SUBTLE)
        val p = Neo.dp(host, 20); setPadding(p, p, p, p)
    }

    private fun newGestureDialog() {
        val input = nameInput("")
        fun name() = input.text.toString().trim().ifEmpty { "Gesture ${CustomGestureStore.current.size + 1}" }.take(40)
        val kinds = listOf(CustomKind.SEQUENCE, CustomKind.POSE, CustomKind.MOTION)
        val about = listOf(
            "A short movement of your whole hand — e.g. open palm → fist → open palm, a wave, turning your hand " +
                "over, pinch then pull down, counting 1-2-3. You'll do it 3 times.",
            "A still hand shape (e.g. 🤘). You'll hold it 3 times.",
            "A shape drawn in the air with your index fingertip (Z, ✓, star). You'll draw it 3 times.",
        )
        var kind = CustomKind.SEQUENCE
        val box = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            val p = Neo.dp(host, 20); setPadding(p, Neo.dp(host, 8), p, 0)
        }
        box.addView(input)
        box.spacer(10)
        lateinit var desc: android.widget.TextView
        box.chips(kinds.map { it.label }, 0) { i -> kind = kinds[i]; desc.text = about[i] }
        desc = box.muted(about[0], 0)
        AlertDialog.Builder(host, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Record a new gesture")
            .setView(box)
            .setPositiveButton("Record") { _, _ -> record(name(), kind, null) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun rename(c: CustomGesture) {
        val input = nameInput(c.name)
        AlertDialog.Builder(host, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Rename gesture")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val n = input.text.toString().trim().take(40)
                if (n.isNotEmpty()) { CustomGestureStore.edit(host, c.id) { it.copy(name = n) }; render() }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ───────────────────────── recorder ─────────────────────────
    private fun stopRecorder() {
        recJob?.cancel(); recJob = null
        sink = null
        tracker?.close(); tracker = null
        if (restartService) {
            restartService = false
            runCatching { host.startForegroundService(Intent(host, GestureService::class.java)) }
        }
    }

    /** One captured take: a normalized template (+ facts used for warnings). */
    private class Take(
        val template: FloatArray,
        val angle: Float = 0f,
        val builtIn: Pose = Pose.OTHER,
        val straightness: Float = 0f,
        val durationMs: Long = 0,
    )

    /** UI bits the sequence capture drives (REC dot, timeline). */
    private class RecUi(val row: LinearLayout, val dot: View, val timeline: RecTimeline, val big: android.widget.TextView)

    /**
     * Camera + skeleton → 3-2-1 → capture, until all three takes exist ([prior] keeps takes you
     * aren't redoing). Poses: ~0.8 s of frames averaged per take. Motions: the first finished
     * fingertip stroke (same segmentation as recognition). Sequences: an auto-trimmed clip.
     */
    private fun record(name: String, kind: CustomKind, existing: CustomGesture?, prior: List<Take?> = List(3) { null }) {
        host.withPermissions(arrayOf(Manifest.permission.CAMERA)) {
            stopRecorder()
            val cfg = GestureConfig.forSensitivity(g.prefs.gestureSensitivity, g.prefs.gestureMirrored)
            val redo = prior.count { it != null } == 2
            body.removeAllViews()
            body.card(accentTop = Neo.ACCENT) {
                label(when { redo -> "Redo take ${prior.indexOfFirst { it == null } + 1}"; existing != null -> "Re-recording"; else -> "Recording" })
                text("✦  $name", Type.TITLE, Neo.TEXT, Neo.heading, caps = true, tracking = 0.06f, bottomDp = 4)
                muted(when (kind) {
                    CustomKind.POSE -> "Show the pose to the front camera, about an arm's length away. When the count " +
                        "reaches HOLD, keep it still for a moment. Three takes — change your hand's position a little between them."
                    CustomKind.MOTION -> "When you see GO, draw the shape with your index fingertip at a natural speed, " +
                        "then hold still. Three takes — draw it the way you'll really do it."
                    CustomKind.SEQUENCE -> "After the countdown, show your hand, then do the whole sequence at a natural pace " +
                        "and hold still at the end. Recording starts when you move and stops when you're still (max 5 s). " +
                        "Use the hand you'll really use."
                }, 0)
            }
            val frame = FrameLayout(host).apply { setBackgroundColor(Neo.SURFACE) }
            val preview = PreviewView(host).apply {
                scaleType = PreviewView.ScaleType.FIT_CENTER
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE // so the overlay draws on top
            }
            val overlay = LandmarkOverlay(host)
            val big = android.widget.TextView(host).apply {
                textSize = 64f; typeface = Neo.heading; setTextColor(Neo.ACCENT); gravity = Gravity.CENTER
                setShadowLayer(12f, 0f, 0f, Neo.BG)
            }
            frame.addView(preview, FrameLayout.LayoutParams(-1, -1))
            frame.addView(overlay, FrameLayout.LayoutParams(-1, -1))
            frame.addView(big, FrameLayout.LayoutParams(-1, -1))
            body.addView(frame, LinearLayout.LayoutParams(-1, Neo.dp(host, 380)).apply { bottomMargin = Neo.dp(host, 12) })
            val recUi = if (kind == CustomKind.SEQUENCE) {
                val row = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.INVISIBLE }
                val dot = View(host).apply { background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Neo.CRIT) } }
                row.addView(dot, LinearLayout.LayoutParams(Neo.dp(host, 10), Neo.dp(host, 10)).apply { rightMargin = Neo.dp(host, 8) })
                row.addView(android.widget.TextView(host).apply { text = "REC"; textSize = Type.LABEL; typeface = Neo.bold; letterSpacing = 0.14f; setTextColor(Neo.TEXT) },
                    LinearLayout.LayoutParams(-2, -2).apply { rightMargin = Neo.dp(host, 10) })
                val tl = RecTimeline(host)
                row.addView(tl, LinearLayout.LayoutParams(0, Neo.dp(host, 6), 1f))
                body.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Neo.dp(host, 12) })
                RecUi(row, dot, tl, big)
            } else null
            val status = body.status(null, "Opening camera…", 6)
            val takesView = body.mono("", 12)
            body.pop("Cancel", Style.SECONDARY, compact = true) { stopRecorder(); render() }
            scrollToBody()
            fun say(ok: Boolean?, t: String) {
                val (glyph, c) = when (ok) { true -> "●" to Neo.GOOD; false -> "○" to Neo.CRIT; null -> "◐" to Neo.WARN }
                status.text = android.text.SpannableString("$glyph  $t").apply {
                    setSpan(android.text.style.ForegroundColorSpan(c), 0, glyph.length, 0)
                }
            }

            /** Camera off (battery) and offer another go. */
            fun giveUp(msg: String) {
                say(false, msg)
                big.text = ""
                recJob = null
                stopRecorder()
                body.pop("Try again", Style.PRIMARY, compact = true) { record(name, kind, existing, prior) }
            }

            val wasRunning = GestureService.running
            if (wasRunning) {
                host.stopService(Intent(host, GestureService::class.java)) // free the camera
                restartService = true
            }
            recJob = scope.launch {
                if (wasRunning) { say(null, "Pausing background gesture mode…"); delay(800) }
                val t = HandTracker(host, host, preview.surfaceProvider, throttleIdle = false, feature = "Gesture recorder") { hand, ts ->
                    val pose = if (hand != null) Poses.classify(hand, cfg) else Pose.OTHER
                    main.post { overlay.update(hand, pose, false) }
                    sink?.invoke(hand, ts)
                }
                if (!t.start()) { giveUp("Hand model missing from the app (assets/hand_landmarker.task)."); return@launch }
                tracker = t
                var waited = 0
                while (t.frames == 0L && waited < 5_000) { delay(100); waited += 100 }
                if (t.frames == 0L) {
                    giveUp("No frames from the camera. Check Quick settings → Camera access and close other camera apps.")
                    return@launch
                }

                val slots = prior.toMutableList()
                fun progressText() = slots.indices.joinToString("\n") { i ->
                    val tk = slots[i]
                    "Take ${i + 1} " + when {
                        tk == null -> "…"
                        kind == CustomKind.POSE -> "✓  (built-in reading: ${tk.builtIn.name})"
                        kind == CustomKind.SEQUENCE -> "✓  (${"%.1f".format(tk.durationMs / 1000f)} s)"
                        else -> "✓"
                    }
                }
                takesView.text = progressText()
                var misses = 0
                while (slots.any { it == null }) {
                    val idx = slots.indexOfFirst { it == null }
                    if (misses >= 5) { giveUp("Couldn't capture a clean take. Try better light, with your whole hand in view."); return@launch }
                    say(null, "Take ${idx + 1} of 3 — get ready")
                    for (c in 3 downTo 1) { big.text = "$c"; delay(900) }
                    var why: String? = null
                    val take = when (kind) {
                        CustomKind.POSE -> { big.text = "HOLD"; say(null, "Hold it still…"); capturePose(cfg) }
                        CustomKind.MOTION -> { big.text = "GO"; say(null, "Draw it now, then hold still…"); captureMotion() }
                        CustomKind.SEQUENCE -> captureSequence(recUi!!, ::say).also { why = it.second }.first
                    }
                    if (take == null) {
                        misses++
                        big.text = ""
                        say(false, why ?: if (kind == CustomKind.POSE) "Couldn't see your hand clearly — let's do that take again."
                            else "Didn't catch a drawn shape (too small, too quick or too long) — again.")
                        delay(1_800)
                        continue
                    }
                    slots[idx] = take
                    big.text = "✓"
                    big.pop()
                    takesView.text = progressText()
                    delay(700)
                }
                big.text = ""
                recJob = null // (don't cancel ourselves)
                stopRecorder() // camera off (and background gesture mode back on) before review
                review(name, kind, existing, slots.map { it!! })
            }
        }
    }

    private suspend fun capturePose(cfg: GestureConfig): Take? {
        val frames = Collections.synchronizedList(mutableListOf<List<P>>())
        sink = { h, _ -> if (h != null && h.size >= 21) frames += h }
        delay(800)
        sink = null
        val snap = synchronized(frames) { frames.toList() }
        if (snap.size < 5) return null
        val norm = snap.mapNotNull { CustomMath.normalizePose(it) }
        if (norm.size < 5) return null
        // The built-in classifier's majority reading of this take (for the "already a built-in" warning).
        val builtIn = snap.map { Poses.classify(it, cfg) }.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key
        return Take(CustomMath.average(norm), CustomMath.circularMean(snap.map(CustomMath::poseAngle)), builtIn)
    }

    private suspend fun captureMotion(): Take? {
        val done = CompletableDeferred<Stroke>()
        val st = StrokeTracker()
        sink = { h, ts -> st.feed(ts, h?.getOrNull(8))?.let { s -> if (s.drawable) done.complete(s) } }
        val s = withTimeoutOrNull(6_000) { done.await() }
        sink = null
        val n = s?.let { CustomMath.normalizeStroke(it.points) } ?: return null
        return Take(n, straightness = s.straightness)
    }

    /**
     * One auto-trimmed sequence clip: waits for the hand, starts when it moves, stops when it's still
     * (or leaves / 5 s). Drives the REC dot (breathing) and the timeline. Returns the take or why not.
     */
    private suspend fun captureSequence(ui: RecUi, say: (Boolean?, String) -> Unit): Pair<Take?, String?> {
        val rec = SequenceRecorder()
        val done = CompletableDeferred<Unit>()
        var shown: SequenceRecorder.State? = null // main thread only
        var breath: android.animation.Animator? = null
        ui.timeline.setProgress(0f, false)
        sink = { h, ts ->
            val st = rec.feed(h, ts)
            val p = rec.progress(ts)
            main.post {
                if (st != shown) {
                    shown = st
                    when (st) {
                        SequenceRecorder.State.WAIT_HAND -> { ui.big.text = "✋"; say(null, "Show your hand to the camera…") }
                        SequenceRecorder.State.WAIT_MOVE -> { ui.big.text = "GO"; say(null, "Do the sequence now, then hold still…") }
                        SequenceRecorder.State.RECORDING -> {
                            ui.big.text = ""
                            if (ui.row.visibility != View.VISIBLE) ui.row.enter(riseDp = 4)
                            breath?.cancel(); breath = ui.dot.breathe(min = 0.25f, periodMs = 1_000)
                            say(null, "Recording — hold still at the end")
                        }
                        else -> { breath?.cancel(); breath = null }
                    }
                }
                ui.timeline.setProgress(p, st == SequenceRecorder.State.RECORDING)
            }
            if (st == SequenceRecorder.State.DONE || st == SequenceRecorder.State.FAILED) done.complete(Unit)
        }
        val finished = withTimeoutOrNull(15_000) { done.await() } != null
        sink = null
        main.post { breath?.cancel(); breath = null }
        val tk = rec.take
        if (tk != null) return Take(tk.frames, durationMs = tk.durationMs) to null
        return null to (rec.failure ?: if (!finished) "Didn't catch a complete sequence — again." else null)
    }

    /** After 3 takes: consistency, conflicts with built-ins / your other gestures, then Save. */
    private fun review(name: String, kind: CustomKind, existing: CustomGesture?, takes: List<Take>) {
        val templates = takes.map { it.template }
        val spread = CustomMath.spread(kind, templates)
        val draft = CustomGesture(
            id = existing?.id ?: CustomGestureStore.newId(),
            name = name, kind = kind, takes = templates,
            angles = if (kind == CustomKind.POSE) takes.map { it.angle } else emptyList(),
            spread = spread,
            sensitivity = existing?.sensitivity ?: 1,
            needsArm = existing?.needsArm ?: true,
            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            durations = if (kind == CustomKind.SEQUENCE) takes.map { it.durationMs } else emptyList(),
        )
        var blocked: String? = null
        val warnings = mutableListOf<String>()
        when (kind) {
            CustomKind.POSE -> {
                val counts = takes.map { it.builtIn }.filter { it != Pose.OTHER }.groupingBy { it }.eachCount()
                val (top, n) = counts.maxByOrNull { it.value }?.toPair() ?: (Pose.OTHER to 0)
                when {
                    top == Pose.CLAW && n >= 2 -> warnings += "Looks like the claw used for the volume knob — it will only work while NOT armed."
                    n >= 2 -> blocked = "Skynet already reads this as the built-in ${builtInName(top)}, which always wins — " +
                        "this recording would never fire. Record a different shape."
                    n == 1 -> warnings += "One take looked like the built-in ${builtInName(top)}. If they get confused, record a more distinct shape."
                }
            }
            CustomKind.MOTION -> if (takes.map { it.straightness }.average() > 0.85) warnings +=
                "This is almost a straight line, like a swipe. While armed it will take over the built-in swipe in that direction."
            CustomKind.SEQUENCE -> {
                if (templates.count(SeqMath::isStillPose) >= 2) warnings +=
                    "Your hand barely changes — this is basically one still pose. Record it as a Hand pose instead."
                else if (templates.count(SeqMath::isSwipeLike) >= 2) warnings +=
                    "This is basically a plain swipe — the built-in swipes already do that. Add a shape change or a turn."
            }
        }
        CustomGestureStore.library.closestTo(kind, templates, draft.angles, existing?.id)?.let { (other, d) ->
            if (d < maxOf(draft.threshold, other.threshold) * 1.2f) warnings +=
                "Very close to your “${other.name}” (difference ${"%.2f".format(d)}) — they may be confused."
        }
        // How far each take is from the others (spot the odd one out).
        val perTake = if (kind == CustomKind.SEQUENCE) SeqMath.leaveOneOut(templates) else templates.indices.map { i ->
            templates.indices.filter { it != i }.maxOf { j ->
                if (kind == CustomKind.POSE) CustomMath.poseDistance(templates[i], templates[j]) else CustomMath.dtw(templates[i], templates[j])
            }
        }

        body.removeAllViews()
        body.card(accentTop = if (blocked != null) Neo.CRIT else Neo.ACCENT) {
            label("Review")
            text("✦  $name", Type.TITLE, Neo.TEXT, Neo.heading, caps = true, tracking = 0.06f, bottomDp = 6)
            status(
                when (draft.consistency) { Consistency.GOOD -> true; Consistency.OK -> null; Consistency.POOR -> false },
                draft.consistency.label, 4,
            )
            if (kind == CustomKind.SEQUENCE) {
                // A looping replay per take, its distance to the closest other take, and a redo button.
                val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                takes.forEachIndexed { i, tk ->
                    val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
                    col.addView(SkeletonReplayView(context, tk.template, tk.durationMs), LinearLayout.LayoutParams(-1, Neo.dp(context, 130)).apply { bottomMargin = Neo.dp(context, 6) })
                    val d = perTake[i]
                    val ok = when { d <= draft.threshold * 0.7f -> true; d <= draft.threshold -> null; else -> false }
                    col.status(ok, "Take ${i + 1} · ${"%.2f".format(d)} · ${"%.1f".format(tk.durationMs / 1000f)} s", 6)
                    val redo = NeoPopButton(context, "Redo", Style.SECONDARY, compact = true)
                    redo.setOnClickListener { record(name, kind, existing, takes.mapIndexed { j, t -> if (j == i) null else t }) }
                    col.addView(redo, LinearLayout.LayoutParams(-1, -2))
                    row.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) leftMargin = Neo.dp(context, 8) })
                }
                addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Neo.dp(context, 10) })
                row.enterChildren()
                mono("leave-one-out spread ${"%.3f".format(spread)} → matches under ${"%.3f".format(draft.threshold)}", 8)
            } else {
                mono(perTake.mapIndexed { i, d -> "take ${i + 1}  ${"%.3f".format(d)}" }.joinToString("   ") +
                    "\nspread ${"%.3f".format(spread)} → matches under ${"%.3f".format(draft.threshold)}", 8)
            }
            blocked?.let { status(false, it, 6) }
            warnings.forEach { status(null, it, 6) }
            if (blocked == null) {
                buttons(
                    "Save" to {
                        CustomGestureStore.save(host, draft)
                        host.toast("Saved “$name”. Now pick what it does.")
                        render()
                        if (existing == null) body.post { pickTarget(slot(draft)) }
                    },
                    "Re-record" to { record(name, kind, existing) },
                    "Cancel" to { render() },
                )
            } else {
                buttons("Re-record" to { record(name, kind, existing) }, "Cancel" to { render() })
            }
        }
        scrollToBody()
    }

    /** Bring the recorder / review panel into view (the screen scrolls as one column). */
    private fun scrollToBody() = body.post {
        var v: android.view.View? = body
        var y = 0
        while (v != null && v !is android.widget.ScrollView) { y += v.top; v = v.parent as? android.view.View }
        (v as? android.widget.ScrollView)?.smoothScrollTo(0, y)
    }

    private fun builtInName(p: Pose): String = when (p) {
        Pose.OPEN -> "open palm (used for arming)"
        Pose.FIST -> "fist (exit)"
        else -> GestureKind.forPose(p)?.let { "${it.emoji} ${it.label}" } ?: p.name.lowercase()
    }
}
