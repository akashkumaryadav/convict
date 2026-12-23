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
import com.skynet.jarvis.net.NetConsent
import kotlinx.coroutines.Job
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
import com.skynet.jarvis.ui.neo.status
import com.skynet.jarvis.ui.neo.text
import com.skynet.jarvis.voice.SpeechInput
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SetupScreen(host: MainActivity) : Screen(host) {
    private lateinit var checklist: LinearLayout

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

        modelsCard(root)
        peopleCard(root)
        placesCard(root)
        preferencesCard(root)
        batteryCard(root)
        accessLogCard(root)
        privacyCard(root)
        aboutCard(root)
    }

    override fun onShown() { if (::checklist.isInitialized) renderChecklist(); g.models.refresh() }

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

    private fun privacyCard(root: LinearLayout) = root.card {
        label("Privacy · Internet log")
        muted("Skynet goes online only to download models — HTTPS, allowlist: ${NetPolicy.allowedDomains.joinToString()}.")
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
        pop("Clear access log", Style.SECONDARY, compact = true, bottomDp = 0) { scope.launch { Audit.dao().clear() } }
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
