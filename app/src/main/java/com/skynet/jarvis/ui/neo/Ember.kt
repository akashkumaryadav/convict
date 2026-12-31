/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.neo

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.skynet.jarvis.ui.neo.Tokens.Space
import com.skynet.jarvis.ui.neo.Tokens.Type

/**
 * The portfolio's Convict panel as reusable pieces: the glowing hero ground ([HeroPanel]), the copper
 * quote, the "convict · listening" terminal, the serif stat row and the mode pills. All static drawing:
 * nothing here animates except the terminal caret, which blinks only for a few seconds after new text.
 */

/**
 * The hero's ground: #171615 lit by a copper radial glow (78 %, 45 %) and a cool one from the bottom-left
 * corner, a faint dot grid that fades out to the right, a hairline edge and 22 dp corners. Shaders are
 * built once per size; the panel is recorded into the display list and not redrawn while the orb animates.
 */
class HeroPanel(private val ctx: Context) : Drawable() {
    private val r = Neo.dp(ctx, Tokens.Radius.HERO).toFloat()
    private val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Neo.BG }
    private val warm = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cool = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dots = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeWidth = Neo.dp(ctx, 1.4f).toFloat() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = Neo.dp(ctx, 1).toFloat(); color = Neo.STROKE
    }
    private val rect = RectF()
    private var grid = FloatArray(0)

    override fun onBoundsChange(b: Rect) {
        rect.set(b)
        val w = b.width().toFloat(); val h = b.height().toFloat()
        if (w <= 0 || h <= 0) return
        warm.shader = RadialGradient(b.left + w * 0.78f, b.top + h * 0.40f, maxOf(w, h) * 0.55f,
            intArrayOf(Tokens.Surface.GLOW_WARM, 0x003A2116), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        cool.shader = RadialGradient(b.left + w * 0.10f, b.top + h * 1.10f, maxOf(w, h) * 0.55f,
            intArrayOf(Tokens.Surface.GLOW_COOL, 0x0023262F), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        // The dot grid fades from opaque on the left to nothing at 75 % (the portfolio's CSS mask).
        dots.shader = LinearGradient(b.left.toFloat(), 0f, b.left + w * 0.75f, 0f,
            intArrayOf(Tokens.Grid.DOT, Tokens.Grid.DOT, 0x00FFFFFF), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
        val step = Neo.dp(ctx, Tokens.Grid.STEP).toFloat()
        val cols = (w * 0.75f / step).toInt() + 1; val rows = (h / step).toInt() + 1
        grid = FloatArray(cols * rows * 2)
        var k = 0
        for (y in 0 until rows) for (x in 0 until cols) {
            grid[k++] = b.left + step / 2 + x * step; grid[k++] = b.top + step / 2 + y * step
        }
    }

    override fun draw(c: Canvas) {
        c.drawRoundRect(rect, r, r, base)
        c.drawRoundRect(rect, r, r, cool)
        c.drawRoundRect(rect, r, r, warm)
        c.save()
        c.clipRect(rect.left + r / 2, rect.top + r / 2, rect.right - r / 2, rect.bottom - r / 2)
        c.drawPoints(grid, dots)
        c.restore()
        val s = edge.strokeWidth / 2
        c.drawRoundRect(rect.left + s, rect.top + s, rect.right - s, rect.bottom - s, r, r, edge)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(cf: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** A column on the [HeroPanel] ground. */
fun ViewGroup.hero(block: LinearLayout.() -> Unit): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    background = HeroPanel(context)
    val p = Neo.dp(context, Space.XL); setPadding(p, Neo.dp(context, Space.XL + Space.S), p, p)
    block()
}.also { add(it, Space.L) }

/**
 * Text with *starred* words in emphasis peach (the portfolio's `<em>`): "Say *“Convict”* and talk".
 * [emphFace] optionally sets their typeface too (bold inside a quote).
 */
fun emph(src: String, color: Int = Neo.ACCENT_EMPH, emphFace: android.graphics.Typeface? = null): CharSequence {
    val out = SpannableStringBuilder()
    var on = false
    var start = 0
    for (ch in src) {
        if (ch == '*') {
            if (on) {
                out.setSpan(ForegroundColorSpan(color), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (emphFace != null) out.setSpan(TypefaceSpan(emphFace), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else start = out.length
            on = !on
        } else out.append(ch)
    }
    return out
}

/** A pull quote: copper rule on the left, serif italic, *starred* words in bold peach. */
fun ViewGroup.quote(t: String, bottomDp: Int = Space.L): TextView {
    val tv = TextView(context).apply {
        text = emph(t, Neo.ACCENT_EMPH, Neo.heading)
        textSize = Type.LEAD + 1; typeface = Neo.quote; setTextColor(Neo.TEXT)
        setLineSpacing(0f, 1.25f)
        val rule = Neo.dp(context, Tokens.Stroke.QUOTE_RULE)
        val pad = Neo.dp(context, Space.L)
        setPadding(rule + pad, Neo.dp(context, 2), 0, Neo.dp(context, 2))
        background = object : Drawable() {
            val paint = Paint().apply { color = Neo.ACCENT_DEEP }
            override fun draw(c: Canvas) { c.drawRect(0f, 0f, rule.toFloat(), bounds.height().toFloat(), paint) }
            override fun setAlpha(alpha: Int) = Unit
            override fun setColorFilter(cf: ColorFilter?) = Unit
            @Deprecated("Deprecated in Java")
            override fun getOpacity() = PixelFormat.TRANSLUCENT
        }
    }
    add(tv, bottomDp)
    return tv
}

/** One serif number over a muted caption, for [stats]. */
class Stat(val value: TextView, val caption: TextView) {
    fun set(v: CharSequence, c: CharSequence? = null) {
        value.setIfChanged(v)
        if (c != null) caption.setIfChanged(c)
        (value.parent as? View)?.contentDescription = "$v ${caption.text}"
    }
}

/** The portfolio's stat row ("100 % on-device AI · 3 languages · …"), equal columns. */
fun ViewGroup.stats(vararg items: kotlin.Pair<String, String>, bottomDp: Int = Space.L): List<Stat> {
    val out = mutableListOf<Stat>()
    row(bottomDp) {
        gravity = Gravity.TOP
        items.forEach { (v, c) ->
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; isFocusable = true }
            val value = TextView(context).apply {
                text = v; textSize = Type.H1 - 4; typeface = Neo.heading; setTextColor(Neo.TEXT)
                letterSpacing = Type.TRACK_HEADING; fontFeatureSettings = "lnum"; maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val cap = TextView(context).apply {
                text = c; textSize = Type.CAPTION; typeface = Neo.body; setTextColor(Neo.MUTED); maxLines = 2
                setPadding(0, Neo.dp(context, 2), 0, 0)
            }
            col.addView(value); col.addView(cap)
            col.contentDescription = "$v $c"
            addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            out += Stat(value, cap)
        }
    }
    return out
}

/** Small rounded tags ("Kotlin", "Gemma 3n"): rgba(255,255,255,.08) pills, not interactive. */
fun ViewGroup.tags(vararg names: String, bottomDp: Int = Space.L): LinearLayout {
    val sv = android.widget.HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
    val r = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    names.forEach { n ->
        r.addView(TextView(context).apply {
            text = n; textSize = Type.CAPTION; typeface = Neo.medium; setTextColor(Neo.TEXT)
            val h = Neo.dp(context, Space.M); val v = Neo.dp(context, Space.XS + 1); setPadding(h, v, h, v)
            background = Neo.box(Neo.SURFACE_2, null, 0, context, Tokens.Radius.PILL)
        }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = Neo.dp(context, Space.S) })
    }
    sv.addView(r)
    add(sv, bottomDp)
    return r
}

/** The hand-written hint under the orb ("drag to spin · tap to talk"). Decorative: hidden from TalkBack. */
fun ViewGroup.handNote(t: String, bottomDp: Int = Space.S): TextView =
    text(t, Type.TITLE, Neo.SUBTLE, Neo.hand, bottomDp = bottomDp).apply {
        gravity = Gravity.CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

/**
 * The "convict · listening" terminal: three window dots and a status in the bar; then what Skynet heard
 * (mic glyph, typed out with a blinking caret) and what it made of it (a green RULE / DONE line).
 */
class Terminal internal constructor(
    val view: LinearLayout, private val status: TextView, private val said: TextView,
    private val badge: TextView, private val result: TextView,
) {
    private var typing: Runnable? = null
    /** Called for each typed character (Home pulses the orb with it, like the website's "convict:speak"). */
    var onType: (() -> Unit)? = null
    private var shownSaid = ""
    private var caretOn = true
    private var blinkUntil = 0L
    private val blink = object : Runnable {
        override fun run() {
            if (!view.isAttachedToWindow) return
            val now = android.os.SystemClock.uptimeMillis()
            caretOn = if (now < blinkUntil) !caretOn else true
            paintSaid(shownSaid.length)
            if (now < blinkUntil) view.postDelayed(this, 520)
        }
    }

    fun status(t: String) = status.setIfChanged(t)

    /**
     * Shows a new utterance, typed out (≈ 28 ms a character, at most ~1.2 s) unless motion is off, then
     * the result line. Same text again is free.
     */
    fun show(heard: String, badgeText: String?, outcome: String?, animate: Boolean = true) {
        val r = outcome.orEmpty()
        if (heard == shownSaid && result.text.toString() == r) return
        typing?.let(view::removeCallbacks)
        shownSaid = heard
        badge.visibility = if (badgeText != null && r.isNotEmpty()) View.VISIBLE else View.GONE
        badge.text = badgeText.orEmpty()
        val doAnimate = animate && Motion.enabled(view.context) && heard.isNotEmpty()
        if (!doAnimate) {
            paintSaid(heard.length); result.text = r; result.alpha = 1f
        } else {
            result.text = r; result.alpha = 0f
            val per = (1200L / heard.length.coerceAtLeast(1)).coerceIn(12L, 28L)
            var i = 0
            val step = object : Runnable {
                override fun run() {
                    i++
                    paintSaid(i.coerceAtMost(heard.length))
                    if (i % 3 == 0) onType?.invoke()
                    if (i < heard.length) view.postDelayed(this, per)
                    else result.animate().alpha(1f).setDuration(Motion.MEDIUM).start()
                }
            }
            typing = step
            view.post(step)
        }
        blinkUntil = android.os.SystemClock.uptimeMillis() + 6_000
        view.removeCallbacks(blink); view.postDelayed(blink, 520)
        view.contentDescription = "Heard: $heard. ${badgeText.orEmpty()} $r"
    }

    private fun paintSaid(n: Int) {
        val sb = SpannableStringBuilder("“").append(shownSaid, 0, n)
        if (n >= shownSaid.length && shownSaid.isNotEmpty()) sb.append("”")
        sb.append(" ")
        val caretStart = sb.length
        sb.append("▍")
        sb.setSpan(ForegroundColorSpan(if (caretOn) Neo.ACCENT_HOT else 0x00000000), caretStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        said.text = sb
    }
}

fun ViewGroup.terminal(statusText: String, bottomDp: Int = Space.L): Terminal {
    val ctx = context
    val box = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = Neo.box(Neo.TERMINAL, 0x1AFFFFFF, Tokens.Stroke.HAIRLINE, ctx, Tokens.Radius.TERMINAL)
        isFocusable = true
    }
    // Bar: three dots + "convict · listening".
    val bar = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        val h = Neo.dp(ctx, Space.M + 2); setPadding(h, Neo.dp(ctx, Space.S + 2), h, Neo.dp(ctx, Space.S + 2))
    }
    for (c in intArrayOf(0xFFE08A5F.toInt(), 0xFFE5C07A.toInt(), 0xFF9CBF8A.toInt())) {
        bar.addView(View(ctx).apply { background = Neo.box(c, null, 0, ctx, Tokens.Radius.PILL) },
            LinearLayout.LayoutParams(Neo.dp(ctx, 9), Neo.dp(ctx, 9)).apply { rightMargin = Neo.dp(ctx, 6) })
    }
    val status = TextView(ctx).apply {
        text = statusText; textSize = Type.LABEL; typeface = Neo.mono; setTextColor(Neo.SUBTLE); letterSpacing = 0.04f
        setPadding(Neo.dp(ctx, Space.S), 0, 0, 0)
    }
    bar.addView(status)
    box.addView(bar)
    box.addView(View(ctx).apply { setBackgroundColor(0x14FFFFFF) }, LinearLayout.LayoutParams(-1, Neo.dp(ctx, 1)))
    val pad = Neo.dp(ctx, Space.M + 2)
    val sayRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP
        setPadding(pad, Neo.dp(ctx, Space.M), pad, Neo.dp(ctx, Space.XS))
    }
    sayRow.addView(TextView(ctx).apply {
        text = "❯"; textSize = Type.SMALL; typeface = Neo.mono; setTextColor(Neo.ACCENT_HOT)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setPadding(0, 0, Neo.dp(ctx, Space.S), 0)
    })
    val said = TextView(ctx).apply { textSize = Type.SMALL; typeface = Neo.mono; setTextColor(Neo.TEXT); setLineSpacing(0f, 1.3f) }
    sayRow.addView(said, LinearLayout.LayoutParams(0, -2, 1f))
    box.addView(sayRow)
    val ruleRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(pad, Neo.dp(ctx, Space.XS), pad, Neo.dp(ctx, Space.M))
    }
    val badge = TextView(ctx).apply {
        textSize = Type.MICRO + 1; typeface = Neo.mono; setTextColor(Neo.RULE)
        paint.isFakeBoldText = true
        val h = Neo.dp(ctx, 6); setPadding(h, Neo.dp(ctx, 1), h, Neo.dp(ctx, 1))
        background = Neo.box(0x26A9D39A, null, 0, ctx, 4)
        visibility = View.GONE
    }
    ruleRow.addView(badge, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = Neo.dp(ctx, Space.S) })
    val result = TextView(ctx).apply { textSize = Type.SMALL; typeface = Neo.mono; setTextColor(Neo.RULE) }
    ruleRow.addView(result, LinearLayout.LayoutParams(0, -2, 1f))
    box.addView(ruleRow)
    add(box, bottomDp)
    return Terminal(box, status, said, badge, result)
}

/**
 * The orb's mode switcher: a rounded tray of glyph + label pills; the selected one is peach. Each pill is a
 * ≥ 48 dp target and reads as a selectable button to TalkBack. Returns a setter for the selected index.
 */
fun ViewGroup.modePills(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, bottomDp: Int = Space.XS): (Int) -> Unit {
    val ctx = context
    val tray = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = Neo.box(0xB3171615.toInt(), 0x1AFFFFFF, Tokens.Stroke.HAIRLINE, ctx, Tokens.Radius.PILL)
        val p = Neo.dp(ctx, 4); setPadding(p, p, p, p)
    }
    val views = labels.mapIndexed { i, l ->
        TextView(ctx).apply {
            text = l; textSize = Type.SMALL; typeface = Neo.medium; gravity = Gravity.CENTER
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            minHeight = Neo.dp(ctx, 40); minWidth = Neo.dp(ctx, Tokens.TOUCH_MIN_DP)
            val h = Neo.dp(ctx, Space.XS); setPadding(h, 0, h, 0)
            setOnClickListener { onSelect(i) }
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.isCheckable = true; info.isChecked = host.isSelected
                    info.className = android.widget.Button::class.java.name
                }
            }
        }.also { tray.addView(it, LinearLayout.LayoutParams(0, -2, 1f)) } // equal shares of the full width
    }
    var current = -1
    val paint: (Int) -> Unit = { idx ->
        if (idx != current) {
            current = idx
            views.forEachIndexed { i, tv ->
                val on = i == idx
                tv.isSelected = on
                tv.setTextColor(if (on) Neo.BG else 0xFFCFC6BB.toInt())
                tv.background = if (on) Neo.box(Neo.ACCENT, null, 0, ctx, Tokens.Radius.PILL) else null
            }
        }
    }
    paint(selected)
    add(tray, bottomDp)
    return paint
}
