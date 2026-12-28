/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.neo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Meter: a single ratio against a limit. The fill carries severity
 * (data blue → warning ≥80% → critical ≥100%); the track is the same color stepped toward
 * the surface, so the state reads across the whole bar. Severity is ALSO written as text
 * beside it by the caller (color never alone).
 */
class MeterView(ctx: Context) : View(ctx) {
    private var fraction = 0f
    private var color = Neo.DATA
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val radius = Neo.dp(ctx, Tokens.Radius.MARK).toFloat()
    private val meterH = Neo.dp(ctx, 10)

    fun set(value: Double, limit: Double) {
        val f = if (limit > 0) (value / limit).toFloat() else 0f
        fraction = f.coerceIn(0f, 1f)
        color = when { f >= 1f -> Neo.CRIT; f >= 0.8f -> Neo.WARN; else -> Neo.DATA }
        track.color = Neo.towardSurface(color) // once per value, not per frame
        fill.color = color
        contentDescription = "${(f * 100).toInt()} percent of budget"
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) =
        setMeasuredDimension(MeasureSpec.getSize(w), meterH)

    init { track.color = Neo.towardSurface(color); fill.color = color }

    override fun onDraw(c: Canvas) {
        r.set(0f, 0f, width.toFloat(), height.toFloat())
        c.drawRoundRect(r, radius, radius, track)
        if (fraction <= 0f) return
        val end = width * fraction
        r.set(0f, 0f, end, height.toFloat())
        c.drawRoundRect(r, radius, radius, fill)
        if (end > radius) c.drawRect(0f, 0f, radius, height.toFloat(), fill) // square at the baseline
    }
}

/** One ranked bar: square at the baseline, 4dp rounded data end, one hue. */
class BarView(ctx: Context) : View(ctx) {
    var fraction = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Neo.DATA }
    private val r = RectF()
    private val radius = Neo.dp(ctx, Tokens.Radius.MARK).toFloat()
    private val barH = Neo.dp(ctx, Tokens.Space.S)

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), barH)

    override fun onDraw(c: Canvas) {
        val end = (width * fraction).coerceAtLeast(if (fraction > 0) radius * 2 else 0f)
        if (end <= 0f) return
        r.set(0f, 0f, end, height.toFloat())
        c.drawRoundRect(r, radius, radius, paint)
        c.drawRect(0f, 0f, minOf(radius, end), height.toFloat(), paint)
    }
}

/**
 * Ranked horizontal bars (largest first, one hue). Names and amounts are direct labels in text
 * ink, which doubles as the table view; a long tail folds into "other".
 */
fun ViewGroup.rankedBars(items: List<Pair<String, Double>>, maxRows: Int = 6) {
    if (items.isEmpty()) { emptyState("No spending recorded for this period."); return }
    val sorted = items.sortedByDescending { it.second }
    val shown = if (sorted.size > maxRows) {
        sorted.take(maxRows - 1) + ("other" to sorted.drop(maxRows - 1).sumOf { it.second })
    } else sorted
    val max = shown.maxOf { it.second }.coerceAtLeast(1.0)
    val total = shown.sumOf { it.second }.coerceAtLeast(1.0)
    shown.forEach { (name, value) ->
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(TextView(context).apply {
            text = name.replaceFirstChar { it.uppercase() }; setTextColor(Neo.TEXT); textSize = Tokens.Type.BODY; typeface = Neo.medium
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(context).apply {
            text = "${Neo.rupees(value)}  ·  ${(100 * value / total).toInt()}%"
            setTextColor(Neo.MUTED); textSize = Tokens.Type.SMALL; typeface = Neo.body
        })
        add(row, Tokens.Space.S)
        add(BarView(context).apply { fraction = (value / max).toFloat() }, Tokens.Space.L)
    }
}
