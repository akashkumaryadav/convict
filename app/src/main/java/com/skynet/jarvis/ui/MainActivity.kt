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
import com.skynet.jarvis.ui.neo.enterChildren
import com.skynet.jarvis.ui.neo.Motion
import com.skynet.jarvis.ui.screens.DebugScreen
import com.skynet.jarvis.ui.screens.GesturesScreen
import com.skynet.jarvis.ui.screens.HomeScreen
import com.skynet.jarvis.ui.screens.MoneyScreen
import com.skynet.jarvis.ui.screens.RulesScreen
import com.skynet.jarvis.ui.screens.Screen
import com.skynet.jarvis.ui.screens.SetupScreen
import com.skynet.jarvis.voice.JarvisService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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

    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) lifecycleScope.launch {
            runCatching { com.skynet.jarvis.core.LogExport.writeTo(this@MainActivity, uri) }
                .onSuccess { toast("Logs exported (${it / 1024} KB)") }
                .onFailure { toast("Export failed: ${it.message}") }
        }
    }

    /** Save debug + access + internet logs to a file you choose. */
    fun exportLogs() = exportLauncher.launch(com.skynet.jarvis.core.LogExport.suggestedName())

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

        lifecycleScope.launch {
            while (isActive) {
                val on = JarvisService.running
                val gest = GestureService.running
                val label = when {
                    on && gest -> "●  LISTENING · ✋"
                    on -> "●  LISTENING"
                    gest -> "✋  GESTURES"
                    else -> "○  OFF"
                }
                // Only animate real changes: a quick settle-in, not a flash every poll.
                if (statusPill.text.toString() != label && statusPill.text.isNotEmpty() && Motion.enabled(this@MainActivity)) {
                    statusPill.scaleX = 0.92f; statusPill.scaleY = 0.92f; statusPill.alpha = 0.4f
                    statusPill.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(Motion.MEDIUM).setInterpolator(Motion.EASE).start()
                }
                statusPill.text = label
                statusPill.setTextColor(if (on || gest) Neo.BG else Neo.MUTED)
                statusPill.background = Neo.box(if (on || gest) Neo.ACCENT else Neo.BG, if (on || gest) Neo.ACCENT else Neo.STROKE, 1, this@MainActivity)
                delay(800)
            }
        }
        go(intent?.getIntExtra(EXTRA_TAB, TAB_HOME) ?: TAB_HOME)
        if (KillSwitch.isOff(this)) offerTurnOn()
    }

    private fun header(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val h = Neo.dp(context, 20); setPadding(h, Neo.dp(context, 14), h, Neo.dp(context, 10))
        addView(TextView(context).apply {
            text = "SKYNET"; textSize = 20f; typeface = Neo.heading; letterSpacing = 0.32f; setTextColor(Neo.TEXT)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        statusPill = TextView(context).apply {
            textSize = 10f; typeface = Neo.bold; letterSpacing = 0.16f
            val p = Neo.dp(context, 10); setPadding(p, Neo.dp(context, 6), p, Neo.dp(context, 6))
        }
        addView(statusPill)
        addView(android.widget.ImageView(context).apply {
            setImageResource(com.skynet.jarvis.R.drawable.ic_power); contentDescription = "Kill switch"
            val p = Neo.dp(context, 8); setPadding(p, p, 0, p)
            setOnClickListener { askKill() }
        }, LinearLayout.LayoutParams(Neo.dp(context, 40), Neo.dp(context, 40)))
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
        background = Neo.box(Neo.SURFACE, null, 0, context)
        tabs.forEachIndexed { i, (name, _) ->
            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setOnClickListener { go(i) }
                contentDescription = name
            }
            val bar = View(context)
            cell.addView(bar, LinearLayout.LayoutParams(Neo.dp(context, 24), Neo.dp(context, 3)))
            val tv = TextView(context).apply {
                text = name.uppercase(); textSize = 11f; typeface = Neo.bold; letterSpacing = 0.14f
                gravity = Gravity.CENTER
                setPadding(0, Neo.dp(context, 12), 0, Neo.dp(context, 14))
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
    fun openGestures(kind: GestureKind? = null, pkg: String? = null, customId: String? = null) {
        if (currentIndex >= 0) returnTo = currentIndex
        show(GesturesScreen(this, kind, pkg, customId), SUB_SCREEN)
    }

    private fun show(screen: Screen, index: Int) {
        current?.onHide()
        screenJob?.cancel()
        val job = SupervisorJob()
        screenJob = job
        screen.scope = CoroutineScope(Dispatchers.Main.immediate + job)
        current = screen
        currentIndex = index
        tabViews.forEachIndexed { i, tv -> tv.setTextColor(if (i == index) Neo.TEXT else Neo.FAINT) }
        tabBars.forEachIndexed { i, b ->
            val selected = i == index
            val wasSelected = (b.tag as? Boolean) == true
            b.tag = selected
            b.setBackgroundColor(if (selected) Neo.ACCENT else android.graphics.Color.TRANSPARENT)
            // The lime underline grows from its centre on the newly selected tab.
            if (selected && !wasSelected && Motion.enabled(this)) {
                b.scaleX = 0f
                b.animate().scaleX(1f).setDuration(Motion.MEDIUM).setInterpolator(Motion.EASE).start()
            }
        }

        container.removeAllViews()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = Neo.dp(context, 20); setPadding(p, Neo.dp(context, 8), p, Neo.dp(context, 32))
        }
        screen.build(column)
        container.addView(ScrollView(this).apply { isFillViewport = true; addView(column) })
        // Subtle entrance: the screen's top-level blocks cascade in (≈40 ms apart, 10 dp rise).
        column.enterChildren(maxStaggered = 6)
    }

    override fun onResume() {
        super.onResume()
        JarvisApp.graph.models.refresh()
        current?.onShown()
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
