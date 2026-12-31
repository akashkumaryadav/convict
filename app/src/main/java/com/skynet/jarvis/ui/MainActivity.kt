/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.skynet.jarvis.core.ContactRef
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.core.KillSwitch
import com.skynet.jarvis.models.ModelDownloadService
import com.skynet.jarvis.models.ModelOption
import com.skynet.jarvis.net.NetConsent
import com.skynet.jarvis.net.NetPolicy
import com.skynet.jarvis.gestures.GestureKind
import com.skynet.jarvis.gestures.GestureService
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.Tokens
import androidx.lifecycle.repeatOnLifecycle
import com.skynet.jarvis.ui.neo.enterChildren
import com.skynet.jarvis.ui.neo.Motion
import com.skynet.jarvis.ui.screens.DebugScreen
import com.skynet.jarvis.ui.screens.GesturesScreen
import com.skynet.jarvis.ui.screens.HomeScreen
import com.skynet.jarvis.ui.screens.MemoryScreen
import com.skynet.jarvis.ui.screens.ReceiptsScreen
import com.skynet.jarvis.ui.screens.MoneyScreen
import com.skynet.jarvis.ui.screens.RulesScreen
import com.skynet.jarvis.ui.screens.Screen
import com.skynet.jarvis.ui.screens.SetupScreen
import com.skynet.jarvis.voice.JarvisService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Shell: header with live status, a scrolling screen, and a bottom tab bar. */
class MainActivity : ComponentActivity() {
    private lateinit var container: FrameLayout
    private lateinit var statusPill: TextView
    private val tabViews = mutableListOf<TextView>()
    private val tabBars = mutableListOf<View>()
    private var current: Screen? = null
    private var currentIndex = -1
    private var screenJob: Job? = null

    private val tabs: List<Pair<String, (MainActivity) -> Screen>> = listOf(
        "Home" to ::HomeScreen, "Rules" to ::RulesScreen, "Money" to ::MoneyScreen,
        "Setup" to ::SetupScreen, "Debug" to ::DebugScreen,
    )

    private var pendingGrant: (() -> Unit)? = null
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val cb = pendingGrant; pendingGrant = null
        when {
            result.values.all { it } -> cb?.invoke()
            // Denied before with "don't ask again" (or twice): Android won't show the prompt any more.
            result.filterValues { !it }.keys.none(::shouldShowRequestPermissionRationale) -> {
                toast("Android won't ask again — turn it on in Settings → Permissions")
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            else -> toast("Permission needed for that")
        }
        current?.onShown()
    }

    private var exportPrivate = false
    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val withPrivate = exportPrivate
        exportPrivate = false
        if (uri != null) lifecycleScope.launch {
            runCatching { com.skynet.jarvis.core.LogExport.writeTo(this@MainActivity, uri, withPrivate) }
                .onSuccess { toast("Logs exported (${it / 1024} KB)${if (withPrivate) " — with private details" else ""}") }
                .onFailure { toast("Export failed: ${it.message}") }
        }
    }

    /**
     * Save debug + access + internet logs to a file you choose. Redacted (FR-22) unless you tick
     * "include private details", which warns first.
     */
    fun exportLogs() {
        val box = android.widget.CheckBox(this).apply {
            text = "Include private details"; setTextColor(Neo.TEXT); textSize = 14f
            buttonTintList = android.content.res.ColorStateList.valueOf(Neo.ACCENT)
        }
        val warn = TextView(this).apply {
            text = "Phone numbers, UPI IDs, amounts, message text and saved contact names are redacted. " +
                "Tick the box only if you need them, and share the file carefully."
            setTextColor(Neo.MUTED); textSize = 13f
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = Neo.dp(context, 22); setPadding(p, Neo.dp(context, 8), p, 0)
            addView(warn); addView(box)
        }
        box.setOnCheckedChangeListener { _, on ->
            warn.setTextColor(if (on) Neo.WARN else Neo.MUTED)
            warn.text = if (on) "⚠ The file will contain names, numbers, amounts and message previews from your phone. Anyone you share it with can read them."
                else "Phone numbers, UPI IDs, amounts, message text and saved contact names are redacted. Tick the box only if you need them, and share the file carefully."
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Export logs").setView(body)
            .setPositiveButton("Choose file") { _, _ ->
                exportPrivate = box.isChecked
                exportLauncher.launch(com.skynet.jarvis.core.LogExport.suggestedName())
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private var pendingContact: ((ContactRef) -> Unit)? = null
    /** System contact picker: works even without the Contacts permission (one-time access to the picked row). */
    private val contactLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val cb = pendingContact; pendingContact = null
        val uri = res.data?.data ?: return@registerForActivityResult
        val proj = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
        runCatching {
            contentResolver.query(uri, proj, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val number = c.getString(1)
                    if (number.isNullOrBlank()) toast("That contact has no phone number")
                    else cb?.invoke(ContactRef(c.getString(0) ?: number, number))
                }
            }
        }.onFailure { toast("Couldn't read that contact: ${it.message}") }
    }
    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) JarvisApp.graph.scope.launch { JarvisApp.graph.models.import(uri) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Neo.BG)
        }
        // Edge-to-edge (enforced on Android 15): pad for status/nav bars and the keyboard.
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        root.addView(header(), LinearLayout.LayoutParams(-1, -2))
        container = FrameLayout(this)
        root.addView(container, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(bottomBar(), LinearLayout.LayoutParams(-1, -2))
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentIndex == SUB_SCREEN) go(returnTo) else if (currentIndex != TAB_HOME) go(TAB_HOME) else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })

        // Only while Skynet is on screen: the pill's 400 ms re-check never runs in the background (FR-43).
        lifecycleScope.launch { repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { drivePill() } }
        // FR-42: frame metrics only while Debug → Frames is measuring.
        lifecycleScope.launch { com.skynet.jarvis.ui.FrameMonitor.measuring.collect { FrameMonitor.sync(this@MainActivity, resumed) } }
        go(intent?.getIntExtra(EXTRA_TAB, TAB_HOME) ?: TAB_HOME)
        if (KillSwitch.isOff(this)) offerTurnOn()
    }

    /**
     * FR-20 / FR-12: the pill follows the assistant state (and briefly the model status) as it changes,
     * keeps ON / OFF visible when idle, and polls the services' on/off flags.
     */
    private suspend fun drivePill() {
        val model = JarvisApp.graph.llm.status
        var kind = model.kind
        var kindSince = android.os.SystemClock.elapsedRealtime()
        val tracker = com.skynet.jarvis.agent.TaskTracker.shared
        var state = tracker.assistant.value
        var stateSince = kindSince - StatusPill.RESULT_MS - 1 // an old result from before the app opened doesn't flash
        var last: Pill? = null
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (model.kind != kind) { kind = model.kind; kindSince = now }
            if (tracker.assistant.value != state) { state = tracker.assistant.value; stateSince = now }
            val pill = StatusPill.of(state, JarvisService.running, GestureService.running, kind, now - kindSince, now - stateSince)
            if (pill != last) { paintPill(pill, animate = last != null); last = pill }
            // Wake on a state change right away; otherwise re-check the service flags now and then.
            kotlinx.coroutines.withTimeoutOrNull(400) {
                kotlinx.coroutines.flow.merge(tracker.assistant, model.flow)
                    .drop(2).first()
            }
        }
    }

    private fun paintPill(p: Pill, animate: Boolean) {
        val (fill, stroke, ink) = when (p.tone) {
            PillTone.OFF -> Triple(Neo.BG, Neo.STROKE, Neo.MUTED)
            PillTone.ON -> Triple(Neo.ACCENT, Neo.ACCENT, Neo.BG)
            PillTone.BUSY -> Triple(Neo.ACCENT_TINT, Neo.ACCENT_DEEP, Neo.ACCENT)
            PillTone.ATTENTION -> Triple(Neo.WARN, Neo.WARN, Neo.BG)
            PillTone.ERROR -> Triple(Neo.BG, Neo.CRIT, Neo.CRIT_TEXT)
        }
        // Only animate real changes: a quick settle-in, not a flash every poll.
        if (animate && Motion.enabled(this)) {
            statusPill.scaleX = 0.92f; statusPill.scaleY = 0.92f; statusPill.alpha = 0.4f
            statusPill.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(Motion.MEDIUM).setInterpolator(Motion.EASE).start()
        }
        statusPill.text = p.text
        statusPill.contentDescription = "Status: " + p.text.substringAfter("  ")
        statusPill.setTextColor(ink)
        statusPill.background = Neo.box(fill, stroke, 1, this, Tokens.Radius.PILL)
    }

    private fun header(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val h = Neo.dp(context, Tokens.Space.XL); setPadding(h, Neo.dp(context, Tokens.Space.M), Neo.dp(context, Tokens.Space.S), Neo.dp(context, Tokens.Space.S))
        addView(TextView(context).apply {
            // The portfolio's brand mark: serif name, a hairline, then a quiet tagline.
            text = com.skynet.jarvis.ui.neo.emph("Skynet  *·*  ", Neo.ACCENT_DEEP)
            append(android.text.SpannableString("on-device").apply {
                setSpan(android.text.style.TypefaceSpan(Neo.body), 0, length, 0)
                setSpan(android.text.style.AbsoluteSizeSpan(13, true), 0, length, 0)
                setSpan(android.text.style.ForegroundColorSpan(Neo.SUBTLE), 0, length, 0)
            })
            textSize = 22f; typeface = Neo.heading; letterSpacing = -0.01f; setTextColor(Neo.TEXT)
            isAccessibilityHeading = true
            contentDescription = "Skynet"
        }, LinearLayout.LayoutParams(0, -2, 1f))
        statusPill = TextView(context).apply {
            textSize = Tokens.Type.MICRO; typeface = Neo.bold; letterSpacing = 0.12f
            val p = Neo.dp(context, Tokens.Space.M); setPadding(p, Neo.dp(context, Tokens.Space.S), p, Neo.dp(context, Tokens.Space.S))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        addView(statusPill)
        addView(android.widget.ImageView(context).apply {
            setImageResource(com.skynet.jarvis.R.drawable.ic_power); contentDescription = "Kill switch: turn Skynet completely off"
            val p = Neo.dp(context, Tokens.Space.M); setPadding(p, p, p, p)
            setOnClickListener { askKill() }
        }, LinearLayout.LayoutParams(Neo.dp(context, Tokens.TOUCH_MIN_DP), Neo.dp(context, Tokens.TOUCH_MIN_DP)).apply { leftMargin = Neo.dp(context, Tokens.Space.XS) })
    }

    /** Kill switch: stops everything and exits; see core/KillSwitch. Also a Quick Settings tile. */
    fun askKill() = confirm("Turn Skynet completely off?",
        "Stops listening, gestures, downloads, alarms, place triggers and the AI model, and disables " +
            "everything that could wake Skynet (boot, SMS, notifications, accessibility). Uses no battery until you turn it on again. " +
            "Your rules, people, places and history are kept.\n\nTip: add the “Skynet” Quick Settings tile for one-tap on/off.",
        "Turn off") { lifecycleScope.launch { finishAndRemoveTask(); KillSwitch.turnOff(this@MainActivity) } }

    private fun offerTurnOn() {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Skynet is off")
            .setMessage("Nothing is running and nothing can wake it. Turn it back on? Whatever was running before (listening, gestures) restarts.")
            .setCancelable(false)
            .setPositiveButton("Turn on") { _, _ -> lifecycleScope.launch {
                val needsA11y = KillSwitch.turnOn(this@MainActivity)
                toast("Skynet is on"); current?.onShown()
                if (needsA11y) confirm("Turn accessibility back on",
                    "Android switched off Skynet's accessibility service while it was off. Gestures and app control need it: " +
                        "Settings → Accessibility → Installed apps → Skynet → On.\n\nTo make this automatic next time, run once from a computer:\n${com.skynet.jarvis.actions.A11y.ADB_GRANT}",
                    "Open settings") { com.skynet.jarvis.actions.A11y.openSettings(this@MainActivity) }
            } }
            .setNegativeButton("Keep off") { _, _ -> finishAndRemoveTask() }
            .show()
    }

    private fun bottomBar(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        // A hairline above the tabs instead of a filled bar (the portfolio's nav: plain, with a copper underline).
        background = android.graphics.drawable.LayerDrawable(arrayOf(
            android.graphics.drawable.ColorDrawable(Neo.BG),
            android.graphics.drawable.InsetDrawable(android.graphics.drawable.ColorDrawable(Neo.STROKE), 0, 0, 0, 0),
        )).apply { setLayerHeight(1, Neo.dp(context, 1)) }
        tabs.forEachIndexed { i, (name, _) ->
            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setOnClickListener { go(i) }
                contentDescription = "$name tab"
                minimumHeight = Neo.dp(context, Tokens.TOUCH_MIN_DP + Tokens.Space.S)
            }
            val bar = View(context)
            cell.addView(bar, LinearLayout.LayoutParams(Neo.dp(context, Tokens.Space.XXL), Neo.dp(context, Tokens.Stroke.ACCENT_BAR_H)))
            val tv = TextView(context).apply {
                text = name; textSize = Tokens.Type.SMALL; typeface = Neo.medium
                gravity = Gravity.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setPadding(0, Neo.dp(context, Tokens.Space.M), 0, Neo.dp(context, Tokens.Space.L))
            }
            cell.addView(tv, LinearLayout.LayoutParams(-1, -2))
            tabViews += tv; tabBars += bar
            addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    fun go(index: Int) {
        if (index == currentIndex) return
        show(tabs[index].second(this), index)
    }

    /** Tab index to return to from a sub-screen (Gestures editor), which has no tab of its own. */
    private var returnTo = TAB_HOME

    /**
     * Gesture map editor — reached from Home, Setup and Debug (no tab, keeps the bottom bar readable).
     * @param kind preselect a gesture (opens its target picker); @param pkg preselect an app scope;
     * @param customId open one of your recorded gestures' picker instead.
     */
    fun openGestures(kind: GestureKind? = null, pkg: String? = null, customId: String? = null) =
        openSub(GesturesScreen(this, kind, pkg, customId))

    /** Memory (FR-18): everything Skynet remembers, to inspect, correct and delete. From Home and Setup. */
    fun openMemory() = openSub(MemoryScreen(this))

    /** Receipts (FR-21): what each request asked for and what really happened. From Home and Memory. */
    fun openReceipts() = openSub(ReceiptsScreen(this))

    private fun openSub(screen: Screen) {
        if (currentIndex >= 0) returnTo = currentIndex
        show(screen, SUB_SCREEN)
    }

    private fun show(screen: Screen, index: Int) {
        current?.onHide()
        screenJob?.cancel()
        val job = SupervisorJob()
        screenJob = job
        screen.scope = CoroutineScope(Dispatchers.Main.immediate + job)
        current = screen
        currentIndex = index
        tabViews.forEachIndexed { i, tv ->
            tv.setTextColor(if (i == index) Neo.ACCENT else Neo.SUBTLE)
            tv.typeface = if (i == index) Neo.bold else Neo.medium
            (tv.parent as? View)?.isSelected = i == index
        }
        FrameMonitor.screen = screen.frameTag
        tabBars.forEachIndexed { i, b ->
            val selected = i == index
            val wasSelected = (b.tag as? Boolean) == true
            b.tag = selected
            b.background = if (selected) Neo.box(Neo.ACCENT_DEEP, null, 0, this, Tokens.Stroke.ACCENT_BAR_H) else null
            // The copper underline grows from its centre on the newly selected tab.
            if (selected && !wasSelected && Motion.enabled(this)) {
                b.scaleX = 0f
                b.animate().scaleX(1f).setDuration(Motion.MEDIUM).setInterpolator(Motion.EASE).start()
            }
        }

        container.removeAllViews()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = Neo.dp(context, Tokens.Space.XL); setPadding(p, Neo.dp(context, Tokens.Space.S), p, Neo.dp(context, Tokens.Space.XXL))
        }
        screen.build(column)
        container.addView(ScrollView(this).apply { isFillViewport = true; addView(column) })
        // Subtle entrance: the screen's top-level blocks cascade in (≈40 ms apart, 10 dp rise).
        column.enterChildren(maxStaggered = 6)
    }

    private var resumed = false

    override fun onResume() {
        super.onResume()
        resumed = true
        FrameMonitor.sync(this, true)
        JarvisApp.graph.models.refresh()
        current?.onShown()
    }

    override fun onPause() {
        resumed = false
        FrameMonitor.sync(this, false)
        super.onPause()
    }

    override fun onStop() {
        com.skynet.jarvis.core.Power.flush() // keep the last 24 h of battery accounting across a process kill
        super.onStop()
    }

    override fun onDestroy() {
        current?.onHide()
        screenJob?.cancel()
        super.onDestroy()
    }

    // ---- helpers for screens ----
    fun has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun withPermissions(perms: Array<String>, then: () -> Unit) {
        if (perms.all(::has)) then() else { pendingGrant = then; permissionLauncher.launch(perms) }
    }

    fun pickModelFile() = importLauncher.launch(arrayOf("*/*"))

    fun pickContact(then: (ContactRef) -> Unit) {
        pendingContact = then
        contactLauncher.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
    }

    /** Nothing goes online without this: shows exactly what will be sent, then grants one purpose. */
    fun downloadWithConsent(opt: ModelOption) {
        opt.integrityProblem?.let { toast(it); return } // fail closed: an unpinned model never goes online
        val host = Uri.parse(opt.url).host.orEmpty()
        val token = JarvisApp.graph.prefs.hfToken.isNotBlank() && NetPolicy.sendsToken(host)
        confirm("Go online to download?", "${opt.label}\n\n" + NetConsent.disclosure(host, token), "Allow download") {
            NetConsent.grant(opt.purpose)
            ModelDownloadService.start(this, opt)
        }
    }

    fun confirm(title: String, message: String, yes: String, onYes: () -> Unit) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title).setMessage(message)
            .setPositiveButton(yes) { _, _ -> onYes() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** The browser does the networking here, not Skynet. */
    fun openUrl(link: String) = startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))

    fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    companion object {
        const val EXTRA_TAB = "tab"
        const val TAB_HOME = 0
        const val SUB_SCREEN = -2
        const val TAB_RULES = 1
        const val TAB_MONEY = 2
        const val TAB_SETUP = 3
        const val TAB_DEBUG = 4
    }
}
