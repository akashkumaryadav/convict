/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import com.skynet.jarvis.ui.neo.kicker
import android.Manifest
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.camera.view.PreviewView
import androidx.core.app.NotificationManagerCompat
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Event
import com.skynet.jarvis.core.Resources
import com.skynet.jarvis.finance.TransactionParser
import com.skynet.jarvis.gestures.CustomGestureStore
import com.skynet.jarvis.gestures.Gesture
import com.skynet.jarvis.gestures.GestureActions
import com.skynet.jarvis.gestures.GestureConfig
import com.skynet.jarvis.gestures.GestureDiag
import com.skynet.jarvis.gestures.GestureEngine
import com.skynet.jarvis.gestures.GestureKind
import com.skynet.jarvis.gestures.MapScope
import com.skynet.jarvis.gestures.displayName
import com.skynet.jarvis.gestures.kind
import com.skynet.jarvis.gestures.GestureService
import com.skynet.jarvis.gestures.HandTracker
import com.skynet.jarvis.gestures.P
import com.skynet.jarvis.ui.MainActivity
import com.skynet.jarvis.ui.debug.LandmarkOverlay
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.NeoPopButton
import com.skynet.jarvis.ui.neo.NeoPopButton.Style
import com.skynet.jarvis.ui.neo.add
import com.skynet.jarvis.ui.neo.card
import com.skynet.jarvis.ui.neo.Tokens
import com.skynet.jarvis.ui.neo.ToggleRow
import com.skynet.jarvis.ui.neo.toggleRow
import com.skynet.jarvis.ui.neo.setIfChanged
import com.skynet.jarvis.ui.FrameMonitor
import com.skynet.jarvis.core.FrameStats
import com.skynet.jarvis.ui.neo.chips
import com.skynet.jarvis.ui.neo.column
import com.skynet.jarvis.ui.neo.h1
import com.skynet.jarvis.ui.neo.input
import com.skynet.jarvis.ui.neo.label
import com.skynet.jarvis.ui.neo.mono
import com.skynet.jarvis.ui.neo.muted
import com.skynet.jarvis.ui.neo.pop
import com.skynet.jarvis.ui.neo.status
import com.skynet.jarvis.ui.neo.text
import com.skynet.jarvis.voice.JarvisService
import com.skynet.jarvis.voice.SpeechInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** See what Skynet sees, test each sense in isolation, and simulate events — without side effects by default. */
class DebugScreen(host: MainActivity) : Screen(host) {
    private val tabs = listOf("Gestures", "Command", "Voice", "Senses", "SMS parser", "Log", "Frames", "Battery")
    private var tab = 0
    private var tracker: HandTracker? = null
    private val main = Handler(Looper.getMainLooper())

    override fun build(root: LinearLayout): Unit = with(root) {
        kicker("Debug mode")
        h1("What's working")
        muted("Test each part on its own. Dry run is on by default — nothing gets performed.", 16)
        lateinit var content: LinearLayout
        screenScope = scope
        chips(tabs, tab) { i -> tab = i; stopCamera(); content.removeAllViews(); newTabScope(); content.renderTab() }
        content = column()
        newTabScope()
        content.renderTab()
    }

    /** Each Debug tab gets its own child scope: leaving a tab stops its loops and collectors (they used to keep running). */
    private var screenScope: kotlinx.coroutines.CoroutineScope? = null
    private var tabJob: kotlinx.coroutines.Job? = null
    private fun newTabScope() {
        val parent = screenScope ?: return
        tabJob?.cancel()
        val job = kotlinx.coroutines.SupervisorJob(parent.coroutineContext[kotlinx.coroutines.Job])
        tabJob = job
        scope = kotlinx.coroutines.CoroutineScope(parent.coroutineContext + job)
    }

    /** Status lines that refresh every second while shown, rebuilt only when something changed. */
    private fun LinearLayout.liveStatus(lines: () -> List<Pair<Boolean?, String>>) {
        val box = column()
        var last: List<Pair<Boolean?, String>>? = null
        every(1_000) {
            val now = lines()
            if (now != last) {
                last = now
                box.removeAllViews()
                now.forEachIndexed { i, (ok, t) -> box.status(ok, t, if (i == now.size - 1) Tokens.Space.M else Tokens.Space.S) }
            }
        }
    }

    override fun onHide() = stopCamera()

    private fun LinearLayout.renderTab() = when (tab) {
        0 -> gestures()
        1 -> command()
        2 -> voice()
        3 -> senses()
        4 -> parser()
        5 -> log()
        6 -> frames()
        else -> battery()
    }

    // ───────────────────────── Gestures ─────────────────────────
    private fun LinearLayout.gestures() {
        var dryRun = true
        var engineRef: GestureEngine? = null
        val actions = GestureActions(host) { engineRef?.disarm() }
        val cfg = GestureConfig.forSensitivity(g.prefs.gestureSensitivity, g.prefs.gestureMirrored)
        var lastKind: GestureKind? = null
        var lastCustomId: String? = null
        CustomGestureStore.load(host)

        val frame = FrameLayout(context).apply { setBackgroundColor(Neo.SURFACE) }
        val preview = PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE // so the overlay draws on top
        }
        val overlay = LandmarkOverlay(context)
        frame.addView(preview, FrameLayout.LayoutParams(-1, -1))
        frame.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        addView(frame, LinearLayout.LayoutParams(-1, Neo.dp(context, 380)).apply { bottomMargin = Neo.dp(context, 12) })

        val readout = mono("Camera off.")
        val lastGesture = text("", 18f, Neo.TEXT, Neo.heading, caps = true, tracking = 0.06f, bottomDp = 4)
        val lastDetail = muted("", 6)
        val assignBtn = pop("Assign this gesture…", Style.SECONDARY, compact = true) {
            host.openGestures(lastKind, customId = lastCustomId) // recorded gestures open their own picker
        }.apply { visibility = android.view.View.GONE }
        pop("Edit gesture map", Style.SECONDARY, compact = true) { host.openGestures() }
        val history = mutableListOf<String>()
        val historyView = mono("", 12)

        lateinit var cameraBtn: NeoPopButton
        val dryBtn = pop("Dry run: ON — actions are only shown", Style.SECONDARY, compact = true) {}
        dryBtn.setOnClickListener {
            dryRun = !dryRun
            dryBtn.label = if (dryRun) "Dry run: ON — actions are only shown" else "Dry run: OFF — actions are performed"
            dryBtn.style = if (dryRun) Style.SECONDARY else NeoPopButton.Style.DANGER
            dryBtn.invalidate()
        }

        cameraBtn = pop("Start camera", Style.PRIMARY, compact = true) {
            if (tracker != null) { stopCamera(); cameraBtn.label = "Start camera"; readout.text = "Camera off."; overlay.update(null, com.skynet.jarvis.gestures.Pose.OTHER, false); return@pop }
            host.withPermissions(arrayOf(Manifest.permission.CAMERA)) {
              val wasRunning = GestureService.running
              if (wasRunning) {
                  host.stopService(Intent(host, GestureService::class.java)) // free the camera
                  readout.text = "Pausing background gesture mode…"
              }
              // Give the service time to release the camera before we open it here.
              main.postDelayed(start@{
                if (tracker != null || !host.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return@start
                var lastHand: List<P>? = null
                val engine = GestureEngine(
                    cfg,
                    onDiag = { d -> val h = lastHand; main.post { overlay.update(h, d.pose, d.armedMsLeft > 0); readout.text = describe(d, actions, cfg); perf(d) } },
                    customs = { CustomGestureStore.library },
                ) { gesture ->
                    main.post {
                        val pkg = actions.foregroundApp()
                        val plan = actions.plan(gesture, pkg)
                        lastGesture.text = "${name(gesture)}  →  ${plan.description}"
                        val from = plan.scope?.let { " · mapping: ${scopeName(it)}" } ?: ""
                        lastDetail.text = "in $pkg$from · " + if (dryRun) "dry run, not performed" else "performed"
                        gesture.kind?.let { lastKind = it; lastCustomId = null; assignBtn.label = "Assign ${it.label}…"; assignBtn.visibility = android.view.View.VISIBLE }
                        if (gesture is Gesture.Custom) { lastKind = null; lastCustomId = gesture.id; assignBtn.label = "Assign “${gesture.name}”…"; assignBtn.visibility = android.view.View.VISIBLE }
                        if (!dryRun) plan.run()
                        DebugLog.log("GESTURE", "[debug${if (dryRun) " dry" else ""}] ${name(gesture)} → ${plan.description}")
                        val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                        history.add(0, "$ts  ${name(gesture)} → ${plan.description}")
                        while (history.size > 8) history.removeAt(history.size - 1)
                        historyView.text = history.joinToString("\n")
                    }
                }
                engineRef = engine
                val t = HandTracker(host, host, preview.surfaceProvider, throttleIdle = false, feature = "Debug camera",
                    onStatus = { st -> main.post { readout.text = st } }) { hand, ts ->
                    lastHand = hand
                    engine.onFrame(hand, ts)
                }
                if (t.start()) {
                    tracker = t; cameraBtn.label = "Stop camera"; cameraBtn.invalidate()
                    main.postDelayed({
                        if (tracker === t && t.frames == 0L) readout.text = "No frames from the camera after 5 s.\n" +
                            "• Quick settings → Camera access must be ON\n• Close other apps using the camera\n• Tap Stop, then Start again"
                    }, 5_000)
                } else readout.text = "Hand model missing from the app (assets/hand_landmarker.task)."
              }, if (wasRunning) 800L else 0L)
            }
        }

        card {
            label("How to test")
            muted("✋ Hold a still open palm ~${cfg.armHoldMs} ms → ARMED (skeleton turns lime)\n" +
                "Then: swipe ←→↑↓ · claw + twist (knob, ${cfg.knobStepDeg.toInt()}° per step) · 🤏 pinch tap · ☝ point · ✌ V sign\n" +
                "Any time: 👍 / 👎 hold ${cfg.thumbsHoldMs} ms · ✊ hold ${cfg.exitHoldMs} ms\n" +
                "Air circle: ☝ point and draw circles — one volume step per ${cfg.circleStepDeg.toInt()}°\n" +
                "Your recorded gestures: poses hold ${cfg.customHoldMs} ms · motions are drawn with the index fingertip after arming · " +
                "sequences: just do them (after arming unless set to Any time)\n" +
                "What each one does depends on the gesture map (and the app in front).", 0)
        }
        label("Recent gestures")
        removeView(historyView); add(historyView, 0)
    }

    private fun name(g: Gesture) = g.displayName

    // Sequence matcher cost: logged to PERF once a minute while this readout is live.
    private var perfAt = 0L
    private var perfChecks = 0L
    private var perfNanos = 0L

    private fun perf(d: GestureDiag) {
        val s = d.sequence ?: return
        val now = android.os.SystemClock.uptimeMillis()
        if (perfAt == 0L) { perfAt = now; perfChecks = s.checks; perfNanos = s.checkNanos; return }
        if (now - perfAt < 60_000) return
        val n = s.checks - perfChecks
        if (n > 0) DebugLog.log("PERF", "sequence check avg ${(s.checkNanos - perfNanos) / n / 1000} µs over $n checks " +
            "(max ${s.maxCheckNanos / 1000} µs, ${CustomGestureStore.library.sequences.size} sequences)")
        perfAt = now; perfChecks = s.checks; perfNanos = s.checkNanos
    }

    private fun scopeName(s: MapScope) = when (s) {
        MapScope.APP -> "this app"
        MapScope.GLOBAL -> "global"
        MapScope.DEFAULT -> "default"
    }

    private fun describe(d: GestureDiag, actions: GestureActions, cfg: GestureConfig): String {
        val fingers = listOf("index", "middle", "ring", "pinky")
        return buildString {
            appendLine("hand      ${if (d.handVisible) "visible" else "—"}   ·   fps ${"%.0f".format(tracker?.fps ?: 0f)}   ·   rot ${tracker?.lastRotation ?: 0}°")
            appendLine(if (d.handVisible) "pose      ${d.pose}  (held ${d.heldMs} ms)" else "pose      —")
            if (d.fingerRatios.isNotEmpty()) appendLine("fingers   " + d.fingerRatios.mapIndexed { i, r -> "${fingers[i]} ${"%.2f".format(r)}" }.joinToString("  "))
            appendLine("          open>${cfg.openRatio} claw ${cfg.curledRatio}–${cfg.openRatio + 0.1f} curled<${cfg.curledRatio}")
            appendLine("roll      ${"%.0f".format(d.rollDeg)}°   knob accum ${"%+.0f".format(d.knobAccumDeg)}° / ${cfg.knobStepDeg.toInt()}°")
            appendLine("swipe     dx ${"%+.2f".format(d.swipeDx)} (±${cfg.swipeMinDx})  dy ${"%+.2f".format(d.swipeDy)} (±${cfg.swipeMinDy})")
            appendLine("armed     ${if (d.armedMsLeft > 0) "${d.armedMsLeft} ms left" else "no"}")
            val lib = CustomGestureStore.library
            if (lib.hasPoses) {
                val m = d.customPose
                appendLine(if (m == null) "custom    —" else
                    "custom    ${m.gesture.name}  d ${"%.3f".format(m.distance)} / ${"%.3f".format(m.threshold)}  " +
                        (if (m.matches) "MATCH" else "no") +
                        (d.customBlocked?.let { " ($it)" } ?: if (m.matches) " held ${d.customHeldMs} ms" else ""))
            }
            if (lib.hasMotions) {
                val m = d.customMotion
                appendLine("motion    ${if (d.strokeActive) "drawing…" else "idle"}" + (m?.let {
                    "  · last: ${it.gesture.name} d ${"%.3f".format(it.distance)} / ${"%.3f".format(it.threshold)} ${if (it.matches) "MATCH" else "no"}"
                } ?: ""))
            }
            d.sequence?.let { s ->
                val avg = if (s.checks > 0) s.checkNanos / s.checks / 1000 else 0
                appendLine("sequence  " + (if (s.best == null) "—" else "${s.best}  d ${"%.3f".format(s.distance)} / ${"%.3f".format(s.threshold)}  " +
                    (if (s.distance <= s.threshold) "UNDER" else "over") +
                    "  margin ${if (s.margin.isInfinite()) "∞" else "+%.0f%%".format(s.margin * 100)} (≥+${(com.skynet.jarvis.gestures.SeqMath.MARGIN * 100).toInt()}%)"))
                appendLine("          buffer ${s.bufferFrames} frames / ${"%.1f".format(s.bufferMs / 1000f)} s · check ~$avg µs" +
                    (s.deferred?.let { " · holding $it" } ?: "") + (s.lastFired?.let { " · last: $it" } ?: ""))
            }
            appendLine("circle    ${"%+.0f".format(d.dialDeg)}° / ${cfg.circleStepDeg.toInt()}° ${if (d.dialDeg > 0) "↻ cw" else if (d.dialDeg < 0) "↺ ccw" else ""}" +
                "  r ${"%.3f".format(d.dialRadius)} (≥${"%.3f".format(d.dialMinRadius)})  steps ${d.dialSteps}")
            val pkg = actions.foregroundApp()
            appendLine("app       $pkg")
            appendLine("a11y      ${com.skynet.jarvis.actions.A11y.state(host).name.lowercase().replace('_', ' ')}")
            // Dry run of the mapping for the pose being held (in the app in front).
            val k = GestureKind.forPose(d.pose)
            val cm = d.customPose?.takeIf { it.matches && d.customBlocked == null }
            if (d.handVisible && cm != null) {
                val p = actions.planCustom(cm.gesture.id, pkg)
                append("would run ${cm.gesture.name} → ${p.description} (${p.scope?.let(::scopeName) ?: "?"})")
            } else if (d.handVisible && k != null) {
                val p = actions.plan(k, pkg)
                append("would run ${k.label} → ${p.description} (${p.scope?.let(::scopeName) ?: "?"})")
            } else {
                val l = actions.plan(GestureKind.SWIPE_LEFT, pkg).description
                val r = actions.plan(GestureKind.SWIPE_RIGHT, pkg).description
                append("would run ← $l · → $r")
            }
        }
    }

    private fun stopCamera() {
        tracker?.close()
        tracker = null
    }

    // ───────────────────────── Command lab ─────────────────────────
    private fun LinearLayout.command() {
        muted("Type or speak a command to see exactly how Skynet understands it — nothing runs until you press Execute.")
        val q = input("e.g. agar mummy ka message aaye to bolo call karunga", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        val out = column()

        fun analyze(t: String) {
            out.removeAllViews(); out.muted("Analyzing…")
            scope.launch {
                val a = g.router.analyze(t)
                out.removeAllViews()
                out.card {
                    label("Result")
                    status(a.rule != null, "${a.source} · ${a.millis} ms · language ${if (a.lang == "hi") "Hindi/Hinglish" else "English"}")
                    a.description?.let { text(it, 16f, Neo.TEXT, Neo.medium, bottomDp = 10) }
                    if (a.rule != null) status(!a.needsConfirmation, if (a.needsConfirmation) "Would ask “Shall I?” first" else "Runs immediately", 12)
                    a.ruleJson?.let { label("Rule JSON"); mono(it, 12) }
                    a.llmRaw?.let { label("Raw model output"); mono(it, 12) }
                    a.rule?.let { rule ->
                        pop("Execute for real", Style.DANGER, compact = true, bottomDp = if (a.needsConfirmation) 10 else 0) {
                            scope.launch { host.toast(g.router.execute(rule, a.lang)) }
                        }
                        if (a.needsConfirmation) {
                            // Like a voice command that heard no answer: the task card's buttons decide.
                            pop("Run with card confirmation", Style.SECONDARY, compact = true, bottomDp = 0) {
                                scope.launch { host.toast(g.router.handle(t) { null }) }
                            }
                        }
                    }
                }
            }
        }

        pop("Analyze", Style.PRIMARY, compact = true) { q.text.toString().trim().takeIf { it.isNotEmpty() }?.let(::analyze) }
        pop("🎙 Speak instead", Style.SECONDARY, compact = true) {
            host.withPermissions(arrayOf(Manifest.permission.RECORD_AUDIO)) {
                scope.launch {
                    val wasListening = JarvisService.running
                    if (wasListening) { host.stopService(Intent(host, JarvisService::class.java)); delay(400) } // free the mic
                    out.removeAllViews(); out.muted("Listening… speak now")
                    val speech = SpeechInput(host, g.prefs)
                    val heard = speech.listenOnce()
                    if (wasListening) JarvisService.start(host)
                    if (heard.isNullOrBlank()) { out.removeAllViews(); out.status(false, "Heard nothing — ${speech.lastError ?: "silence"}") }
                    else { q.setText(heard); analyze(heard) }
                }
            }
        }
    }

    // ───────────────────────── Voice ─────────────────────────
    private fun LinearLayout.voice() {
        liveStatus {
            val wake = g.models.state.value[com.skynet.jarvis.models.ModelKind.WAKE]
            listOf(
                JarvisService.running to "Listening service ${if (JarvisService.running) "running" else "stopped"}",
                (wake is com.skynet.jarvis.models.ModelState.Installed) to "Wake-word model ${if (wake is com.skynet.jarvis.models.ModelState.Installed) "installed" else "missing"}",
                g.llm.available to "Brain (LLM) ${if (g.llm.available) "installed" else "missing — simple commands only"} · ${g.llm.status.label()}",
                true to "Speech language: ${g.prefs.speechLang}",
            )
        }
        pop("Simulate wake word (full voice turn)", Style.PRIMARY, compact = true) {
            host.withPermissions(arrayOf(Manifest.permission.RECORD_AUDIO)) { JarvisService.start(host, talk = true) }
        }
        pop("Speak English test", Style.SECONDARY, compact = true) { g.speaker.say("Hello, I am Skynet. Voice output is working.") }
        pop("Speak Hindi test", Style.SECONDARY, compact = true) { g.speaker.say("नमस्ते, मैं स्काईनेट हूँ। आवाज़ ठीक काम कर रही है।") }
        pop("Download offline speech packs", Style.SECONDARY, compact = true) { SpeechInput(host, g.prefs).downloadLanguagePacks() }
        label("Voice activity")
        val lines = mono("")
        scope.launch {
            DebugLog.entries.throttled().collect { all -> lines.setIfChanged(format(all.filter { it.tag == "VOICE" || it.tag == "BRAIN" }.take(12)).ifEmpty { "Nothing yet — say “Convict”." }) }
        }
    }

    // ───────────────────────── Senses + simulator ─────────────────────────
    private fun LinearLayout.senses() {
        liveStatus {
            val a11y = JarvisAccessibilityService.instance
            listOf(
                (a11y != null) to "Accessibility ${if (a11y != null) "on — app in front: ${a11y.foregroundPackage.ifBlank { "?" }}" else "off"}",
                NotificationManagerCompat.getEnabledListenerPackages(host).contains(host.packageName) to "Notification access",
                GestureService.running to "Gesture service ${if (GestureService.running) "running" else "stopped"}",
                JarvisService.running to "Listening service (also watches call state)",
            )
        }
        card {
            label("Test Skynet's hands")
            muted("Switch to another app within 3 s to see it act there.")
            pop("Back in 3 s", Style.SECONDARY, compact = true) {
                scope.launch { delay(3000); JarvisAccessibilityService.instance?.back() ?: host.toast("Accessibility is off") }
            }
            pop("Swipe left in 3 s", Style.SECONDARY, compact = true, bottomDp = 0) {
                scope.launch { delay(3000); JarvisAccessibilityService.instance?.swipe(0.85f, 0.5f, 0.15f, 0.5f) ?: host.toast("Accessibility is off") }
            }
        }
        card(accentTop = Neo.WARN) {
            label("Simulate events (rules really fire)")
            muted("Feeds a fake event into the rule engine — check Log to see which rules matched.")
            val who = input("Sender name (e.g. Mummy)")
            val msg = input("Message text")
            pop("Simulate WhatsApp message", Style.SECONDARY, compact = true) {
                scope.launch { g.events.dispatch(Event.NotificationPosted("com.whatsapp", who.text.toString(), msg.text.toString(), "debug-${System.currentTimeMillis()}")) }
                host.toast("Sent — see Log")
            }
            pop("Simulate call ended", Style.SECONDARY, compact = true) { scope.launch { g.events.dispatch(Event.CallEnded) }; host.toast("Sent — see Log") }
            val place = input("Place name")
            pop("Simulate arriving at place", Style.SECONDARY, compact = true, bottomDp = 0) {
                scope.launch { g.events.dispatch(Event.PlaceEntered(place.text.toString().lowercase().trim())) }; host.toast("Sent — see Log")
            }
        }
    }

    // ───────────────────────── SMS parser lab ─────────────────────────
    private fun LinearLayout.parser() {
        muted("Paste a bank SMS or UPI notification to see how the ledger would read it.")
        val sms = input("Rs.450.00 debited from A/c XX1234 to VPA swiggy@icici", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        val out = column()
        pop("Parse", Style.PRIMARY, compact = true) {
            out.removeAllViews()
            val t = sms.text.toString().ifBlank { sms.hint.toString() }
            val p = TransactionParser.parse(t)
            if (p == null) out.status(false, "Not a transaction (OTP/offer/no amount or direction)")
            else out.card {
                status(true, "${if (p.isDebit) "Debit" else "Credit"} · ${Neo.rupees(p.amount)}")
                status(true, "Merchant: ${p.merchant}")
                status(p.category != "other", "Category: ${p.category}${if (p.category == "other") " (LLM would guess if installed)" else ""}", 12)
                pop("Add to ledger for real", Style.DANGER, compact = true, bottomDp = 0) {
                    scope.launch { g.finance.ingest(t, "debug"); host.toast("Added — see Money tab") }
                }
            }
        }
    }

    // ───────────────────────── Live log ─────────────────────────
    private fun LinearLayout.log() {
        val filters = listOf("All", "EXEC", "PERF", "VOICE", "BRAIN", "EVENT", "RULE", "ACTION", "GESTURE", "NET", "ACCESS", "POWER", "RES")
        var f = 0
        lateinit var lines: TextView
        fun render(all: List<DebugLog.Entry>) {
            val shown = if (f == 0) all else all.filter { it.tag == filters[f] }
            lines.setIfChanged(format(shown.take(80)).ifEmpty { "No entries yet." })
        }
        heldResources()
        pop("Export logs to a file", Style.LIGHT, compact = true) { host.exportLogs() }
        // FR-22: redacted by default; private details only for local viewing, off again after a restart.
        text("Private details", 14f, Neo.TEXT, Neo.medium)
        val privacyNote = muted("")
        fun notePrivacy() {
            privacyNote.text = if (DebugLog.showPrivate) "⚠ Showing phone numbers, amounts, message text and names on this screen. Resets when Skynet restarts."
                else "Hidden: phone numbers, UPI IDs, amounts, message text and saved contact names are redacted."
            privacyNote.setTextColor(if (DebugLog.showPrivate) Neo.WARN else Neo.MUTED)
        }
        notePrivacy()
        chips(listOf("Hidden", "Show private details"), if (DebugLog.showPrivate) 1 else 0) { i ->
            DebugLog.showPrivate = i == 1; notePrivacy(); render(DebugLog.entries.value)
        }
        chips(filters, 0) { i -> f = i; render(DebugLog.entries.value) } // filter row above what it filters
        pop("Clear", Style.SECONDARY, compact = true) { DebugLog.clear() }
        lines = mono("")
        // A busy log re-lays out one long text: at most 4 times a second, not on every line logged.
        scope.launch { DebugLog.entries.throttled().collect(::render) }
    }

    /** FR-25: what Skynet holds right now (mic, camera, audio focus, model, sensors…) and any leaks. */
    private fun LinearLayout.heldResources() {
        label("Held resources")
        val box = mono("")
        every(1_000) {
            val leaks = Resources.checkLeaks()
            box.setIfChanged(Resources.summary() +
                if (leaks.isEmpty()) "" else "\n⚠ over budget: " + leaks.joinToString { "${it.kind}/${it.owner}" })
        }
        pop("Release all (as Stop does)", Style.SECONDARY, compact = true) {
            host.toast("Released ${Resources.releaseAll("debug: release all")}")
        }
    }

    // ───────────────────────── Frames (FR-42) ─────────────────────────
    private fun LinearLayout.frames() {
        muted("Frame times per screen and overlay. Measuring uses Android's frame metrics for Skynet's screens and a vsync " +
            "probe for the task card; it stops by itself after 5 minutes. The agent cursor is always counted (it runs its own loop).", Tokens.Space.M)
        lateinit var measure: ToggleRow
        measure = toggleRow("Measure frames", "Then use Skynet normally (switch tabs, scroll, run a task)", FrameMonitor.on) { on ->
            if (on) FrameMonitor.start() else FrameMonitor.stop(); true
        }
        val box = mono("", Tokens.Space.M)
        val verdict = column()
        var lastVerdict: String? = null
        every(1_000) {
            measure.set(FrameMonitor.on)
            val all = FrameStats.shared.summaries()
            box.setIfChanged(if (all.isEmpty()) "No frames yet." else all.joinToString("\n") { it.line() })
            val v = all.joinToString { "${it.tag}:${it.meetsBudget}" }
            if (v != lastVerdict) {
                lastVerdict = v
                verdict.removeAllViews()
                all.forEach { verdict.status(it.meetsBudget, "${it.tag}: p95 ${"%.1f".format(it.p95Ms)} ms " + if (it.meetsBudget) "· within 16.6 ms" else "· over budget") }
            }
        }
        pop("Reset", Style.SECONDARY, compact = true, bottomDp = 0) { FrameStats.shared.reset(); box.text = "No frames yet." }
    }

    // ───────────────────────── Battery (FR-43) ─────────────────────────
    private fun LinearLayout.battery() {
        muted("Per feature, the last 24 hours: time it held the mic, camera, model or a poller, how often it started, and polls / alarms. " +
            "Features that did nothing are not listed. Kept on this phone only.", Tokens.Space.M)
        lastDay(this)
        heldResources()
    }

    private fun format(entries: List<DebugLog.Entry>): String {
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        val private = DebugLog.showPrivate
        return entries.joinToString("\n") { "${fmt.format(Date(it.time))} ${it.tag.padEnd(7)} ${it.text(private)}" }
    }
}

/** At most one emission per 250 ms, always ending on the latest (DebugLog can emit per line). */
@OptIn(kotlinx.coroutines.FlowPreview::class)
private fun <T> kotlinx.coroutines.flow.Flow<T>.throttled(): kotlinx.coroutines.flow.Flow<T> = conflate().onEach { kotlinx.coroutines.delay(250) }
