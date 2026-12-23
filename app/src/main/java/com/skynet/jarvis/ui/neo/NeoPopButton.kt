/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.neo

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 3D "pop" button: a flat face with a right and bottom edge, like a physical key.
 * Pressing plunges the face into its edges (the edges collapse), releasing pops it back.
 */
class NeoPopButton(
    ctx: Context,
    label: String,
    var style: Style = Style.PRIMARY,
    private val compact: Boolean = false,
) : View(ctx) {

    enum class Style(val face: Int, val right: Int, val bottom: Int, val ink: Int, val border: Int?) {
        PRIMARY(Neo.ACCENT, Neo.ACCENT_RIGHT, Neo.ACCENT_BOTTOM, Neo.BG, null),
        SECONDARY(Color.parseColor("#262626"), Color.parseColor("#3C3C3C"), Color.parseColor("#2E2E2E"), Neo.TEXT, Color.parseColor("#4A4A4A")),
        LIGHT(Color.parseColor("#F2F2F2"), Color.parseColor("#BDBDBD"), Color.parseColor("#8E8E8E"), Neo.BG, null),
        DANGER(Neo.CRIT, Color.parseColor("#A82E2F"), Color.parseColor("#7A2122"), Neo.TEXT, null),
    }

    var label: String = label
        set(v) { field = v; contentDescription = v; requestLayout(); invalidate() }

    private val depth = Neo.dp(ctx, if (compact) 3 else 5).toFloat()
    private var press = 0f
    private var anim: ValueAnimator? = null

    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = Neo.dp(ctx, 1).toFloat() }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Neo.bold
        textSize = Neo.dp(ctx, if (compact) 12 else 14).toFloat()
        letterSpacing = 0.14f
        textAlign = Paint.Align.CENTER
    }
    private val path = Path()

    init {
        isClickable = true
        isFocusable = true
        contentDescription = label
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val textW = textPaint.measureText(label.uppercase())
        val desiredW = (textW + Neo.dp(context, if (compact) 28 else 48) + depth).toInt()
        val desiredH = (Neo.dp(context, if (compact) 38 else 52) + depth).toInt()
        setMeasuredDimension(resolveSize(desiredW, widthMeasureSpec), resolveSize(desiredH, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val d = depth
        val o = d * press // how far the face has sunk
        val a = if (isEnabled) 255 else 90

        // Right edge
        edgePaint.color = style.right; edgePaint.alpha = a
        path.reset()
        path.moveTo(w - d + o, o); path.lineTo(w, d); path.lineTo(w, h); path.lineTo(w - d + o, h - d + o); path.close()
        canvas.drawPath(path, edgePaint)
        // Bottom edge
        edgePaint.color = style.bottom; edgePaint.alpha = a
        path.reset()
        path.moveTo(o, h - d + o); path.lineTo(w - d + o, h - d + o); path.lineTo(w, h); path.lineTo(d, h); path.close()
        canvas.drawPath(path, edgePaint)
        // Face
        facePaint.color = style.face; facePaint.alpha = a
        canvas.drawRect(o, o, w - d + o, h - d + o, facePaint)
        style.border?.let {
            borderPaint.color = it; borderPaint.alpha = a
            val s = borderPaint.strokeWidth / 2
            canvas.drawRect(o + s, o + s, w - d + o - s, h - d + o - s, borderPaint)
        }
        // Label
        textPaint.color = style.ink; textPaint.alpha = a
        val cx = (w - d) / 2 + o
        val cy = (h - d) / 2 + o - (textPaint.descent() + textPaint.ascent()) / 2
        canvas.drawText(label.uppercase(), cx, cy, textPaint)
    }

    private fun animateTo(target: Float, then: (() -> Unit)? = null) {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(press, target).apply {
            duration = 70
            addUpdateListener { press = it.animatedValue as Float; invalidate() }
            if (then != null) addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) = then()
            })
            start()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { animateTo(1f); performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); return true }
            MotionEvent.ACTION_UP -> {
                val inside = e.x in 0f..width.toFloat() && e.y in 0f..height.toFloat()
                animateTo(0f) { if (inside) performClick() }
                return true
            }
            MotionEvent.ACTION_CANCEL -> { animateTo(0f); return true }
        }
        return super.onTouchEvent(e)
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = android.widget.Button::class.java.name
    }
}
