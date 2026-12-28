/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import android.animation.Animator
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Lang
import com.skynet.jarvis.ui.neo.Motion
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.NeoPopButton
import com.skynet.jarvis.ui.neo.breathe
import com.skynet.jarvis.ui.neo.enter
import com.skynet.jarvis.ui.neo.exit

/**
 * The small "Recording · Done / Cancel" card at the top of the screen while you demonstrate (FR-40),
 * then "Name it" with a text box. An accessibility overlay (no extra permission), NOT_FOCUSABLE while
 * recording so your taps go to the app; focusable only while you type the name. Created on demand,
 * removed when idle (no view, no animator held). Main thread only.
 */
object RecordingCard {
    private val main = Handler(Looper.getMainLooper())
    private var flow: WatchMe? = null
    private var wm: WindowManager? = null
    private var root: LinearLayout? = null
    private var lp: WindowManager.LayoutParams? = null
    private var dotAnim: Animator? = null
    private lateinit var heading: TextView
    private lateinit var sub: TextView
    private lateinit var field: EditText
    private lateinit var primary: NeoPopButton
    private lateinit var secondary: NeoPopButton
    private var shownPhase: WatchMe.Phase? = null

    fun bind(f: WatchMe) { flow = f }

    fun show() = main.post { flow?.state?.value?.let(::render) }

    /** Follows [WatchMe.state]. */
    fun render(s: WatchMe.State) = main.post {
        when (s.phase) {
            WatchMe.Phase.IDLE -> hide()
            WatchMe.Phase.RECORDING -> {
                if (root == null) attach() ?: return@post
                if (shownPhase != s.phase) recording()
                sub.text = when (s.steps) { 0 -> "Do it once, as usual."; 1 -> "1 step"; else -> "${s.steps} steps" } +
                    (s.app?.let { " · $it" } ?: "")
            }
            WatchMe.Phase.NAMING -> {
                if (root == null) attach() ?: return@post
                if (shownPhase != s.phase) naming(s)
            }
        }
        shownPhase = s.phase
    }

    private fun recording() {
        heading.text = "● Recording"
        heading.setTextColor(Neo.CRIT_TEXT)
        field.visibility = View.GONE
        primary.label = "Done"; secondary.label = "Cancel"
        primary.setOnClickListener { flow?.done("en") }
        secondary.setOnClickListener { flow?.cancel() }
        focusable(false)
        dotAnim?.cancel(); dotAnim = heading.breathe(min = 0.55f)
    }

    private fun naming(s: WatchMe.State) {
        dotAnim?.cancel(); dotAnim = null
        heading.text = "Name it"
        heading.setTextColor(Neo.TEXT)
        sub.text = "Say it the way you'll ask me${s.app?.let { ", like “search lofi on $it”" } ?: ""}. Words you typed become blanks."
        field.visibility = View.VISIBLE
        field.setText("")
        primary.label = "Save"; secondary.label = "Discard"
        primary.setOnClickListener { save() }
        secondary.setOnClickListener { flow?.cancel() }
        field.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_DONE) { save(); true } else false }
        focusable(true)
        field.requestFocus()
        root?.let { it.post { it.enter(riseDp = 6) } }
    }

    private fun save() {
        val f = flow ?: return
        val name = field.text?.toString().orEmpty().trim()
        if (name.isEmpty()) return
        val reply = f.name(name, Lang.detect(name))
        runCatching { com.skynet.jarvis.core.JarvisApp.graph.speaker.say(reply) }
        DebugLog.log("SKILL", "saved from the card")
    }

    private fun attach(): Unit? {
        val svc = JarvisAccessibilityService.instance ?: return null
        val ctx: Context = svc
        val w = ctx.getSystemService(WindowManager::class.java) ?: return null
        val d = { v: Number -> Neo.dp(ctx, v) }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Neo.box(Neo.SURFACE, Neo.STROKE, com.skynet.jarvis.ui.neo.Tokens.Stroke.HAIRLINE, ctx, radiusDp = com.skynet.jarvis.ui.neo.Tokens.Radius.FLOATING)
            setPadding(d(com.skynet.jarvis.ui.neo.Tokens.Space.L), d(com.skynet.jarvis.ui.neo.Tokens.Space.M), d(com.skynet.jarvis.ui.neo.Tokens.Space.L), d(com.skynet.jarvis.ui.neo.Tokens.Space.M))
            elevation = d(com.skynet.jarvis.ui.neo.Tokens.Elevation.FLOATING).toFloat()
        }
        heading = TextView(ctx).apply { textSize = com.skynet.jarvis.ui.neo.Tokens.Type.LABEL; typeface = Neo.bold; isAllCaps = true; letterSpacing = 0.18f }
        sub = TextView(ctx).apply { textSize = com.skynet.jarvis.ui.neo.Tokens.Type.SMALL; setTextColor(Neo.MUTED); typeface = Neo.body; setLineSpacing(0f, 1.15f) }
        field = EditText(ctx).apply {
            hint = "e.g. search lofi on YouTube"; setTextColor(Neo.TEXT); setHintTextColor(Neo.SUBTLE); textSize = com.skynet.jarvis.ui.neo.Tokens.Type.LEAD
            background = Neo.box(Neo.SURFACE_2, Neo.STROKE, com.skynet.jarvis.ui.neo.Tokens.Stroke.HAIRLINE, ctx); setPadding(d(com.skynet.jarvis.ui.neo.Tokens.Space.M), d(com.skynet.jarvis.ui.neo.Tokens.Space.M), d(com.skynet.jarvis.ui.neo.Tokens.Space.M), d(com.skynet.jarvis.ui.neo.Tokens.Space.M))
            minHeight = d(com.skynet.jarvis.ui.neo.Tokens.TOUCH_MIN_DP)
            imeOptions = EditorInfo.IME_ACTION_DONE; isSingleLine = true
        }
        primary = NeoPopButton(ctx, "Done", NeoPopButton.Style.PRIMARY, compact = true)
        secondary = NeoPopButton(ctx, "Cancel", NeoPopButton.Style.SECONDARY, compact = true)
        val full = { b: Int -> LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = d(b) } }
        card.addView(heading, full(com.skynet.jarvis.ui.neo.Tokens.Space.XS))
        card.addView(sub, full(com.skynet.jarvis.ui.neo.Tokens.Space.M))
        card.addView(field, full(com.skynet.jarvis.ui.neo.Tokens.Space.M))
        val buttons = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        // 48 dp touch targets.
        buttons.addView(secondary, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = d(com.skynet.jarvis.ui.neo.Tokens.Space.M) })
        buttons.addView(primary, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(buttons, full(0))

        val bounds = w.currentWindowMetrics
        val top = bounds.windowInsets.getInsets(WindowInsets.Type.statusBars()).top
        val p = WindowManager.LayoutParams(
            minOf(bounds.bounds.width() - 2 * d(12), d(480)), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = top + d(8)
            title = "Skynet recording card"
            windowAnimations = 0
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }
        return runCatching {
            w.addView(card, p)
            wm = w; root = card; lp = p
            card.alpha = 0f
            card.post { card.enter(riseDp = 8) }
            Unit
        }.onFailure { DebugLog.log("SKILL", "recording card failed: ${it.message}") }.getOrNull()
    }

    private fun focusable(on: Boolean) {
        val v = root ?: return
        val p = lp ?: return
        p.flags = if (on) p.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv() else p.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        runCatching { wm?.updateViewLayout(v, p) }
    }

    private fun hide() {
        dotAnim?.cancel(); dotAnim = null
        val v = root ?: return
        root = null; shownPhase = null
        val w = wm
        wm = null; lp = null
        v.exit(sinkDp = 6, durationMs = Motion.SHORT) { runCatching { w?.removeViewImmediate(v) } }
    }
}
