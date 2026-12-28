/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.cursor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import com.skynet.jarvis.ui.neo.Neo

/**
 * Draws the agent / air cursor (FR-31, FR-34): a NeoPOP pointer (lime with a hard offset shadow),
 * a sharp-cornered label pill, the tap ripple, the typing caret, a short stroke trail and the
 * long-press hold ring. A small view whose centre is the pointer tip; the overlay moves it with
 * translationX/Y (so a glide is pure compositing — the overlay gives it a hardware layer then).
 *
 * onDraw is allocation-free: every Paint, Path and RectF is made once; the label is measured and
 * ellipsized only when it changes ([refreshLook]).
 */
class CursorView(context: Context, private val c: CursorController) : View(context) {
    private fun dp(v: Float) = v * resources.displayMetrics.density

    /** The pointer tip, in view coordinates (the view's centre). */
    val anchorX: Float get() = width / 2f
    val anchorY: Float get() = height / 2f

    private val pointer = Path().apply {
        // Classic arrow, sharp corners, tip at (0, 0) — in dp, scaled below.
        moveTo(0f, 0f); lineTo(0f, 17f); lineTo(4.5f, 13f); lineTo(7.5f, 20f)
        lineTo(10f, 19f); lineTo(7f, 12.5f); lineTo(13f, 12.5f); close()
    }.also { val m = android.graphics.Matrix(); m.setScale(dp(1f), dp(1f)); it.transform(m) }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Neo.ACCENT; style = Paint.Style.FILL }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Neo.ACCENT_BOTTOM; style = Paint.Style.FILL }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Neo.BG; style = Paint.Style.STROKE; strokeWidth = dp(1.25f); strokeJoin = Paint.Join.MITER
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2f) }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Neo.ACCENT; style = Paint.Style.STROKE; strokeWidth = dp(3f); strokeCap = Paint.Cap.ROUND
    }
    private val pill = Paint().apply { color = Neo.SURFACE; style = Paint.Style.FILL }
    private val pillEdge = Paint().apply { color = Neo.STROKE; style = Paint.Style.STROKE; strokeWidth = dp(1f) }
    private val bar = Paint().apply { color = Neo.ACCENT; style = Paint.Style.FILL }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Neo.TEXT; textSize = dp(12f); typeface = Neo.medium; letterSpacing = 0.02f
    }
    private val pillRect = RectF()
    private val arcRect = RectF()

    /** Debug: frames drawn and the slowest onDraw (UI-thread recording), reported when the overlay goes. */
    var frames = 0; private set
    var maxDrawNs = 0L; private set

    private var shown: CharSequence = ""
    private var textW = 0f
    private var look = -1

    /** Re-measure the label after [CursorController.look] changed (not per frame). */
    fun refreshLook() {
        if (look == c.look) return
        look = c.look
        val ok = !c.failed
        bar.color = if (ok) Neo.ACCENT else Neo.CRIT
        ring.color = if (ok) Neo.ACCENT else Neo.CRIT
        shown = if (c.label.isEmpty()) "" else TextUtils.ellipsize(c.label, text, dp(PILL_MAX_DP), TextUtils.TruncateAt.END)
        textW = text.measureText(shown, 0, shown.length)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val t0 = System.nanoTime()
        paint(canvas, anchorX, anchorY)
        frames++
        maxDrawNs = maxOf(maxDrawNs, System.nanoTime() - t0)
    }

    private fun paint(canvas: Canvas, ax: Float, ay: Float) {
        // Stroke trail (scroll / drag), oldest faintest, relative to the tip.
        val n = c.trailCount
        if (n >= 2) {
            val tr = c.trail
            for (i in 1 until n) {
                trailPaint.alpha = 40 + 180 * i / n
                canvas.drawLine(ax + tr[(i - 1) * 2] - c.x, ay + tr[(i - 1) * 2 + 1] - c.y, ax + tr[i * 2] - c.x, ay + tr[i * 2 + 1] - c.y, trailPaint)
            }
        }
        // Ripple after a press.
        if (c.state == CursorState.RIPPLE && !c.kind.stroke) {
            val e = c.effect
            ring.alpha = (255 * (1f - e)).toInt()
            canvas.drawCircle(ax, ay, dp(6f + 26f * e), ring)
        }
        // Long-press hold ring (air cursor).
        if (c.pressed && c.hold > 0f) {
            ring.alpha = 255
            val r = dp(16f)
            arcRect.set(ax - r, ay - r, ax + r, ay + r)
            canvas.drawArc(arcRect, -90f, 360f * c.hold, false, ring)
        }
        // Pointer with a NeoPOP hard shadow (pressed: the shadow collapses, like a pressed button).
        val off = if (c.pressed) dp(0.5f) else dp(2f)
        canvas.save(); canvas.translate(ax + off, ay + off); canvas.drawPath(pointer, shadow); canvas.restore()
        canvas.save(); canvas.translate(ax, ay); canvas.drawPath(pointer, fill); canvas.drawPath(pointer, outline); canvas.restore()
        // Label pill: sharp corners, hairline border, lime bar on the side facing the pointer.
        if (shown.isNotEmpty()) {
            val padH = dp(10f); val h = dp(26f)
            val w = textW + 2 * padH + dp(3f) + if (c.kind == ActKind.TYPE) dp(6f) else 0f
            val left = if (c.labelOnLeft) ax - dp(14f) - w else ax + dp(18f)
            val top = ay + dp(16f)
            pillRect.set(left, top, left + w, top + h)
            canvas.drawRect(pillRect, pill)
            canvas.drawRect(pillRect, pillEdge)
            if (c.labelOnLeft) canvas.drawRect(pillRect.right - dp(3f), top, pillRect.right, top + h, bar)
            else canvas.drawRect(left, top, left + dp(3f), top + h, bar)
            val tx = left + dp(3f) + padH - if (c.labelOnLeft) dp(3f) else 0f
            val baseline = top + h / 2f - (text.descent() + text.ascent()) / 2f
            canvas.drawText(shown, 0, shown.length, tx, baseline, text)
            // Typing caret after the label while the text goes in.
            if (c.kind == ActKind.TYPE && (c.state == CursorState.ACTING || c.state == CursorState.RIPPLE || c.state == CursorState.LABEL)) {
                val cx = tx + textW + dp(3f)
                canvas.drawRect(cx, top + dp(6f), cx + dp(2f), top + h - dp(6f), bar)
            }
        }
    }

    companion object {
        const val PILL_MAX_DP = 180f
        /** View size: room for the pill on either side of the tip, the ripple and a short trail. */
        const val WIDTH_DP = 2 * (PILL_MAX_DP + 48f)
        const val HEIGHT_DP = 128f
    }
}
