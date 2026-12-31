/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.neo

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/**
 * The NeoPOP switch: a sharp-cornered track with a square knob and a hard shadow; lime when on.
 * Drawn only (no touch of its own): [toggleRow] makes the whole row the ≥48 dp target and reports
 * the state to accessibility as a switch. onDraw is allocation-free; the knob slides in ≤160 ms
 * (instant when animations are off).
 */
class NeoToggle(ctx: Context) : View(ctx) {
    var checked = false
        private set
    private var pos = 0f
    private var anim: ValueAnimator? = null

    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = Neo.dp(ctx, Tokens.Stroke.HAIRLINE).toFloat() }
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
    private val w = Neo.dp(ctx, 46)
    private val h = Neo.dp(ctx, 26)
    private val inset = Neo.dp(ctx, 4).toFloat()
    private val rect = android.graphics.RectF()

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun set(on: Boolean, animate: Boolean) {
        if (on == checked && anim == null) return
        checked = on
        anim?.cancel(); anim = null
        val target = if (on) 1f else 0f
        if (!animate || !Motion.enabled(context)) { pos = target; invalidate(); return }
        anim = ValueAnimator.ofFloat(pos, target).apply {
            duration = Motion.SHORT
            interpolator = Motion.EASE
            addUpdateListener { pos = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { anim = null }
            })
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(w, h)

    override fun onDraw(c: Canvas) {
        // A round pill: copper track + peach knob when on, quiet outlined track + muted knob when off.
        val tw = w.toFloat(); val th = h.toFloat(); val r = th / 2
        val on = pos >= 0.5f
        rect.set(0f, 0f, tw, th)
        track.color = if (on) Neo.ACCENT_DEEP else Neo.SURFACE_2
        c.drawRoundRect(rect, r, r, track)
        if (!on) {
            edge.color = Tokens.Button.SECONDARY_BORDER
            val e = edge.strokeWidth / 2
            rect.inset(e, e); c.drawRoundRect(rect, r, r, edge)
        }
        val size = th - 2 * inset
        val cx = inset + size / 2 + (tw - 2 * inset - size) * pos
        knob.color = if (on) Neo.ACCENT else Neo.MUTED
        c.drawCircle(cx, th / 2, size / 2, knob)
    }

    override fun onDetachedFromWindow() { anim?.cancel(); anim = null; super.onDetachedFromWindow() }
}
