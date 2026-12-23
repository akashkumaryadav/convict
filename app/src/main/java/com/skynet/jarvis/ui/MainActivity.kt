package com.skynet.jarvis.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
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
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.gestures.GestureService
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.screens.DebugScreen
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
        if (result.values.all { it }) cb?.invoke() else toast("Permission needed for that")
        current?.onShown()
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
                if (currentIndex != TAB_HOME) go(TAB_HOME) else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })

        lifecycleScope.launch {
            while (isActive) {
                val on = JarvisService.running
                val gest = GestureService.running
                statusPill.text = when {
                    on && gest -> "●  LISTENING · ✋"
                    on -> "●  LISTENING"
                    gest -> "✋  GESTURES"
                    else -> "○  OFF"
                }
                statusPill.setTextColor(if (on || gest) Neo.BG else Neo.MUTED)
                statusPill.background = Neo.box(if (on || gest) Neo.ACCENT else Neo.BG, if (on || gest) Neo.ACCENT else Neo.STROKE, 1, this@MainActivity)
                delay(800)
            }
        }
        go(intent?.getIntExtra(EXTRA_TAB, TAB_HOME) ?: TAB_HOME)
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
        current?.onHide()
        screenJob?.cancel()
        val job = SupervisorJob()
        screenJob = job
        val screen = tabs[index].second(this).also { it.scope = CoroutineScope(Dispatchers.Main.immediate + job) }
        current = screen
        currentIndex = index
        tabViews.forEachIndexed { i, tv -> tv.setTextColor(if (i == index) Neo.TEXT else Neo.FAINT) }
        tabBars.forEachIndexed { i, b -> b.setBackgroundColor(if (i == index) Neo.ACCENT else android.graphics.Color.TRANSPARENT) }

        container.removeAllViews()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = Neo.dp(context, 20); setPadding(p, Neo.dp(context, 8), p, Neo.dp(context, 32))
        }
        screen.build(column)
        container.addView(ScrollView(this).apply { isFillViewport = true; addView(column) })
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

    /** The browser does the networking here, not Skynet. */
    fun openUrl(link: String) = startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))

    fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    companion object {
        const val EXTRA_TAB = "tab"
        const val TAB_HOME = 0
        const val TAB_RULES = 1
        const val TAB_MONEY = 2
        const val TAB_SETUP = 3
        const val TAB_DEBUG = 4
    }
}
