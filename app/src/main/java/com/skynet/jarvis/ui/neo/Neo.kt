/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.neo

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Skynet's design tokens — a dark, high-contrast "neo-pop" language:
 * near-black canvas, sharp-cornered cards with hairline borders, condensed uppercase
 * headings with wide tracking, and 3D pop buttons (see [NeoPopButton]).
 *
 * Data colors follow the dataviz rules: one validated blue for marks (passes the dark
 * lightness band + 3:1 on SURFACE), status colors reserved and always paired with an icon
 * + label, and all text in text inks — never the series color.
 */
object Neo {
    // Surfaces & ink
    val BG = Color.parseColor("#0D0D0D")
    val SURFACE = Color.parseColor("#161616")
    val SURFACE_2 = Color.parseColor("#1F1F1F")
    val STROKE = Color.parseColor("#2B2B2B")
    val TEXT = Color.parseColor("#F2F2F2")
    val MUTED = Color.parseColor("#9A9A9A")
    val FAINT = Color.parseColor("#5E5E5E")

    // Brand accent (buttons, selection) — not used for data marks (too light for the dark band).
    val ACCENT = Color.parseColor("#E5FE40")
    val ACCENT_RIGHT = Color.parseColor("#B9CF2B")
    val ACCENT_BOTTOM = Color.parseColor("#869818")

    // Data + status (validated: node validate_palette.js "#338ced" --mode dark --surface "#161616")
    val DATA = Color.parseColor("#338CED")
    val GOOD = Color.parseColor("#0AAC23")
    val WARN = Color.parseColor("#FBB315")
    val SERIOUS = Color.parseColor("#F18A59")
    val CRIT = Color.parseColor("#DC3C3D")

    val heading: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    val bold: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val body: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val mono: Typeface = Typeface.MONOSPACE

    fun dp(ctx: Context, v: Number): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    /** Fill color stepped toward the surface — the "lighter step of the same ramp" for meter tracks on dark. */
    fun towardSurface(color: Int, amount: Float = 0.72f, surface: Int = SURFACE): Int {
        fun mix(a: Int, b: Int) = (a + (b - a) * amount).toInt()
        return Color.rgb(
            mix(Color.red(color), Color.red(surface)),
            mix(Color.green(color), Color.green(surface)),
            mix(Color.blue(color), Color.blue(surface)),
        )
    }

    fun box(fill: Int, stroke: Int? = STROKE, strokeDp: Int = 1, ctx: Context) = GradientDrawable().apply {
        setColor(fill)
        if (stroke != null) setStroke(dp(ctx, strokeDp), stroke)
    }

    fun rupees(v: Double): String {
        val n = Math.round(v)
        // Indian grouping: 12,34,567
        val s = kotlin.math.abs(n).toString()
        val grouped = if (s.length <= 3) s else {
            val last3 = s.takeLast(3)
            val rest = s.dropLast(3).reversed().chunked(2).joinToString(",").reversed()
            "$rest,$last3"
        }
        return (if (n < 0) "-₹" else "₹") + grouped
    }
}

// ---------- layout helpers (all children are full-width, stacked) ----------

private fun View.full(bottomDp: Int = 12): View = also {
    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        bottomMargin = Neo.dp(context, bottomDp)
    }
}

fun ViewGroup.add(v: View, bottomDp: Int = 12): View { addView(v.full(bottomDp)); return v }

fun ViewGroup.column(padDp: Int = 0, block: LinearLayout.() -> Unit = {}): LinearLayout =
    LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val p = Neo.dp(context, padDp); setPadding(p, p, p, p)
        block()
    }.also { add(it) }

fun ViewGroup.row(bottomDp: Int = 12, block: LinearLayout.() -> Unit): LinearLayout =
    LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        block()
    }.also { add(it, bottomDp) }

/** Sharp-cornered surface card with a hairline border. */
fun ViewGroup.card(accentTop: Int? = null, block: LinearLayout.() -> Unit): LinearLayout =
    LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = Neo.box(Neo.SURFACE, Neo.STROKE, 1, context)
        val p = Neo.dp(context, 18); setPadding(p, p, p, p)
        if (accentTop != null) {
            addView(View(context).apply { setBackgroundColor(accentTop) },
                LinearLayout.LayoutParams(Neo.dp(context, 28), Neo.dp(context, 3)).apply { bottomMargin = Neo.dp(context, 12) })
        }
        block()
    }.also { add(it, 14) }

fun ViewGroup.text(
    t: CharSequence, sizeSp: Float = 14f, color: Int = Neo.TEXT, face: Typeface = Neo.body,
    caps: Boolean = false, tracking: Float = 0f, bottomDp: Int = 8,
): TextView = TextView(context).apply {
    text = t; textSize = sizeSp; setTextColor(color); typeface = face
    isAllCaps = caps; letterSpacing = tracking
    setLineSpacing(0f, 1.15f)
}.also { add(it, bottomDp) }

/** Tiny uppercase eyebrow label. */
fun ViewGroup.label(t: String, color: Int = Neo.MUTED, bottomDp: Int = 6) =
    text(t, 11f, color, Neo.bold, caps = true, tracking = 0.18f, bottomDp = bottomDp)

fun ViewGroup.h1(t: String, bottomDp: Int = 6) = text(t, 30f, Neo.TEXT, Neo.heading, caps = true, tracking = 0.04f, bottomDp = bottomDp)
fun ViewGroup.h2(t: String, bottomDp: Int = 10) = text(t, 18f, Neo.TEXT, Neo.heading, caps = true, tracking = 0.08f, bottomDp = bottomDp)
fun ViewGroup.muted(t: CharSequence, bottomDp: Int = 8) = text(t, 13f, Neo.MUTED, bottomDp = bottomDp)
fun ViewGroup.mono(t: CharSequence, bottomDp: Int = 8) = text(t, 12f, Neo.TEXT, Neo.mono, bottomDp = bottomDp)

fun ViewGroup.input(hint: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText = EditText(context).apply {
    this.hint = hint
    inputType = type
    setTextColor(Neo.TEXT); setHintTextColor(Neo.FAINT)
    textSize = 15f; typeface = Neo.body
    background = Neo.box(Neo.SURFACE_2, Neo.STROKE, 1, context)
    val h = Neo.dp(context, 14); setPadding(h, h, h, h)
}.also { add(it, 10) }

fun ViewGroup.pop(
    label: String, style: NeoPopButton.Style = NeoPopButton.Style.PRIMARY, compact: Boolean = false,
    bottomDp: Int = 12, onClick: () -> Unit,
): NeoPopButton = NeoPopButton(context, label, style, compact).apply { setOnClickListener { onClick() } }
    .also { add(it, bottomDp) }

fun ViewGroup.spacer(dp: Int) = View(context).also { addView(it, LinearLayout.LayoutParams(1, Neo.dp(context, dp))) }

fun ViewGroup.divider() = View(context).apply { setBackgroundColor(Neo.STROKE) }
    .also { addView(it, LinearLayout.LayoutParams(MATCH_PARENT, Neo.dp(context, 1)).apply { bottomMargin = Neo.dp(context, 12) }) }

/** Status line: colored glyph + text in text ink (color never carries meaning alone). */
fun ViewGroup.status(ok: Boolean?, t: String, bottomDp: Int = 6): TextView {
    val (glyph, c) = when (ok) { true -> "●" to Neo.GOOD; false -> "○" to Neo.CRIT; null -> "◐" to Neo.WARN }
    val tv = text("", 14f, Neo.TEXT, Neo.medium, bottomDp = bottomDp)
    tv.text = android.text.SpannableString("$glyph  $t").apply {
        setSpan(android.text.style.ForegroundColorSpan(c), 0, glyph.length, 0)
    }
    return tv
}

/** Selectable chip row (filters / tabs). One row, above the content it filters. */
fun ViewGroup.chips(options: List<String>, selected: Int, onSelect: (Int) -> Unit): LinearLayout {
    val sv = android.widget.HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
    val r = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    var current = selected
    val views = mutableListOf<TextView>()
    fun paint() = views.forEachIndexed { i, tv ->
        val on = i == current
        tv.setTextColor(if (on) Neo.BG else Neo.TEXT)
        tv.background = Neo.box(if (on) Neo.ACCENT else Neo.SURFACE, if (on) Neo.ACCENT else Neo.STROKE, 1, context)
    }
    options.forEachIndexed { i, o ->
        val tv = TextView(context).apply {
            text = o; textSize = 11f; typeface = Neo.bold; isAllCaps = true; letterSpacing = 0.14f
            val h = Neo.dp(context, 14); val v = Neo.dp(context, 9); setPadding(h, v, h, v)
            // selected = -1 means "action chips" (no persistent selection)
            setOnClickListener { if (selected >= 0) { current = i; paint() }; onSelect(i) }
        }
        views += tv
        r.addView(tv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = Neo.dp(context, 8) })
    }
    paint()
    sv.addView(r)
    add(sv, 14)
    return r
}

/**
 * Labelled slider: "Speed · 1.00×". [onChange] fires when you let go (not on every pixel).
 * Values run from [min] to [max] in [step]s.
 */
fun ViewGroup.slider(
    title: String, value: Float, min: Float, max: Float, step: Float,
    format: (Float) -> String = { "%.2f".format(it) }, onChange: (Float) -> Unit,
): android.widget.SeekBar {
    val steps = Math.round((max - min) / step)
    fun valueAt(p: Int) = min + p * step
    val caption = text("$title · ${format(value)}", 14f, Neo.TEXT, Neo.medium, bottomDp = 2)
    val bar = android.widget.SeekBar(context).apply {
        this.max = steps
        progress = Math.round((value - min) / step).coerceIn(0, steps)
        progressTintList = android.content.res.ColorStateList.valueOf(Neo.ACCENT)
        thumbTintList = android.content.res.ColorStateList.valueOf(Neo.ACCENT)
        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Neo.STROKE)
        setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: android.widget.SeekBar, p: Int, fromUser: Boolean) {
                caption.text = "$title · ${format(valueAt(p))}"
            }
            override fun onStartTrackingTouch(s: android.widget.SeekBar) = Unit
            override fun onStopTrackingTouch(s: android.widget.SeekBar) = onChange(valueAt(s.progress))
        })
    }
    add(bar, 14)
    return bar
}
