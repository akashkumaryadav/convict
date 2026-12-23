package com.skynet.jarvis.ui

import android.Manifest
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.lifecycleScope
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.gestures.GestureService
import com.skynet.jarvis.models.ModelCatalog
import com.skynet.jarvis.models.ModelDownloadService
import com.skynet.jarvis.models.ModelKind
import com.skynet.jarvis.models.ModelState
import com.skynet.jarvis.net.NetPolicy
import com.skynet.jarvis.net.audit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.skynet.jarvis.rules.Describe
import com.skynet.jarvis.voice.JarvisService
import com.skynet.jarvis.voice.SpeechInput
import com.skynet.jarvis.voice.WakeWordDetector
import kotlinx.coroutines.launch

/**
 * Setup + control panel. Deliberately plain Views (no Compose) to keep the build light.
 * Everything here can also be done by voice once set up.
 */
class MainActivity : ComponentActivity() {
    private val g by lazy { JarvisApp.graph }
    private lateinit var status: TextView
    private lateinit var rulesView: LinearLayout
    private lateinit var output: TextView
    private lateinit var spendView: TextView

    private val requestPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 60, 40, 60) }
        setContentView(ScrollView(this).apply { addView(root) })

        root.title("Skynet — say \"Convict\"")
        status = root.text("")

        root.section("0 · Models (download on the phone)")
        val modelStatus = root.text("")
        lifecycleScope.launch {
            g.models.state.collect { s ->
                modelStatus.text = "Wake word: ${describe(s[ModelKind.WAKE])}\nBrain (LLM): ${describe(s[ModelKind.LLM])}\nHands: ✅ built into the app"
                refreshStatus()
            }
        }
        root.button("⬇ Download wake-word model (36 MB, no login)") { ModelDownloadService.start(this, ModelCatalog.wake) }
        root.text("Gemma needs a free Hugging Face account: open the model page → accept Google's license → " +
            "Settings → Access Tokens → create a Read token → paste it here.")
        val token = root.edit("Hugging Face token (hf_…)", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        if (g.prefs.hfToken.isNotBlank()) token.hint = "Token saved ✓ (paste to replace)"
        root.button("Save token") {
            if (token.text.isNotBlank()) { g.prefs.hfToken = token.text.toString(); token.setText(""); token.hint = "Token saved ✓ (paste to replace)" }
        }
        root.button("Open Hugging Face token page") { openInBrowser("https://huggingface.co/settings/tokens") }
        ModelCatalog.llms.forEach { opt ->
            root.button("⬇ ${opt.label} (~${opt.approxBytes / 100_000_000 / 10.0} GB)") { ModelDownloadService.start(this, opt) }
            root.button("    open license page") { opt.pageUrl?.let(::openInBrowser) }
        }
        val customUrl = root.edit("…or paste any .task model link (huggingface.co)")
        root.button("⬇ Download custom model") {
            val u = customUrl.text.toString().trim()
            if (u.startsWith("https://")) ModelDownloadService.start(this, ModelCatalog.custom(u)) else toast("Paste an https:// link")
        }
        root.button("⏸ Pause/cancel downloads (they resume later)") { ModelDownloadService.cancelAll(this) }
        root.button("📁 Import a model file downloaded in the browser (.task / .zip)") {
            importModel.launch(arrayOf("*/*"))
        }

        root.section("1 · Setup (once)")
        root.button("Grant permissions") {
            requestPerms.launch(arrayOf(
                Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA,
                Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.CALL_PHONE,
                Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CONTACTS,
                Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS,
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
            ))
        }
        root.button("Allow background location (for shop/office triggers)") {
            requestPerms.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
        }
        root.button("Enable Accessibility (Skynet's hands)") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        root.button("Enable Notification access (WhatsApp/UPI)") { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        root.button("Allow display over other apps") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        root.button("Disable battery optimisation") {
            @Suppress("BatteryLife")
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        root.button("Download offline speech (English India + Hindi)") {
            SpeechInput(this, g.prefs).downloadLanguagePacks()
            toast("Requested — check the notification shade for download progress")
        }
        root.button("Speech language: toggle en-IN / hi-IN") {
            g.prefs.speechLang = if (g.prefs.speechLang == "en-IN") "hi-IN" else "en-IN"
            refreshStatus()
        }

        root.section("2 · Run")
        root.button("▶ Start Skynet (listen for \"Convict\")") { JarvisService.start(this); refreshStatus() }
        root.button("■ Stop Skynet") { stopService(Intent(this, JarvisService::class.java)); refreshStatus() }
        root.button("🎙 Talk now") { JarvisService.start(this, talk = true) }
        root.button("✋ Gesture mode on/off") {
            if (GestureService.running) stopService(Intent(this, GestureService::class.java))
            else startForegroundService(Intent(this, GestureService::class.java))
            root.postDelayed({ refreshStatus() }, 500)
        }
        root.button("Gesture directions feel reversed? Flip") {
            g.prefs.gestureMirrored = !g.prefs.gestureMirrored
            toast("Flipped. Restart gesture mode.")
        }

        root.section("3 · Type a command (English / Hindi / Hinglish)")
        val cmd = root.edit("e.g. if mom messages today reply I'll call at 8")
        output = root.text("")
        root.button("Run") {
            val text = cmd.text.toString().trim()
            if (text.isEmpty()) return@button
            output.text = "…thinking"
            lifecycleScope.launch {
                output.text = g.router.handle(text) { q -> runOnUiThread { output.text = "$q → auto-yes" }; "yes" }
            }
        }

        root.section("4 · Who is who")
        val alias = root.edit("Nickname (mom, papa, boss)")
        val contact = root.edit("Contact name as saved in phone (e.g. Mummy)")
        root.button("Save nickname") {
            lifecycleScope.launch {
                val c = g.memory.saveAlias(alias.text.toString(), contact.text.toString())
                toast(c?.let { "${alias.text} → ${it.name} (${it.phone})" } ?: "Contact not found")
            }
        }

        root.section("5 · Places (stand at the place, then save)")
        val placeName = root.edit("Name (regular shop, office, home)")
        val upi = root.edit("UPI ID from the shop's QR (optional), e.g. sharmastore@ybl")
        val payee = root.edit("Payee name (optional)")
        root.button("Save current location") {
            lifecycleScope.launch {
                val p = g.places.saveHere(placeName.text.toString(), upi.text.toString(), payee.text.toString())
                toast(p?.let { "Saved ${it.name} (${"%.5f".format(it.lat)}, ${"%.5f".format(it.lng)})" }
                    ?: "Couldn't get location — check permissions/GPS")
            }
        }

        root.section("6 · Money")
        val budget = root.edit("Monthly budget ₹ (total)", InputType.TYPE_CLASS_NUMBER)
        root.button("Set budget") {
            budget.text.toString().toDoubleOrNull()?.let { g.budget.setBudget(it, null); toast("Budget set"); refreshSpend() }
        }
        spendView = root.text("")

        root.section("7 · Active automations")
        rulesView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(rulesView)

        root.section("8 · Internet log (every request Skynet makes)")
        root.text("Skynet only goes online to download models: HTTPS only, allowlist: ${NetPolicy.allowedDomains.joinToString()}.")
        val audit = root.text("")
        val logView = root.text("")
        root.button("Refresh traffic check") { lifecycleScope.launch { audit.text = auditText() } }
        root.button("Clear log") { lifecycleScope.launch { g.netLog.clear(); audit.text = auditText() } }
        lifecycleScope.launch {
            g.netLog.observe(100).collect { entries ->
                audit.text = auditText()
                logView.text = if (entries.isEmpty()) "No network requests yet." else entries.joinToString("\n\n") { e ->
                    val t = SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault()).format(Date(e.time))
                    val status = when (e.status) { 0 -> "BLOCKED"; -1 -> "FAILED"; else -> e.status.toString() }
                    "$t · $status · ${e.method} ${e.url}\n   ${e.purpose} · ↓${mb(e.bytesIn)} ↑≈${e.bytesOutApprox} B · ${e.durationMs} ms" +
                        (e.note?.let { " · $it" } ?: "")
                }
            }
        }

        lifecycleScope.launch {
            g.ruleStore.observe().collect { rules ->
                rulesView.removeAllViews()
                if (rules.isEmpty()) rulesView.text("None yet. Try: \"every day at 7 send good morning to Rahul\"")
                rules.forEach { r ->
                    rulesView.text("• ${Describe.rule(r)}")
                    rulesView.button("   delete") { lifecycleScope.launch { g.ruleStore.delete(r.id); g.scheduler.cancel(r.id) } }
                }
            }
        }
    }

    private val importModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) g.scope.launch { g.models.import(uri) }
    }

    private fun openInBrowser(link: String) =
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) // the browser does the networking, not Skynet

    private fun mb(b: Long) = if (b >= 1_000_000) "%.1f MB".format(b / 1e6) else "${b / 1000} KB"

    private fun describe(s: ModelState?): String = when (s) {
        null, ModelState.Missing -> "❌ not installed"
        is ModelState.Installed -> "✅ ${s.name} (${mb(s.bytes)})"
        is ModelState.Downloading ->
            "⬇ ${s.label}: ${mb(s.done)} / ${mb(s.total)}" + if (s.total > 0) " (${100 * s.done / s.total}%)" else ""
        is ModelState.Installing -> "⚙ installing ${s.label}…"
        is ModelState.Failed -> "⚠ ${s.message}"
    }

    private suspend fun auditText(): String {
        val a = g.netLog.audit()
        return "Since phone boot — Android's own counter for this app: ↓${mb(a.osRx)} ↑${mb(a.osTx)}\n" +
            "Logged by Skynet: ↓${mb(a.loggedRx)} ↑≈${mb(a.loggedTxApprox)}\n" +
            "(Android's number includes TLS/header overhead so it's slightly higher; a big gap would mean unlogged traffic.)"
    }

    override fun onResume() {
        super.onResume()
        g.models.refresh()
        refreshStatus()
        refreshSpend()
    }

    private fun refreshStatus() {
        val wake = WakeWordDetector(this) {}
        val handModel = runCatching { assets.list("")?.contains("hand_landmarker.task") == true }.getOrDefault(false)
        val notifAccess = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        val battery = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        fun ok(b: Boolean) = if (b) "✅" else "❌"
        status.text = buildString {
            appendLine("${ok(JarvisService.running)} Skynet listening   ${ok(GestureService.running)} Gesture mode")
            appendLine("${ok(wake.modelPresent)} Wake-word model   ${ok(g.llm.available)} LLM model   ${ok(handModel)} Hand model")
            appendLine("${ok(JarvisAccessibilityService.instance != null)} Accessibility   ${ok(notifAccess)} Notification access")
            appendLine("${ok(battery)} Battery unrestricted   🗣 Speech: ${g.prefs.speechLang}")
            if (!g.llm.available) appendLine("LLM missing → only simple commands work (see README)")
        }
    }

    private fun refreshSpend() {
        lifecycleScope.launch {
            val total = g.ledger.spent("month").toInt()
            val cats = g.ledger.byCategory("month").entries.sortedByDescending { it.value }
                .joinToString("\n") { "   ${it.key}: ₹${it.value.toInt()}" }
            val limit = g.budget.budget(null)?.let { " / ₹${it.toInt()} budget" } ?: ""
            spendView.text = "This month: ₹$total$limit\n$cats"
        }
    }

    // --- tiny view DSL ---
    private fun LinearLayout.title(t: String) = TextView(context).apply {
        text = t; textSize = 24f; setTypeface(typeface, Typeface.BOLD); setPadding(0, 0, 0, 20)
    }.also(::addView)

    private fun LinearLayout.section(t: String) = TextView(context).apply {
        text = t; textSize = 18f; setTypeface(typeface, Typeface.BOLD); setPadding(0, 40, 0, 10)
    }.also(::addView)

    private fun LinearLayout.text(t: String) = TextView(context).apply { text = t; textSize = 14f }.also(::addView)

    private fun LinearLayout.edit(hint: String, type: Int = InputType.TYPE_CLASS_TEXT) = EditText(context).apply {
        this.hint = hint; inputType = type; layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
    }.also(::addView)

    private fun LinearLayout.button(label: String, onClick: (View) -> Unit) = Button(context).apply {
        text = label; isAllCaps = false; setOnClickListener(onClick)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
    }.also(::addView)

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
}
