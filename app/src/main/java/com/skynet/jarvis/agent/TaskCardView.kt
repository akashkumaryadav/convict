/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.agent

import android.animation.Animator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import com.skynet.jarvis.ui.neo.Motion
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.Tokens
import com.skynet.jarvis.ui.neo.NeoPopButton
import com.skynet.jarvis.ui.neo.breathe
import com.skynet.jarvis.ui.neo.enter
import com.skynet.jarvis.ui.neo.exit
import com.skynet.jarvis.ui.neo.pop
import com.skynet.jarvis.ui.neo.smoothLayout
import kotlin.math.abs
import kotlin.math.sin

/**
 * The live task card: a rounded dark card with a lime status orb, the command, its steps (cascade in,
 * ✓ pops on completion, a failed step in muted red with the reason) and — on "your turn" — the
 * question with two buttons. Used by the floating overlay and the lock-screen panel.
 * Swipe down or × to dismiss. All motion via ui/neo/Motion (subtle, respects "remove animations").
 */
@SuppressLint("ViewConstructor")
class TaskCardView(
    ctx: Context,
    private val panel: Boolean,
    private val onDismiss: () -> Unit,
    private val onAnswer: (confirmationId: Int, yes: Boolean) -> Unit,
) : LinearLayout(ctx) {

    private fun dp(v: Number) = Neo.dp(context, v)

    private val orb = View(ctx).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Neo.ACCENT) }
    }
    private val status = TextView(ctx).apply {
        textSize = Tokens.Type.MICRO; typeface = Neo.bold; isAllCaps = true; letterSpacing = 0.18f; setTextColor(Neo.MUTED)
    }
    private val title = TextView(ctx).apply {
        textSize = Tokens.Type.LEAD; typeface = Neo.medium; setTextColor(Neo.TEXT); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
    }
    private val close = TextView(ctx).apply {
        text = "×"; textSize = 20f; setTextColor(Neo.MUTED); gravity = Gravity.CENTER
        contentDescription = "Dismiss task card"
        setOnClickListener { onDismiss() }
    }
    private val wave = Wave(ctx)
    private val transcript = TextView(ctx).apply { textSize = 14f; setTextColor(Neo.MUTED); typeface = Neo.body }
    private val stepsBox = LinearLayout(ctx).apply { orientation = VERTICAL }
    private val detail = TextView(ctx).apply { textSize = 12.5f; setTextColor(Neo.MUTED) }
    private val reply = TextView(ctx).apply { textSize = 14f; setTextColor(Neo.TEXT); setLineSpacing(0f, 1.15f) }
    private val question = TextView(ctx).apply { textSize = 14.5f; setTextColor(Neo.TEXT); typeface = Neo.medium; setLineSpacing(0f, 1.15f) }
    private val confirmBtn = NeoPopButton(ctx, "Yes", NeoPopButton.Style.PRIMARY, compact = true)
    private val cancelBtn = NeoPopButton(ctx, "Cancel", NeoPopButton.Style.SECONDARY, compact = true)
    private val turnBox = LinearLayout(ctx).apply { orientation = VERTICAL }

    private var shownTask = -1
    private var shownConfirm = -1
    private var rows = ArrayList<Row>()
    private var orbAnim: Animator? = null
    private var orbBreathing = false

    init {
        orientation = VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(Tokens.Radius.FLOATING).toFloat(); setColor(Neo.SURFACE); setStroke(dp(Tokens.Stroke.HAIRLINE), Neo.STROKE)
        }
        elevation = dp(Tokens.Elevation.FLOATING).toFloat()
        val p = dp(16); setPadding(p, dp(14), dp(10), p)

        val header = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(orb, LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(12) })
        val col = LinearLayout(ctx).apply { orientation = VERTICAL }
        col.addView(status)
        col.addView(title)
        header.addView(col, LayoutParams(0, WRAP_CONTENT, 1f))
        header.addView(close, LayoutParams(dp(Tokens.TOUCH_MIN_DP), dp(Tokens.TOUCH_MIN_DP)))
        addView(header, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val inner = LinearLayout(ctx).apply { orientation = VERTICAL; setPadding(dp(22), 0, dp(6), 0) }
        inner.addView(wave, LayoutParams(MATCH_PARENT, dp(28)).apply { topMargin = dp(8) })
        inner.addView(transcript, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        inner.addView(stepsBox, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        inner.addView(detail, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        inner.addView(reply, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        turnBox.addView(question, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val buttons = LinearLayout(ctx).apply { orientation = HORIZONTAL }
        buttons.addView(cancelBtn, LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(10) })
        buttons.addView(confirmBtn, LayoutParams(0, WRAP_CONTENT, 1f))
        turnBox.addView(buttons, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        inner.addView(turnBox, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        addView(inner, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        // Rows resize smoothly (a reason line appearing); rows and sections fade in via enter() themselves.
        stepsBox.smoothLayout()
        stepsBox.layoutTransition?.apply {
            disableTransitionType(android.animation.LayoutTransition.APPEARING)
            disableTransitionType(android.animation.LayoutTransition.DISAPPEARING)
        }
        listOf(wave, transcript, detail, reply, turnBox).forEach { it.visibility = GONE }
    }

    /** Draws [t]. Cheap to call on every state change: only what changed is touched/animated. */
    fun bind(t: TaskState) {
        val newTask = t.id != shownTask
        if (newTask) { shownTask = t.id; shownConfirm = -1; stepsBox.removeAllViews(); rows.clear() }

        title.text = if (t.phase == Phase.LISTENING && t.transcript == null) "Listening…" else t.title
        status.text = statusText(t)
        status.setTextColor(when (t.phase) {
            Phase.FAILED -> MUTED_RED
            Phase.YOUR_TURN, Phase.HANDED_OFF -> Neo.ACCENT
            else -> Neo.MUTED
        })
        paintOrb(t.phase)

        // Lock-screen panel: listening waveform + what was heard.
        val listening = panel && t.phase == Phase.LISTENING
        show(wave, listening)
        wave.running = listening
        show(transcript, panel && t.transcript != null && t.phase != Phase.LISTENING && !t.transcript.equals(t.title, ignoreCase = true))
        transcript.text = t.transcript?.let { "“$it”" }

        bindSteps(t, newTask)

        show(detail, !t.detail.isNullOrBlank())
        detail.text = t.detail
        // The reply often repeats a failed step's reason: say it once.
        show(reply, t.phase.terminal && !t.reply.isNullOrBlank() && t.steps.none { it.reason == t.reply })
        reply.text = t.reply

        val c = t.confirmation
        if (c != null && t.phase == Phase.YOUR_TURN) {
            if (c.id != shownConfirm) {
                shownConfirm = c.id
                question.text = c.question
                confirmBtn.label = c.confirmLabel
                cancelBtn.label = c.cancelLabel
                confirmBtn.isEnabled = true; cancelBtn.isEnabled = true
                confirmBtn.setOnClickListener { answer(c.id, true) }
                cancelBtn.setOnClickListener { answer(c.id, false) }
                turnBox.enter(delayMs = Motion.STAGGER, riseDp = 6)
            }
        } else if (turnBox.visibility == VISIBLE) {
            turnBox.exit(sinkDp = 4) { turnBox.visibility = GONE; turnBox.alpha = 1f; turnBox.translationY = 0f }
        }
    }

    private fun answer(id: Int, yes: Boolean) {
        confirmBtn.isEnabled = false; cancelBtn.isEnabled = false
        onAnswer(id, yes)
    }

    private fun bindSteps(t: TaskState, newTask: Boolean) {
        // A single-step task whose only step repeats the title is just noise.
        val steps = if (t.steps.size == 1 && t.steps[0].reason == null && t.steps[0].label.equals(t.title, true)) emptyList() else t.steps
        while (rows.size > steps.size) { stepsBox.removeView(rows.removeAt(rows.size - 1).view) }
        steps.forEachIndexed { i, s ->
            val row = rows.getOrNull(i)
            if (row == null) {
                val r = Row(context)
                rows += r
                stepsBox.addView(r.view, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(6) })
                r.bind(s, animate = false)
                r.view.enter(delayMs = Motion.STAGGER * minOf(i, 8) + if (newTask) Motion.STAGGER else 0, riseDp = 6)
            } else {
                row.bind(s, animate = true)
            }
        }
    }

    private fun statusText(t: TaskState): String = when (t.phase) {
        Phase.LISTENING -> "Skynet · listening"
        Phase.WORKING -> if (t.steps.size > 1) "Working · ${t.doneCount}/${t.steps.size}" else "Working"
        Phase.YOUR_TURN, Phase.HANDED_OFF -> "Your turn"
        Phase.DONE -> if (t.steps.size > 1) "Done · ${t.doneCount}/${t.steps.size}" else "Done"
        Phase.FAILED -> "Didn't finish"
        Phase.CANCELLED -> "Cancelled"
    }

    private fun paintOrb(p: Phase) {
        val color = when (p) {
            Phase.FAILED -> MUTED_RED
            Phase.CANCELLED -> Neo.FAINT
            else -> Neo.ACCENT
        }
        (orb.background as GradientDrawable).setColor(color)
        val breathe = p == Phase.WORKING || p == Phase.LISTENING
        if (breathe && !orbBreathing) { orbAnim = orb.breathe(); orbBreathing = true }
        if (!breathe && orbBreathing) { orbAnim?.cancel(); orbAnim = null; orbBreathing = false; if (p == Phase.DONE) orb.pop() }
    }

    fun stopAnimations() {
        orbAnim?.cancel(); orbAnim = null; orbBreathing = false
        wave.running = false
        rows.forEach { it.stop() }
    }

    override fun onDetachedFromWindow() {
        stopAnimations()
        super.onDetachedFromWindow()
    }

    private fun show(v: View, on: Boolean) {
        if (on && v.visibility != VISIBLE) v.enter(riseDp = 4, durationMs = Motion.SHORT)
        else if (!on && v.visibility != GONE) { v.animate().cancel(); v.visibility = GONE }
    }

    // ── swipe down to dismiss ──

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downY = 0f
    private var downX = 0f
    private var dragging = false

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downY = e.rawY; downX = e.rawX; dragging = false }
            MotionEvent.ACTION_MOVE -> {
                val dy = e.rawY - downY
                if (dy > slop && dy > abs(e.rawX - downX)) { dragging = true; return true }
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downY = e.rawY; downX = e.rawX; return true }
            MotionEvent.ACTION_MOVE -> {
                val dy = (e.rawY - downY).coerceAtLeast(0f)
                if (dy > slop) dragging = true
                if (dragging) { translationY = dy; alpha = (1f - dy / dp(160)).coerceIn(0.2f, 1f) }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val dy = e.rawY - downY
                if (dragging && dy > dp(56)) onDismiss()
                else animate().translationY(0f).alpha(1f).setDuration(Motion.SHORT).setInterpolator(Motion.EASE).start()
                dragging = false
                return true
            }
        }
        return super.onTouchEvent(e)
    }

    /** One step row: glyph + label (+ reason in muted red). */
    private class Row(ctx: Context) {
        val glyph = TextView(ctx).apply { textSize = 13f; gravity = Gravity.CENTER; typeface = Neo.bold }
        val label = TextView(ctx).apply { textSize = 13.5f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        val reason = TextView(ctx).apply { textSize = 12f; setTextColor(MUTED_RED); maxLines = 3; visibility = View.GONE }
        val view = LinearLayout(ctx).apply {
            orientation = HORIZONTAL
            addView(glyph, LayoutParams(Neo.dp(ctx, 18), WRAP_CONTENT).apply { rightMargin = Neo.dp(ctx, 10) })
            val col = LinearLayout(ctx).apply { orientation = VERTICAL; addView(label); addView(reason) }
            addView(col, LayoutParams(0, WRAP_CONTENT, 1f))
        }
        private var state: StepState? = null
        private var anim: Animator? = null

        fun bind(s: TaskStep, animate: Boolean) {
            label.text = s.label
            reason.text = s.reason
            reason.visibility = if (s.state == StepState.FAILED && !s.reason.isNullOrBlank()) View.VISIBLE else View.GONE
            if (s.state == state) return
            state = s.state
            stop()
            val (g, gc, lc) = when (s.state) {
                StepState.PENDING -> Triple("○", Neo.FAINT, Neo.MUTED)
                StepState.RUNNING -> Triple("●", Neo.ACCENT, Neo.TEXT)
                StepState.DONE -> Triple("✓", Neo.ACCENT, Neo.TEXT)
                StepState.FAILED -> Triple("✕", MUTED_RED, MUTED_RED)
                StepState.SKIPPED -> Triple("–", Neo.FAINT, Neo.SUBTLE)
            }
            glyph.text = g; glyph.setTextColor(gc); label.setTextColor(lc)
            when (s.state) {
                StepState.RUNNING -> anim = glyph.breathe(min = 0.35f, periodMs = 1100)
                StepState.DONE, StepState.FAILED -> if (animate) glyph.pop()
                else -> Unit
            }
        }

        fun stop() { anim?.cancel(); anim = null }
    }

    /** Subtle listening waveform: five soft lime bars, animated only while listening. */
    private class Wave(ctx: Context) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Neo.ACCENT }
        private val barW = Neo.dp(ctx, 4).toFloat()
        private val gap = Neo.dp(ctx, 5).toFloat()
        private var phase = 0f
        private var anim: ValueAnimator? = null
        var running = false
            set(v) {
                if (field == v) return
                field = v
                anim?.cancel(); anim = null
                if (v && Motion.enabled(context)) {
                    anim = ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat()).apply {
                        duration = 1600; repeatCount = ValueAnimator.INFINITE; interpolator = null
                        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
                        start()
                    }
                }
                invalidate()
            }

        override fun onDraw(c: Canvas) {
            val n = 5
            val w = barW
            val cy = height / 2f
            var x = 0f
            for (i in 0 until n) {
                val amp = if (running) 0.35f + 0.65f * ((sin(phase + i * 0.9f) + 1f) / 2f) else 0.3f
                val h = (height * 0.9f * amp).coerceAtLeast(w)
                paint.alpha = (110 + 145 * amp).toInt().coerceIn(0, 255)
                c.drawRoundRect(x, cy - h / 2, x + w, cy + h / 2, w / 2, w / 2, paint)
                x += w + gap
            }
        }

        override fun onDetachedFromWindow() { running = false; super.onDetachedFromWindow() }
    }

    companion object {
        /** Failure text: the red text ink (≥ 4.5:1 on the card; ContrastTest). */
        const val MUTED_RED: Int = Neo.CRIT_TEXT
    }
}
