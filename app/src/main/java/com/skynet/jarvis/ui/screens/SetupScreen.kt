/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.widget.LinearLayout
import androidx.core.app.NotificationManagerCompat
import com.skynet.jarvis.BuildConfig
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.AuditEntry
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.audit.Severity
import com.skynet.jarvis.core.Author
import com.skynet.jarvis.core.Confirmations
import com.skynet.jarvis.gestures.GestureKind
import com.skynet.jarvis.gestures.GestureMap
import com.skynet.jarvis.gestures.GestureTarget
import com.skynet.jarvis.gestures.TargetType
import com.skynet.jarvis.net.NetConsent
import kotlinx.coroutines.Job
import com.skynet.jarvis.brain.ModelStatus
import com.skynet.jarvis.models.ModelCatalog
import com.skynet.jarvis.models.ModelDownloadService
import com.skynet.jarvis.models.ModelKind
import com.skynet.jarvis.models.ModelState
import com.skynet.jarvis.net.NetPolicy
import com.skynet.jarvis.net.audit
import com.skynet.jarvis.ui.MainActivity
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.NeoPopButton.Style
import com.skynet.jarvis.ui.neo.card
import com.skynet.jarvis.ui.neo.chips
import com.skynet.jarvis.ui.neo.column
import com.skynet.jarvis.ui.neo.divider
import com.skynet.jarvis.ui.neo.h1
import com.skynet.jarvis.ui.neo.input
import com.skynet.jarvis.ui.neo.label
import com.skynet.jarvis.ui.neo.mono
import com.skynet.jarvis.ui.neo.muted
import com.skynet.jarvis.ui.neo.pop
import com.skynet.jarvis.ui.neo.slider
import com.skynet.jarvis.ui.neo.status
import com.skynet.jarvis.ui.neo.text
import com.skynet.jarvis.voice.SpeechInput
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SetupScreen(host: MainActivity) : Screen(host) {
    private lateinit var checklist: LinearLayout
    private var renderBanking: () -> Unit = {}

    override fun build(root: LinearLayout): Unit = with(root) {
        label("Setup")
        h1("Make it yours")
        muted("Everything below is one-time.", 18)

        card(accentTop = Neo.ACCENT) {
            label("Permissions")
            checklist = column()
            muted("Accessibility / Notification access greyed out? Settings → Apps → Skynet → ⋮ → Allow restricted settings.")
        }
        renderChecklist()

        bankingCard(root)
        modelsCard(root)
        voiceCard(root)
        voiceIdCard(root) // FR-41
        peopleCard(root)
        placesCard(root)
        root.card(accentTop = Neo.ACCENT) {
            label("Your data · Memory")
            muted("See, correct and delete what Skynet remembers: nicknames, places, routines, receipts, access history and learned habits.", 10)
            pop("Open Memory", Style.PRIMARY, compact = true, bottomDp = 0) { host.openMemory() }
        }
        preferencesCard(root)
        suggestionsCard(root)
        batteryCard(root)
        accessLogCard(root)
        privacyCard(root)
        aboutCard(root)
    }

    override fun onShown() { if (::checklist.isInitialized) renderChecklist(); renderBanking(); g.models.refresh() }

    private fun renderChecklist(): Unit = with(checklist) {
        removeAllViews()
        val p = host::has
        actionRow(p(Manifest.permission.RECORD_AUDIO), "Microphone", "Wake word & voice commands", "Grant") {
            host.withPermissions(arrayOf(Manifest.permission.RECORD_AUDIO)) { renderChecklist() }
        }
        actionRow(p(Manifest.permission.CAMERA), "Camera", "Hand gestures (front camera, on-device)", "Grant") {
            host.withPermissions(arrayOf(Manifest.permission.CAMERA)) { renderChecklist() }
        }
        actionRow(p(Manifest.permission.CALL_PHONE) && p(Manifest.permission.READ_PHONE_STATE), "Phone", "Place calls · know when a call ends", "Grant") {
            host.withPermissions(arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE)) { renderChecklist() }
        }
        actionRow(p(Manifest.permission.READ_CONTACTS), "Contacts", "Resolve “mom”, “papa”…", "Grant") {
            host.withPermissions(arrayOf(Manifest.permission.READ_CONTACTS)) { renderChecklist() }
        }
        actionRow(p(Manifest.permission.RECEIVE_SMS) && p(Manifest.permission.READ_SMS), "SMS", "Read bank alerts for the ledger", "Grant") {
            host.withPermissions(arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)) { renderChecklist() }
        }
        actionRow(p(Manifest.permission.POST_NOTIFICATIONS), "Notifications", "Alerts & one-tap confirmations", "Grant") {
            host.withPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) { renderChecklist() }
        }
        actionRow(p(Manifest.permission.ACCESS_FINE_LOCATION), "Location", "Know when you're at the shop", "Grant") {
            host.withPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) { renderChecklist() }
        }
        actionRow(p(Manifest.permission.ACCESS_BACKGROUND_LOCATION), "Location · all the time", "Needed for place triggers", "Allow") {
            host.withPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) { renderChecklist() }
        }
        divider()
        val a11y = com.skynet.jarvis.actions.A11y
        when (a11y.state(host)) {
            com.skynet.jarvis.actions.A11y.State.CONNECTED ->
                actionRow(true, "Accessibility", "Connected · Skynet's hands: tap, type, Back, swipes", "Open") { a11y.openSettings(host) }
            com.skynet.jarvis.actions.A11y.State.OFF ->
                actionRow(false, "Accessibility", "Off · needed for gestures and in-app actions", "Open") { a11y.openSettings(host) }
            com.skynet.jarvis.actions.A11y.State.ON_NOT_CONNECTED ->
                actionRow(null, "Accessibility", a11y.explain(host), if (a11y.canSelfHeal(host)) "Fix" else "Open") {
                    if (a11y.canSelfHeal(host)) { a11y.selfHeal(host); host.toast("Reconnecting…"); checklist.postDelayed({ renderChecklist() }, a11y.HEAL_GAP_MS + 1500) }
                    else a11y.openSettings(host)
                }
        }
        if (!a11y.canSelfHeal(host)) muted("Optional one-time setup from a computer, for self-repair and battery-saving location control:\n${a11y.ADB_GRANT}", 10)
        actionRow(NotificationManagerCompat.getEnabledListenerPackages(host).contains(host.packageName),
            "Notification access", "See WhatsApp messages & UPI alerts", "Open") {
            host.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        actionRow(host.getSystemService(android.app.NotificationManager::class.java).isNotificationPolicyAccessGranted,
            "Do Not Disturb access", "“DND on/off” commands and routines", "Open") {
            host.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
        actionRow(Settings.canDrawOverlays(host), "Display over apps", "Open apps from the background", "Open") {
            host.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${host.packageName}")))
        }
        actionRow(host.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(host.packageName),
            "Battery unrestricted", "Stops One UI from killing Skynet", "Allow") {
            @Suppress("BatteryLife")
            host.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${host.packageName}")))
        }
        actionRow(null, "Offline speech packs", "English (India) + Hindi recognition", "Get") {
            host.confirm("Download speech packs?", "Android's speech service (not Skynet) downloads the English (India) and Hindi " +
                "offline recognition packs from Google. Nothing about you is sent. After this, speech recognition runs offline.", "Allow") {
                com.skynet.jarvis.audit.Audit.record(com.skynet.jarvis.audit.Category.NETWORK, "You allowed: offline speech pack download (by Android)")
                SpeechInput(host, g.prefs).downloadLanguagePacks()
                host.toast("Requested — watch the notification shade")
            }
        }
    }

    private fun describe(s: ModelState?): Pair<Boolean?, String> = when (s) {
        null, ModelState.Missing -> false to "Not installed"
        is ModelState.Installed -> true to "${s.name} · ${mb(s.bytes)}"
        is ModelState.Downloading -> null to "${s.label}: ${mb(s.done)} / ${mb(s.total)}" + if (s.total > 0) " (${100 * s.done / s.total}%)" else ""
        is ModelState.Installing -> null to "Installing ${s.label}…"
        is ModelState.Failed -> false to s.message
    }

    private fun mb(b: Long) = if (b >= 1_000_000_000) "%.2f GB".format(b / 1e9) else if (b >= 1_000_000) "%.0f MB".format(b / 1e6) else "${b / 1000} KB"

    private fun modelsCard(root: LinearLayout) = root.card {
        label("Models · on-device")
        val status = column()
        scope.launch {
            g.models.state.collect { s ->
                status.removeAllViews()
                describe(s[ModelKind.WAKE]).let { (ok, t) -> status.actionRow(ok, "Wake word", t, null) }
                describe(s[ModelKind.LLM]).let { (ok, t) -> status.actionRow(ok, "Brain (Gemma)", t, null) }
                status.actionRow(true, "Hands", "Built into the app", null)
            }
        }
        // FR-12: what the brain is doing right now (loading, ready, timed out, no usable plan…).
        val brainState = column()
        scope.launch {
            g.llm.status.flow.collect { st ->
                brainState.removeAllViews()
                val ok = when (st.kind) {
                    ModelStatus.Kind.READY -> true
                    ModelStatus.Kind.LOADING -> null
                    else -> false
                }
                brainState.actionRow(ok, "Brain status", g.llm.status.label(), null)
            }
        }
        pop("Download wake word · 36 MB", Style.PRIMARY, compact = true) { host.downloadWithConsent(ModelCatalog.wake) }
        divider()
        muted("Gemma is free but license-gated: open the license page → accept → create a Read token → paste it.")
        val token = input(if (g.prefs.hfToken.isNotBlank()) "Token saved ✓ (paste to replace)" else "Hugging Face token (hf_…)",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        pop("Save token", Style.LIGHT, compact = true) {
            if (token.text.isNotBlank()) { g.prefs.hfToken = token.text.toString(); token.setText(""); token.hint = "Token saved ✓ (paste to replace)" }
        }
        pop("Open token page", Style.SECONDARY, compact = true) { host.openUrl("https://huggingface.co/settings/tokens") }
        ModelCatalog.llms.forEach { opt ->
            text(opt.label, 14f, Neo.TEXT, Neo.medium, bottomDp = 6)
            actionRow(null, "~${"%.1f".format(opt.approxBytes / 1e9)} GB", "Accept license first", "License") { opt.pageUrl?.let(host::openUrl) }
            pop("Download", Style.PRIMARY, compact = true, bottomDp = 18) { host.downloadWithConsent(opt) }
        }
        val custom = input("…or paste any .task link")
        pop("Download custom", Style.SECONDARY, compact = true) {
            val u = custom.text.toString().trim()
            if (u.startsWith("https://")) host.downloadWithConsent(ModelCatalog.custom(u)) else host.toast("Paste an https:// link")
        }
        pop("Import file from phone (.task / .zip)", Style.SECONDARY, compact = true) { host.pickModelFile() }
        pop("Pause downloads", Style.SECONDARY, compact = true, bottomDp = 0) { ModelDownloadService.cancelAll(host) }
    }

    /** Setup → Voice: how Skynet sounds. Everything here runs on the phone; network voices are never offered. */
    private fun voiceCard(root: LinearLayout) = root.card {
        val sp = g.speaker
        label("Voice")
        muted("How Skynet sounds. Speech is generated on this phone; voices that need the internet are never used.")

        text("Speech engine", 14f, Neo.TEXT, Neo.medium)
        val engineRow = column()
        val voices = column()
        fun renderVoices() {
            voices.removeAllViews()
            for ((lang, title) in listOf("en" to "English voice", "hi" to "Hindi voice")) {
                voices.text(title, 14f, Neo.TEXT, Neo.medium)
                if (sp.usesNeural(lang)) voices.muted("Using the neural voice: ${sp.neural.name(lang) ?: "installed"}. The system voice below is the fallback.")
                val list = sp.voices(lang).take(6)
                val current = if (lang == "hi") g.prefs.ttsVoiceHi else g.prefs.ttsVoiceEn
                val idx = list.indexOfFirst { it.name == current }.let { if (it < 0) 0 else it + 1 }
                if (list.isEmpty()) voices.muted(if (sp.ready.value) "No on-device ${title.substringBefore(' ')} voice in this engine." else "Starting the engine…")
                else voices.chips(listOf("Auto · ${list.first().label}") + list.map { it.label }, idx) { i ->
                    val name = if (i == 0) "" else list[i - 1].name
                    if (lang == "hi") g.prefs.ttsVoiceHi = name else g.prefs.ttsVoiceEn = name
                    sp.invalidate()
                    sp.preview(lang)
                }
                if (sp.ready.value && sp.needsBetterVoice(lang)) {
                    voices.muted((if (list.isEmpty()) "To get one" else "Only basic ${title.substringBefore(' ')} voices are installed. For a natural voice") +
                        ", install Google \"Speech Recognition & Synthesis\" → its settings → Install voice data → " +
                        "${if (lang == "hi") "Hindi (India)" else "English (India)"} (high quality), then pick that engine above.")
                    voices.pop("Open text-to-speech settings", Style.SECONDARY, compact = true) {
                        runCatching { host.startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
                            .onFailure { host.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                    }
                }
                voices.pop(if (lang == "hi") "Preview Hindi" else "Preview English", Style.LIGHT, compact = true) { sp.preview(lang) }
            }
        }
        fun renderEngines() {
            engineRow.removeAllViews()
            val engines = sp.engines()
            if (engines.isEmpty()) { engineRow.muted("No text-to-speech engine found."); return }
            val cur = sp.currentEngine()
            engineRow.chips(engines.map { it.second }, engines.indexOfFirst { it.first == cur }.coerceAtLeast(0)) { i ->
                if (engines[i].first != sp.currentEngine()) {
                    g.prefs.ttsVoiceEn = ""; g.prefs.ttsVoiceHi = "" // voice names are per engine
                    sp.setEngine(engines[i].first)
                }
            }
        }
        scope.launch { sp.changes.collect { renderEngines(); renderVoices() } }

        slider("Speed", g.prefs.ttsRate, 0.7f, 1.4f, 0.05f, { "%.2f×".format(it) }) {
            g.prefs.ttsRate = it; sp.preview(if (g.prefs.speechLang == "hi-IN") "hi" else "en")
        }
        slider("Pitch", g.prefs.ttsPitch, 0.8f, 1.2f, 0.05f, { "%.2f".format(it) }) {
            g.prefs.ttsPitch = it; sp.preview(if (g.prefs.speechLang == "hi-IN") "hi" else "en")
        }
        muted("1.00 is natural. Pitch applies to system voices only.")

        divider()
        text("Neural voice · on-device", 14f, Neo.TEXT, Neo.medium)
        muted("A more human-sounding voice (Piper, run by sherpa-onnx on this phone). One-time downloads from GitHub: " +
            "the engine (~39 MB, checksum-verified) and a voice per language (~21 MB). After that it works offline. " +
            "Falls back to the system voice if anything goes wrong.")
        chips(listOf("Use when installed", "System voice only"), if (g.prefs.neuralVoice) 0 else 1) {
            g.prefs.neuralVoice = it == 0; sp.warmUpNeural(); renderVoices()
        }
        val neuralStatus = column()
        scope.launch {
            g.models.state.collect { s ->
                neuralStatus.removeAllViews()
                describe(s[ModelKind.VOICE_ENGINE]).let { (ok, t) -> neuralStatus.actionRow(ok, "Engine", t, null) }
                for ((kind, title) in listOf(ModelKind.VOICE_EN to "English", ModelKind.VOICE_HI to "Hindi")) {
                    val st = s[kind]
                    describe(st).let { (ok, t) ->
                        neuralStatus.actionRow(ok, "Neural $title", t, if (st is ModelState.Installed) "Delete" else null) {
                            g.models.deleteVoice(kind); renderVoices()
                        }
                    }
                }
                renderVoices()
            }
        }
        pop("1 · Engine · ${ModelCatalog.voiceEngine.approxBytes / 1_000_000} MB", Style.PRIMARY, compact = true) {
            host.downloadWithConsent(ModelCatalog.voiceEngine)
        }
        ModelCatalog.voices.forEach { opt ->
            pop("2 · ${opt.label.removePrefix("Neural voice · ")} · ${opt.approxBytes / 1_000_000} MB", Style.SECONDARY, compact = true) {
                host.downloadWithConsent(opt)
            }
        }
        muted("Licenses: sherpa-onnx Apache-2.0 with espeak-ng GPL-3.0 (downloaded to this phone, not part of the app); " +
            "voices per their model cards (the Hindi voices are CC BY-NC-SA 4.0, personal use).")

        divider()
        text("Speak confirmations", 14f, Neo.TEXT, Neo.medium)
        val modes = Confirmations.entries
        chips(listOf("Always", "Short", "Only when needed"), modes.indexOf(Confirmations.of(g.prefs.confirmations))) {
            g.prefs.confirmations = modes[it].name
        }
        muted("For quick actions (scroll, volume, play/pause, Back): a short sentence, a word or two (\"Okay.\"), or just a soft tone.")
        text("What should Skynet call you?", 14f, Neo.TEXT, Neo.medium)
        val address = input(g.prefs.preferredAddress.ifBlank { "Optional — e.g. Akash, boss" })
        pop("Save", Style.LIGHT, compact = true, bottomDp = 0) {
            g.prefs.preferredAddress = address.text.toString()
            address.setText(""); address.hint = g.prefs.preferredAddress.ifBlank { "Optional — e.g. Akash, boss" }
            host.toast(if (g.prefs.preferredAddress.isBlank()) "Okay, no name" else "Okay, ${g.prefs.preferredAddress} — now and then")
        }
    }

    /**
     * FR-27…29 · Banking mode: the apps Skynet steps aside for (accessibility off while they're open),
     * one-tap suggestions for installed UPI / bank apps (never added on their own), and what it needs
     * to come back by itself.
     */
    private fun bankingCard(root: LinearLayout) = root.card(accentTop = Neo.ACCENT) {
        label("Banking mode")
        muted("BHIM and many bank apps refuse to run while an accessibility service from outside the Play Store is on. " +
            "While one of these apps is open, Skynet really turns its accessibility off (nothing is hidden from the app), " +
            "then turns it back on when you leave. It never reads, taps or types inside them.", 10)
        val list = column()
        val needs = column()
        text("Suggestions", 14f, Neo.TEXT, Neo.medium)
        val sugg = column()
        var installed: List<com.skynet.jarvis.safety.AppInfo> = emptyList()
        val apps = com.skynet.jarvis.safety.ProtectedApps
        val mode = com.skynet.jarvis.safety.BankingMode

        fun render() {
            list.removeAllViews()
            apps.all().forEach { a ->
                list.actionRow(true, apps.label(a.pkg), a.pkg, "Remove") {
                    apps.remove(a.pkg); Audit.record(Category.ACCESSIBILITY, "Banking mode: removed ${apps.label(a.pkg)}", dedupeMs = 0); render()
                }
            }
            if (apps.all().isEmpty()) list.muted("No protected apps. Skynet keeps accessibility on everywhere.")

            needs.removeAllViews()
            val usage = mode.hasUsageAccess(host)
            val grant = com.skynet.jarvis.actions.A11y.canSelfHeal(host)
            needs.actionRow(usage, "Usage access", if (usage) "Knows when the app leaves the screen" else "Lets Skynet notice when you leave the app", if (usage) "Open" else "Grant") {
                host.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
            needs.muted(when {
                usage && grant -> "Comes back on by itself about 2 seconds after you leave. Checks once a second, only while paused, for at most 30 minutes."
                grant -> "Without usage access you get a “Turn back on” notification instead."
                else -> "Without the one-time adb grant (Permissions above) you get a notification; turning it back on takes one tap in Accessibility."
            }, 10)

            sugg.removeAllViews()
            val offer = apps.suggestions(installed, host.packageName)
            if (offer.isEmpty()) sugg.muted(if (installed.isEmpty()) "Looking for UPI and bank apps…" else "No other UPI or bank apps found.", 0)
            offer.forEach { a ->
                sugg.actionRow(null, a.label, a.pkg, "Add") {
                    apps.add(a.pkg, a.label); Audit.record(Category.ACCESSIBILITY, "Banking mode: added ${a.label}", dedupeMs = 0); render()
                }
            }
        }
        renderBanking = ::render
        render()
        scope.launch {
            installed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { mode.installedApps(host) }
            render()
        }
    }

    private fun peopleCard(root: LinearLayout) = root.card {
        label("People")
        muted("Nicknames → contacts. mom/mummy/maa and papa/dad already mean the same.")
        val list = column()
        suspend fun refresh() {
            list.removeAllViews()
            g.memory.all().forEach { list.actionRow(true, it.alias, "${it.displayName} · ${it.phone}", null) }
        }
        scope.launch { refresh() }
        val alias = input("Nickname (mom, boss, bhai…)")
        pop("Pick from contacts", Style.PRIMARY, compact = true) {
            val nick = alias.text.toString().trim()
            if (nick.isEmpty()) { host.toast("Type the nickname first"); return@pop }
            host.pickContact { c ->
                scope.launch { g.memory.saveAlias(nick, c); host.toast("$nick → ${c.name}"); alias.setText(""); refresh() }
            }
        }
        val contact = input("…or type the contact name as saved")
        pop("Save by name", Style.LIGHT, compact = true, bottomDp = 0) {
            host.withPermissions(arrayOf(Manifest.permission.READ_CONTACTS)) {
                scope.launch {
                    val c = g.memory.saveAlias(alias.text.toString(), contact.text.toString())
                    host.toast(c?.let { "${alias.text} → ${it.name}" } ?: "No contact matching “${contact.text}” with a phone number")
                    if (c != null) { alias.setText(""); contact.setText(""); refresh() }
                }
            }
        }
    }

    private fun placesCard(root: LinearLayout) = root.card {
        label("Places")
        muted("Stand at the place, then save. Add the UPI ID from the shop's QR to enable “pay here”.")
        val list = column()
        suspend fun refresh() {
            list.removeAllViews()
            g.places.all().forEach { p ->
                list.actionRow(true, p.name, p.upiId?.let { "UPI $it" } ?: "No UPI ID", "Delete") {
                    scope.launch { g.places.delete(p.name); refresh() }
                }
            }
        }
        scope.launch { refresh() }
        val name = input("Name (regular shop, office…)")
        val upi = input("UPI ID (optional) e.g. store@ybl")
        val payee = input("Payee name (optional)")
        pop("Save current location", Style.LIGHT, compact = true, bottomDp = 0) {
            host.withPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)) {
                scope.launch {
                    val p = g.places.saveHere(name.text.toString(), upi.text.toString(), payee.text.toString())
                    host.toast(p?.let { "Saved ${it.name}" } ?: "Couldn't get location — is GPS on?")
                    if (p != null) { name.setText(""); upi.setText(""); payee.setText(""); refresh() }
                }
            }
        }
    }

    private fun preferencesCard(root: LinearLayout) = root.card {
        label("Preferences")
        text("Speech recognition language", 14f, Neo.TEXT, Neo.medium)
        val langs = listOf("en-IN", "hi-IN")
        chips(listOf("English (India)", "हिन्दी"), langs.indexOf(g.prefs.speechLang).coerceAtLeast(0)) { g.prefs.speechLang = langs[it] }
        muted("On Android 14+ Skynet also auto-switches between both for Hinglish.")
        text("Gesture direction", 14f, Neo.TEXT, Neo.medium)
        chips(listOf("Normal", "Flipped"), if (g.prefs.gestureMirrored) 0 else 1) { g.prefs.gestureMirrored = it == 0 }
        muted("Flip if swipes or the volume knob feel reversed (restart gesture mode).")
        pop("Edit gesture map", Style.SECONDARY, compact = true) { host.openGestures() }
        text("Conversation mode", 14f, Neo.TEXT, Neo.medium)
        chips(listOf("On — follow-ups without wake word", "Off"), if (g.prefs.conversationMode) 0 else 1) {
            g.prefs.conversationMode = it == 0
        }
        muted("After a reply Skynet listens ${g.prefs.conversationWindowMs / 1000}s for another command. Say \"bas\" or \"thanks\" to end.")
        text("Live task card", 14f, Neo.TEXT, Neo.medium)
        chips(listOf("On — floating card while working", "Off"), if (g.prefs.taskCard) 0 else 1) {
            g.prefs.taskCard = it == 0
            com.skynet.jarvis.agent.TaskOverlay.refresh()
        }
        muted("Shows steps, progress and \"your turn\" questions over other apps. The notification shows progress either way.")
        text("Show agent cursor", 14f, Neo.TEXT, Neo.medium)
        chips(listOf("On", "Off"), if (g.prefs.agentCursor) 0 else 1) { g.prefs.agentCursor = it == 0 }
        muted("A small pointer glides to whatever Skynet is about to tap, type into or scroll, with a label. Touch the screen any time to take over.")
        text("Air cursor", 14f, Neo.TEXT, Neo.medium)
        val airOn = GestureMap.load(host).global[GestureKind.POINT]?.type == TargetType.AIR_CURSOR
        chips(listOf("On — ☝ starts it", "Off"), if (airOn) 0 else 1) {
            GestureMap.set(host, null, GestureKind.POINT, if (it == 0) GestureTarget.of(TargetType.AIR_CURSOR) else null)
        }
        muted("In gesture mode, arm, then hold ☝ still: your fingertip moves a pointer. Pinch = tap, pinch-hold = long-press, pinch and move = drag, ✌ up/down = scroll, ✊ = back to gestures.")
        text("Screen tasks", 14f, Neo.TEXT, Neo.medium)
        val budgets = listOf(4, 8, 12, 20)
        chips(budgets.map { "$it screens" }, budgets.indexOf(g.prefs.agentScreenBudget).coerceAtLeast(1)) { g.prefs.agentScreenBudget = budgets[it] }
        muted("When the AI drives an app for you, it asks \"Keep going?\" after this many screens.")
        val visionCapable = com.skynet.jarvis.vision.VisionGate.isVisionModel(g.prefs.llmName)
        text("Describe unlabelled icons", 14f, Neo.TEXT, Neo.medium)
        chips(listOf("Off", "On (Gemma 3n)"), if (g.prefs.agentVision && visionCapable) 1 else 0) { i ->
            if (i == 1 && !visionCapable) { host.toast("Needs a Gemma 3n model (Setup → AI model)"); return@chips }
            g.prefs.agentVision = i == 1
            g.llm.visionWanted = i == 1 && visionCapable
        }
        muted("Only a crop of the one unlabelled button, on the phone. Never full screenshots, protected apps or secure screens. Applies the next time the model loads.")
        text("Lock screen panel", 14f, Neo.TEXT, Neo.medium)
        chips(listOf("On", "Off"), if (g.prefs.lockScreenPanel) 0 else 1) { g.prefs.lockScreenPanel = it == 0 }
        muted("Wake word on a locked phone: quick things (time, volume, media, torch, reminders) run right away; calls, messages, apps and screen control ask you to unlock first.")
        text("Cloud speech fallback", 14f, Neo.TEXT, Neo.medium)
        chips(listOf("Off — on-device only", "Allow Google cloud"), if (g.prefs.allowCloudSpeech) 1 else 0) { i ->
            if (i == 1 && !g.prefs.allowCloudSpeech) {
                host.confirm("Allow cloud speech?", "Only used if this phone's on-device recognizer is unavailable. " +
                    "Your voice audio would then be sent to Google to be transcribed.", "Allow") {
                    g.prefs.allowCloudSpeech = true
                    Audit.record(Category.MICROPHONE, "You allowed cloud speech fallback")
                }
            } else if (i == 0 && g.prefs.allowCloudSpeech) {
                g.prefs.allowCloudSpeech = false
                Audit.record(Category.MICROPHONE, "Cloud speech fallback turned off")
            }
        }
        muted("Off by default: your voice never leaves the phone.", 0)
    }

    /** Setup → Proactive suggestions: what Skynet may suggest, when, and how loudly. All learned on the phone. */
    private fun suggestionsCard(root: LinearLayout) = root.card {
        val prefs = g.prefs
        val engine = com.skynet.jarvis.suggest.SuggestionEngine
        label("Proactive suggestions")
        muted("Skynet notices what you do at similar times (only commands you give it, stored on this phone) and offers to do it — " +
            "always with the reason. Nothing leaves the phone.")
        text("Cards on Home", 14f, Neo.TEXT, Neo.medium)
        chips(listOf("On", "Off"), if (prefs.proactiveCards) 0 else 1) { prefs.proactiveCards = it == 0; scope.launch { engine.refresh("setup") } }
        text("Notifications", 14f, Neo.TEXT, Neo.medium)
        chips(listOf("On — max 3 a day", "Off"), if (prefs.proactiveNotifications) 0 else 1) {
            prefs.proactiveNotifications = it == 0; scope.launch { engine.refresh("setup") }
        }
        text("Quiet hours (no suggestion notifications)", 14f, Neo.TEXT, Neo.medium)
        val presets = listOf(23 * 60 to 7 * 60, 22 * 60 to 7 * 60, 0 to 8 * 60, 21 * 60 to 9 * 60)
        fun hm(m: Int) = "%02d:%02d".format(m / 60, m % 60)
        val cur = presets.indexOf(prefs.quietStartMin to prefs.quietEndMin)
        chips(presets.map { "${hm(it.first)}–${hm(it.second)}" }, cur) { i ->
            prefs.quietStartMin = presets[i].first; prefs.quietEndMin = presets[i].second
            scope.launch { engine.refresh("setup") }
        }
        text("Calendar", 14f, Neo.TEXT, Neo.medium)
        val calOn = prefs.suggestCalendar && host.has(Manifest.permission.READ_CALENDAR)
        chips(listOf("Off", "On — offer Do Not Disturb before meetings"), if (calOn) 1 else 0) { i ->
            if (i == 1) host.withPermissions(arrayOf(Manifest.permission.READ_CALENDAR)) {
                prefs.suggestCalendar = true
                Audit.record(Category.OTHER, "You allowed: calendar for meeting suggestions", dedupeMs = 0)
                scope.launch { engine.refresh("setup") }
            } else {
                prefs.suggestCalendar = false
                scope.launch { engine.refresh("setup") }
            }
        }
        muted("Off by default. Reads only start and end times of the next few hours' events, on the phone.", 12)
        val blocked = engine.neverCount()
        if (blocked > 0) pop("Show $blocked blocked suggestion(s) again", Style.SECONDARY, compact = true) {
            engine.resetNever(); host.toast("Blocked suggestions can appear again")
        }
        pop("Forget what Skynet learned", Style.SECONDARY, compact = true, bottomDp = 0) {
            host.confirm("Forget learned habits?", "Deletes Skynet's on-device activity log used for suggestions. Your rules and routines stay.", "Forget") {
                engine.forgetLearned(); host.toast("Forgotten")
            }
        }
    }

    private fun privacyCard(root: LinearLayout) = root.card {
        label("Privacy · Internet log")
        muted("Skynet goes online only to download models — HTTPS, allowlist: ${NetPolicy.allAllowed.joinToString()}.")
        val audit = text("", 13f, Neo.TEXT)
        val log = column()
        suspend fun refreshAudit() {
            val a = g.netLog.audit()
            audit.text = "Since boot — Android's counter for Skynet: ↓${mb(a.osRx)} ↑${mb(a.osTx)}\n" +
                "Logged by Skynet: ↓${mb(a.loggedRx)} ↑≈${mb(a.loggedTxApprox)}\n" +
                "Android's number includes TLS overhead (slightly higher). A big gap = unlogged traffic."
        }
        scope.launch {
            g.netLog.observe(30).collect { entries ->
                refreshAudit()
                log.removeAllViews()
                if (entries.isEmpty()) log.muted("No network requests yet.")
                val fmt = SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault())
                entries.forEach { e ->
                    val st = when (e.status) { 0 -> "BLOCKED"; -1 -> "FAILED"; else -> e.status.toString() }
                    log.mono("${fmt.format(Date(e.time))}  $st  ${e.url}\n  ${e.purpose} · ↓${mb(e.bytesIn)} · ${e.durationMs} ms${e.note?.let { " · $it" } ?: ""}", 10)
                }
            }
        }
        val grants = muted("")
        fun showGrants() {
            val a = NetConsent.active()
            grants.text = if (a.isEmpty()) "Internet: locked. Nothing can go online until you approve a download."
            else "Allowed right now: " + a.joinToString { it.purpose }
        }
        showGrants()
        pop("Revoke all internet permissions", Style.SECONDARY, compact = true) { NetConsent.revokeAll(); showGrants() }
        pop("Clear log", Style.SECONDARY, compact = true, bottomDp = 0) { scope.launch { g.netLog.clear() } }
    }

    private fun accessLogCard(root: LinearLayout) = root.card(accentTop = Neo.ACCENT) {
        label("Privacy · Access log")
        muted("Every time Skynet touches your data, by category. Android itself reports each access to this log, " +
            "including access by libraries inside the app. Stored only on this phone, kept 90 days.")
        val alarm = column()
        val week = System.currentTimeMillis() - 7L * 24 * 3600_000
        scope.launch {
            Audit.dao().flaggedSince(week).collect { n ->
                alarm.removeAllViews()
                alarm.status(n == 0, if (n == 0) "Nothing suspicious in the last 7 days" else "$n suspicious or blocked event(s) in 7 days. See ⚠ Flagged")
            }
        }
        val counts = text("", 12f, Neo.MUTED, Neo.mono)
        scope.launch {
            Audit.dao().counts(System.currentTimeMillis() - 24L * 3600_000).collect { list ->
                val m = list.associate { it.category to it.n }
                counts.text = "Last 24 h  " + Category.entries.filter { (m[it.name] ?: 0) > 0 }
                    .joinToString("  ·  ") { "${it.label} ${m[it.name]}" }.ifEmpty { "no access" }
            }
        }
        val cats = Category.entries.toList()
        val list = column()
        var job: Job? = null
        fun show(i: Int) {
            job?.cancel()
            val flow = when (i) {
                0 -> Audit.dao().observe(60)
                1 -> Audit.dao().observeFlagged(60)
                else -> Audit.dao().observe(cats[i - 2].name, 60)
            }
            job = scope.launch { flow.collect { entries -> renderAudit(list, entries) } }
        }
        chips(listOf("All", "⚠ Flagged") + cats.map { it.label }, 0) { show(it) }
        show(0)
        pop("Export all logs to a file", Style.LIGHT, compact = true) { host.exportLogs() }
        pop("Delete single entries (Memory)", Style.SECONDARY, compact = true) { host.openMemory() }
        pop("Clear access log", Style.SECONDARY, compact = true, bottomDp = 0) {
            host.confirm("Clear the whole access log?", "Deletes every entry. New accesses are still recorded.", "Clear") { scope.launch { Audit.dao().clear() } }
        }
    }

    private fun renderAudit(list: LinearLayout, entries: List<AuditEntry>) {
        list.removeAllViews()
        if (entries.isEmpty()) { list.muted("Nothing recorded."); return }
        val fmt = SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault())
        entries.forEach { e ->
            val cat = runCatching { Category.valueOf(e.category) }.getOrDefault(Category.OTHER)
            val (tag, color) = when (e.severity) {
                Severity.BLOCKED.name -> "⛔ BLOCKED · " to Neo.CRIT
                Severity.SUSPICIOUS.name -> "⚠ SUSPICIOUS · " to Neo.SERIOUS
                else -> "" to Neo.MUTED
            }
            list.text("$tag${cat.label.uppercase()}  ·  ${fmt.format(Date(e.time))}", 10f, color, Neo.heading, tracking = 0.08f, bottomDp = 2)
            list.text(e.what + (e.detail?.let { " — $it" } ?: ""), 13f, Neo.TEXT, bottomDp = if (e.source == null) 10 else 2)
            e.source?.let { list.mono("by $it", 10) }
        }
    }

    private fun aboutCard(root: LinearLayout) = root.card {
        label("About")
        text("Skynet ${BuildConfig.VERSION_NAME}", 18f, Neo.TEXT, Neo.heading, caps = true, tracking = 0.06f, bottomDp = 4)
        text("Created by ${Author.NAME}", 14f, Neo.TEXT, Neo.medium, bottomDp = 2)
        muted(Author.COPYRIGHT + "\nSource: " + Author.SOURCE)
        val sha = Author.signerSha256(host)
        status(Author.isOfficialBuild(host),
            if (Author.isOfficialBuild(host)) "Official build: signed with ${Author.NAME}'s key"
            else "Not an official build: signed with a different key")
        mono("Signing certificate SHA-256\n${Author.shortFingerprint(sha)}", 0)
    }
}
