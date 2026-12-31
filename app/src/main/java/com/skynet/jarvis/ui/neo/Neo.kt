/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.neo

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.skynet.jarvis.ui.neo.Tokens.Space
import com.skynet.jarvis.ui.neo.Tokens.Type

/**
 * Skynet's design language on Android views — "Ember", carried over from the Convict section of the
 * author's portfolio: a warm near-black ground, soft-cornered cards with hairline borders, serif
 * headings in sentence case, Inter for everything else, copper eyebrows, peach pill selection, and a
 * monospace terminal for what Skynet heard and did (see [terminal], [HeroPanel] and the orb).
 *
 * Every value comes from [Tokens] (FR-44: one token set, JVM-tested for contrast and grid).
 * Data colors follow the dataviz rules: one validated blue for marks, status colors reserved and
 * always paired with an icon + label, and text in text inks.
 */
object Neo {
    // Surfaces & ink
    const val BG = Tokens.Surface.BG
    const val SURFACE = Tokens.Surface.SURFACE
    const val SURFACE_2 = Tokens.Surface.SURFACE_2
    const val STROKE = Tokens.Surface.STROKE
    const val TEXT = Tokens.Ink.TEXT
    const val MUTED = Tokens.Ink.MUTED
    /** Quieter text (hints, footers, unselected tabs); still ≥ 4.5:1. */
    const val SUBTLE = Tokens.Ink.SUBTLE
    /** Decoration only — hairlines, pending glyphs, disabled. Never text. */
    const val FAINT = Tokens.Ink.FAINT
    /** Red for text (CRIT is for marks beside a glyph). */
    const val CRIT_TEXT = Tokens.Ink.CRIT_TEXT

    // Brand accent (buttons, selection) — not used for data marks.
    const val ACCENT = Tokens.Accent.FACE
    /** Peach for emphasis inside text ("Convict", key words). */
    const val ACCENT_EMPH = Tokens.Accent.EMPH
    const val ACCENT_HOT = Tokens.Accent.HOT
    /** Copper: quote rules, tab underline, toggle track. */
    const val ACCENT_DEEP = Tokens.Accent.DEEP
    const val ACCENT_TINT = Tokens.Accent.TINT
    const val RULE = Tokens.Ink.RULE
    const val TERMINAL = Tokens.Surface.TERMINAL

    // Data + status
    const val DATA = Tokens.Status.DATA
    const val GOOD = Tokens.Status.GOOD
    const val WARN = Tokens.Status.WARN
    const val SERIOUS = Tokens.Status.SERIOUS
    const val CRIT = Tokens.Status.CRIT

    // Typefaces: the bundled fonts once [init] has run (JarvisApp.onCreate), system faces before that.
    // Hindi falls back to the system's Noto Sans Devanagari automatically.
    /** Source Serif 4 SemiBold: titles and big numbers. */
    @Volatile var heading: Typeface = Typeface.create("serif", Typeface.BOLD); private set
    /** Source Serif 4 Medium Italic: quotes. */
    @Volatile var quote: Typeface = Typeface.create("serif", Typeface.ITALIC); private set
    /** Inter SemiBold. */
    @Volatile var bold: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); private set
    /** Inter Medium. */
    @Volatile var medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); private set
    /** Inter Regular. */
    @Volatile var body: Typeface = Typeface.create("sans-serif", Typeface.NORMAL); private set
    val mono: Typeface = Typeface.MONOSPACE
    /** Caveat: the hand-written hint under the orb. */
    @Volatile var hand: Typeface = Typeface.create("casual", Typeface.NORMAL); private set

    /** Loads the bundled fonts (≈ 1.6 MB, read lazily by the font cache). Safe to call more than once. */
    fun init(ctx: Context) {
        val r = ctx.applicationContext.resources
        fun load(id: Int, fallback: Typeface) = runCatching { r.getFont(id) }.getOrDefault(fallback)
        heading = load(com.skynet.jarvis.R.font.serif_semibold, heading)
        quote = load(com.skynet.jarvis.R.font.serif_italic, quote)
        bold = load(com.skynet.jarvis.R.font.inter_semibold, bold)
        medium = load(com.skynet.jarvis.R.font.inter_medium, medium)
        body = load(com.skynet.jarvis.R.font.inter_regular, body)
        hand = load(com.skynet.jarvis.R.font.caveat_medium, hand)
    }

    fun face(f: Tokens.Face): Typeface = when (f) {
        Tokens.Face.SERIF -> heading
        Tokens.Face.SERIF_ITALIC -> quote
        Tokens.Face.SANS -> body
        Tokens.Face.SANS_MEDIUM -> medium
        Tokens.Face.SANS_SEMIBOLD -> bold
        Tokens.Face.MONO -> mono
        Tokens.Face.HAND -> hand
    }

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

    /** A soft-cornered box (Tokens.Radius.CARD by default); [Tokens.Radius.PILL] gives a fully round pill. */
    fun box(fill: Int, stroke: Int? = STROKE, strokeDp: Int = Tokens.Stroke.HAIRLINE, ctx: Context, radiusDp: Int = Tokens.Radius.CARD) =
        GradientDrawable().apply {
            setColor(fill)
            if (stroke != null) setStroke(dp(ctx, strokeDp), stroke)
            if (radiusDp > 0) cornerRadius = dp(ctx, minOf(radiusDp, 200)).toFloat()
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

/** Margins land on the 4-pt grid whatever a caller passes (DRY: one place enforces the scale). */
private fun View.full(bottomDp: Int = Space.M): View = also {
    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        bottomMargin = Neo.dp(context, Space.snap(bottomDp))
    }
}

fun ViewGroup.add(v: View, bottomDp: Int = Space.M): View { addView(v.full(bottomDp)); return v }

fun ViewGroup.column(padDp: Int = 0, block: LinearLayout.() -> Unit = {}): LinearLayout =
    LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val p = Neo.dp(context, Space.snap(padDp)); setPadding(p, p, p, p)
        block()
    }.also { add(it) }

fun ViewGroup.row(bottomDp: Int = Space.M, block: LinearLayout.() -> Unit): LinearLayout =
    LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        block()
    }.also { add(it, bottomDp) }

/** Soft-cornered surface card with a hairline border; [accentTop] draws a short rounded rule above the content. */
fun ViewGroup.card(accentTop: Int? = null, block: LinearLayout.() -> Unit): LinearLayout =
    LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = Neo.box(Neo.SURFACE, Neo.STROKE, Tokens.Stroke.HAIRLINE, context)
        val p = Neo.dp(context, Space.L); setPadding(p, p, p, p)
        if (accentTop != null) {
            addView(View(context).apply { background = Neo.box(accentTop, null, 0, context, Tokens.Stroke.ACCENT_BAR_H) },
                LinearLayout.LayoutParams(Neo.dp(context, Tokens.Stroke.ACCENT_BAR_W), Neo.dp(context, Tokens.Stroke.ACCENT_BAR_H))
                    .apply { bottomMargin = Neo.dp(context, Space.M) })
        }
        block()
    }.also { add(it, Space.L) }

fun ViewGroup.text(
    t: CharSequence, sizeSp: Float = Type.BODY, color: Int = Neo.TEXT, face: Typeface = Neo.body,
    caps: Boolean = false, tracking: Float = 0f, bottomDp: Int = Space.S,
): TextView = TextView(context).apply {
    text = t; textSize = sizeSp; setTextColor(color); typeface = face
    isAllCaps = caps; letterSpacing = tracking
    setLineSpacing(0f, if (face == Neo.heading || face == Neo.quote) Type.LINE_TIGHT else Type.LINE)
    if (face == Neo.heading) fontFeatureSettings = "lnum" // lining figures for big numbers
}.also { add(it, bottomDp) }

/** Tiny uppercase eyebrow label (card headers). */
fun ViewGroup.label(t: String, color: Int = Neo.MUTED, bottomDp: Int = Space.S) =
    text(t, Type.LABEL, color, Neo.bold, caps = true, tracking = 0.16f, bottomDp = bottomDp)

/** The portfolio's kicker: widely tracked copper capitals above a headline ("PERSONAL PROJECT · IN PROGRESS"). */
fun ViewGroup.kicker(t: String, bottomDp: Int = Space.S) =
    text(t, Type.LABEL, Neo.ACCENT, Neo.bold, caps = true, tracking = Type.TRACK_EYEBROW, bottomDp = bottomDp)

/** Serif, sentence case, pulled-in tracking. */
fun ViewGroup.h1(t: CharSequence, bottomDp: Int = Space.S) = text(t, Type.H1, Neo.TEXT, Neo.heading, tracking = Type.TRACK_HEADING, bottomDp = bottomDp)
fun ViewGroup.h2(t: CharSequence, bottomDp: Int = Space.M) = text(t, Type.H2, Neo.TEXT, Neo.heading, tracking = Type.TRACK_HEADING, bottomDp = bottomDp)
fun ViewGroup.muted(t: CharSequence, bottomDp: Int = Space.S) = text(t, Type.SMALL, Neo.MUTED, bottomDp = bottomDp)
fun ViewGroup.mono(t: CharSequence, bottomDp: Int = Space.S) = text(t, Type.CAPTION, Neo.TEXT, Neo.mono, bottomDp = bottomDp)
/** A row title inside a card ("Speech engine", "Conversation mode"). */
fun ViewGroup.title(t: CharSequence, bottomDp: Int = Space.S) = text(t, Type.BODY, Neo.TEXT, Neo.medium, bottomDp = bottomDp)

fun ViewGroup.input(hint: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText = EditText(context).apply {
    this.hint = hint
    inputType = type
    setTextColor(Neo.TEXT); setHintTextColor(Neo.SUBTLE)
    textSize = Type.LEAD; typeface = Neo.body
    background = Neo.box(Neo.SURFACE_2, Neo.STROKE, Tokens.Stroke.HAIRLINE, context, Tokens.Radius.INPUT)
    minHeight = Neo.dp(context, Tokens.TOUCH_MIN_DP)
    val h = Neo.dp(context, Space.M); setPadding(h, h, h, h)
}.also { add(it, Space.M) }

fun ViewGroup.pop(
    label: String, style: NeoPopButton.Style = NeoPopButton.Style.PRIMARY, compact: Boolean = false,
    bottomDp: Int = Space.M, onClick: () -> Unit,
): NeoPopButton = NeoPopButton(context, label, style, compact).apply { setOnClickListener { onClick() } }
    .also { add(it, bottomDp) }

fun ViewGroup.spacer(dp: Int) = View(context).also { addView(it, LinearLayout.LayoutParams(1, Neo.dp(context, Space.snap(dp)))) }

fun ViewGroup.divider() = View(context).apply { setBackgroundColor(Neo.STROKE) }
    .also { addView(it, LinearLayout.LayoutParams(MATCH_PARENT, Neo.dp(context, Tokens.Stroke.HAIRLINE)).apply { bottomMargin = Neo.dp(context, Space.M) }) }

/** Glyph + colour for a three-way state (ok / not ok / in between). Colour never carries meaning alone. */
fun statusGlyph(ok: Boolean?): Pair<String, Int> = when (ok) { true -> "●" to Neo.GOOD; false -> "○" to Neo.CRIT; null -> "◐" to Neo.WARN }

/** "●  text" with only the glyph coloured. */
fun glyphText(glyph: String, color: Int, t: CharSequence): CharSequence =
    android.text.SpannableString("$glyph  $t").apply {
        setSpan(android.text.style.ForegroundColorSpan(color), 0, glyph.length, 0)
    }

/** Status line: colored glyph + text in text ink (color never carries meaning alone). */
fun ViewGroup.status(ok: Boolean?, t: String, bottomDp: Int = Space.S): TextView {
    val (glyph, c) = statusGlyph(ok)
    return text(glyphText(glyph, c, t), Type.BODY, Neo.TEXT, Neo.medium, bottomDp = bottomDp)
}

/** Consistent empty state: a hollow glyph and one quiet sentence (what will appear here, and how). */
fun ViewGroup.emptyState(message: CharSequence, bottomDp: Int = Space.S): TextView =
    text(glyphText("○", Neo.SUBTLE, message), Type.SMALL, Neo.MUTED, bottomDp = bottomDp).apply {
        contentDescription = message
    }

/** Consistent error state: ✕ + what went wrong in text ink, and an optional retry. */
fun ViewGroup.errorState(message: CharSequence, retry: String? = null, onRetry: (() -> Unit)? = null): LinearLayout =
    column {
        text(glyphText("✕", Neo.CRIT, message), Type.BODY, Neo.TEXT, Neo.medium, bottomDp = if (retry != null) Space.S else 0)
            .apply { contentDescription = "Error: $message" }
        if (retry != null && onRetry != null) pop(retry, NeoPopButton.Style.SECONDARY, compact = true, bottomDp = 0) { onRetry() }
    }

/** Consistent section header: condensed title, optional one-line summary. */
fun ViewGroup.sectionHeader(title: String, summary: CharSequence? = null): LinearLayout = column {
    h2(title, bottomDp = if (summary != null) Space.XS else Space.M)
    if (summary != null) muted(summary, Space.M)
    isFocusable = false
    accessibilityHeading()
}

private fun View.accessibilityHeading() { isAccessibilityHeading = true }

/** Selectable chip row (filters / tabs). One row, above the content it filters. Each chip is a ≥48 dp target. */
fun ViewGroup.chips(options: List<String>, selected: Int, onSelect: (Int) -> Unit): LinearLayout {
    val sv = android.widget.HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
    val r = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    var current = selected
    val views = mutableListOf<TextView>()
    // The visible chip is ~34 dp tall; the touch target is the full 48 dp (transparent inset above and below).
    val inset = Neo.dp(context, (Tokens.TOUCH_MIN_DP - 34) / 2)
    val padH = Neo.dp(context, Space.L)
    fun paint() = views.forEachIndexed { i, tv ->
        val on = i == current
        tv.setTextColor(if (on) Neo.BG else Neo.TEXT)
        tv.typeface = if (on) Neo.bold else Neo.medium
        tv.background = InsetDrawable(Neo.box(if (on) Neo.ACCENT else Neo.SURFACE_2, null, 0, context, Tokens.Radius.PILL), 0, inset, 0, inset)
        tv.setPadding(padH, 0, padH, 0) // an InsetDrawable background replaces the padding with its insets
        tv.isSelected = on
    }
    options.forEachIndexed { i, o ->
        val tv = TextView(context).apply {
            text = o; textSize = Type.SMALL; typeface = Neo.medium
            gravity = Gravity.CENTER
            minHeight = Neo.dp(context, Tokens.TOUCH_MIN_DP); minWidth = Neo.dp(context, Tokens.TOUCH_MIN_DP)
            // selected = -1 means "action chips" (no persistent selection)
            setOnClickListener { if (selected >= 0) { current = i; paint() }; onSelect(i) }
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    if (selected >= 0) { info.isCheckable = true; info.isChecked = host.isSelected }
                    info.className = android.widget.Button::class.java.name
                }
            }
        }
        views += tv
        r.addView(tv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = Neo.dp(context, Space.S) })
    }
    paint()
    sv.addView(r)
    add(sv, Space.S)
    return r
}

/**
 * One settings choice: a title, a chip row, and an optional muted explanation below.
 * The DRY form of "text(title) + chips(...) + muted(why)" used across Setup.
 */
fun ViewGroup.choiceRow(
    title: String, options: List<String>, selected: Int, why: CharSequence? = null, onSelect: (Int) -> Unit,
): LinearLayout = column {
    title(title, Space.XS)
    chips(options, selected, onSelect)
    if (why != null) muted(why, Space.S)
}

/**
 * An on/off setting: title (+ optional subtitle) on the left, a [NeoToggle] on the right. The whole row is
 * the touch target (≥48 dp) and reads as a switch to TalkBack. [onChange] returns false to refuse the change
 * (e.g. a confirmation is needed first; call [ToggleRow.set] later).
 */
class ToggleRow internal constructor(val view: LinearLayout, private val toggle: NeoToggle, private val sub: TextView?) {
    val checked: Boolean get() = toggle.checked
    fun set(on: Boolean, animate: Boolean = true) {
        if (toggle.checked == on) return
        toggle.set(on, animate)
        view.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED)
    }
    /** No-op when unchanged (setText re-lays out even for the same text). */
    fun subtitle(t: CharSequence) { sub?.let { if (it.text.toString() != t.toString()) it.text = t } }
}

fun ViewGroup.toggleRow(
    title: String, subtitle: CharSequence?, on: Boolean, bottomDp: Int = Space.M, onChange: (Boolean) -> Boolean,
): ToggleRow {
    val ctx = context
    val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = Neo.dp(ctx, Tokens.TOUCH_MIN_DP)
        isClickable = true; isFocusable = true
        background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(Neo.ACCENT_TINT), null, android.graphics.drawable.ColorDrawable(Color.WHITE))
    }
    val left = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    left.addView(TextView(ctx).apply { text = title; setTextColor(Neo.TEXT); textSize = Type.LEAD; typeface = Neo.medium })
    val sub = subtitle?.let {
        TextView(ctx).apply {
            text = it; setTextColor(Neo.MUTED); textSize = Type.CAPTION; typeface = Neo.body; setLineSpacing(0f, Type.LINE)
            setPadding(0, Neo.dp(ctx, 2), 0, 0)
        }.also(left::addView)
    }
    row.addView(left, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = Neo.dp(ctx, Space.M) })
    val toggle = NeoToggle(ctx).also { it.set(on, animate = false) }
    row.addView(toggle, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    val handle = ToggleRow(row, toggle, sub)
    row.setOnClickListener {
        val want = !toggle.checked
        if (onChange(want)) handle.set(want)
    }
    row.accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = android.widget.Switch::class.java.name
            info.isCheckable = true
            info.isChecked = toggle.checked
            info.text = title
            info.contentDescription = null
        }
    }
    add(row, bottomDp)
    return handle
}

/**
 * A collapsible section (Setup): a 48 dp header with title, one-line summary and a chevron; the body is
 * built on first expand ([build] runs once), so a long settings page costs only its headers until used.
 */
class Section internal constructor(
    val view: LinearLayout, private val header: View, private val chevron: TextView,
    private val body: LinearLayout, private val build: LinearLayout.() -> Unit,
) {
    var expanded = false
        private set
    private var built = false

    fun expand(animate: Boolean = true) {
        if (!built) { built = true; body.build() }
        if (expanded) return
        expanded = true
        chevron.text = "−"
        header.stateDescription = "Expanded"
        if (animate) body.enter(riseDp = Tokens.Space.XS) else body.visibility = View.VISIBLE
    }

    fun collapse() {
        if (!expanded) return
        expanded = false
        chevron.text = "+"
        header.stateDescription = "Collapsed"
        body.visibility = View.GONE
    }

    fun toggle() = if (expanded) collapse() else expand()
}

fun ViewGroup.section(title: String, summary: String, expanded: Boolean = false, build: LinearLayout.() -> Unit): Section {
    val ctx = context
    val wrap = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    val header = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        minimumHeight = Neo.dp(ctx, Tokens.TOUCH_MIN_DP + Space.S)
        background = Neo.box(Neo.SURFACE, Neo.STROKE, Tokens.Stroke.HAIRLINE, ctx, Tokens.Radius.CARD)
        val p = Neo.dp(ctx, Space.L); setPadding(p, Neo.dp(ctx, Space.M), p, Neo.dp(ctx, Space.M))
        isClickable = true; isFocusable = true
        isAccessibilityHeading = true
    }
    val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    texts.addView(TextView(ctx).apply { text = title; textSize = Type.TITLE + 1; typeface = Neo.heading; letterSpacing = Type.TRACK_HEADING; setTextColor(Neo.TEXT) })
    texts.addView(TextView(ctx).apply { text = summary; textSize = Type.CAPTION; typeface = Neo.body; setTextColor(Neo.MUTED); maxLines = 2; setPadding(0, Neo.dp(ctx, 2), 0, 0) })
    header.addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    val chevron = TextView(ctx).apply {
        text = "+"; textSize = Type.H2; typeface = Neo.body; setTextColor(Neo.ACCENT); gravity = Gravity.CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    header.addView(chevron, LinearLayout.LayoutParams(Neo.dp(ctx, Tokens.TOUCH_MIN_DP - Space.L), WRAP_CONTENT))
    header.contentDescription = "$title. $summary"
    header.stateDescription = "Collapsed"
    wrap.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    val body = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; visibility = View.GONE
        setPadding(0, Neo.dp(ctx, Space.M), 0, 0)
    }
    wrap.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    add(wrap, Space.M)
    val s = Section(wrap, header, chevron, body, build)
    header.setOnClickListener { s.toggle() }
    if (expanded) s.expand(animate = false)
    return s
}

/** Equal-width compact buttons side by side (shortcuts). */
fun ViewGroup.buttonRow(vararg buttons: kotlin.Pair<String, () -> Unit>, style: NeoPopButton.Style = NeoPopButton.Style.SECONDARY, bottomDp: Int = Space.L): LinearLayout =
    row(bottomDp) {
        buttons.forEachIndexed { i, (label, onClick) ->
            addView(NeoPopButton(context, label, style, compact = true).apply { setOnClickListener { onClick() } },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i < buttons.size - 1) rightMargin = Neo.dp(context, Space.S) })
        }
    }

/** Sets [t] only if it differs (TextView.setText re-lays out even for identical text). */
fun TextView.setIfChanged(t: CharSequence) { if (text.toString() != t.toString()) text = t }

/** Scrolls the nearest ScrollView so this view's top is just below the top edge. */
fun View.scrollIntoView() {
    var y = 0
    var v: View = this
    while (true) {
        val p = v.parent as? View ?: return
        y += v.top
        if (p is ScrollView) { p.smoothScrollTo(0, (y - Neo.dp(context, Space.S)).coerceAtLeast(0)); return }
        v = p
    }
}

/**
 * FR-42: rows of a growing list built one page at a time (never all at once). [render] rebuilds with the
 * current window; "Show more" adds a page. Returns the re-render function to call when the data changes.
 */
fun <T> ViewGroup.pagedList(
    pageSize: Int = 20, empty: CharSequence, row: LinearLayout.(T) -> Unit,
): (List<T>) -> Unit {
    val list = column()
    val window = ListWindow(pageSize)
    var items: List<T> = emptyList()
    lateinit var render: () -> Unit
    render = {
        list.removeAllViews()
        if (items.isEmpty()) list.emptyState(empty)
        val n = window.visible(items.size)
        for (i in 0 until n) list.row(items[i])
        window.moreLabel(items.size)?.let { more ->
            list.pop(more, NeoPopButton.Style.SECONDARY, compact = true, bottomDp = 0) { window.more(); render() }
        }
    }
    return { data -> items = data; render() }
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
    val caption = text("$title · ${format(value)}", Type.BODY, Neo.TEXT, Neo.medium, bottomDp = Space.XS)
    val bar = android.widget.SeekBar(context).apply {
        this.max = steps
        progress = Math.round((value - min) / step).coerceIn(0, steps)
        minimumHeight = Neo.dp(context, Tokens.TOUCH_MIN_DP)
        contentDescription = title
        progressTintList = android.content.res.ColorStateList.valueOf(Neo.ACCENT)
        thumbTintList = android.content.res.ColorStateList.valueOf(Neo.ACCENT)
        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Neo.STROKE)
        var lastShown = progress
        setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: android.widget.SeekBar, p: Int, fromUser: Boolean) {
                if (p == lastShown) return // a step, not every pixel: no text re-layout while dragging within a step
                lastShown = p
                caption.text = "$title · ${format(valueAt(p))}"
            }
            override fun onStartTrackingTouch(s: android.widget.SeekBar) = Unit
            override fun onStopTrackingTouch(s: android.widget.SeekBar) = onChange(valueAt(s.progress))
        })
    }
    add(bar, Space.M)
    return bar
}
