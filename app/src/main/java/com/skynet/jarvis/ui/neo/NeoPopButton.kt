/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.neo

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Skynet's button (the name is historical): a soft-cornered face in the portfolio's style — peach fill
 * for the one primary action, an outlined face like "View on GitHub" for the rest. Labels are sentence
 * case in Inter SemiBold. Pressing sinks the face slightly (scale 0.97) and deepens it; releasing springs back.
 */
class NeoPopButton(
    ctx: Context,
    label: String,
    var style: Style = Style.PRIMARY,
    private val compact: Boolean = false,
) : View(ctx) {

    /** face, pressed face, ink, border (null = none). */
    enum class Style(val face: Int, val pressed: Int, val ink: Int, val border: Int?) {
        PRIMARY(Neo.ACCENT, 0xFFE08F66.toInt(), Neo.BG, null),
        SECONDARY(Tokens.Button.SECONDARY_FACE, Tokens.Button.SECONDARY_PRESSED, Neo.TEXT, Tokens.Button.SECONDARY_BORDER),
        LIGHT(Tokens.Button.LIGHT_FACE, 0xFFE2D9CE.toInt(), Neo.BG, null),
        DANGER(Tokens.Button.DANGER_FACE, 0xFFA82425.toInt(), Neo.TEXT, null),
    }

    /** Setting the same text is free; a new text re-measures only if its width changed (no layout pass per poll). */
    var label: String = label
        set(v) {
            if (v == field) return
            field = v
            contentDescription = v
            val oldW = textW
            shown = v
            textPaint.textSize = baseTextSize
            textW = textPaint.measureText(shown)
            if (textW != oldW) requestLayout()
            if (width > 0) fit(width)
            invalidate()
        }

    private val padH = Neo.dp(ctx, if (compact) Tokens.Button.PAD_H_COMPACT else Tokens.Button.PAD_H)
    private val faceH = Neo.dp(ctx, if (compact) Tokens.Button.HEIGHT_COMPACT else Tokens.Button.HEIGHT)
    private val radius = Neo.dp(ctx, Tokens.Radius.BUTTON).toFloat()
    private var press = 0f
    private var anim: ValueAnimator? = null

    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = Neo.dp(ctx, 1).toFloat() }
    private val textPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Neo.bold
        // sp, so the label follows the phone's font size; the face grows with it (no clipping).
        textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
            if (compact) Tokens.Type.SMALL + 1 else Tokens.Type.LEAD + 1, ctx.resources.displayMetrics)
        textAlign = Paint.Align.CENTER
    }
    private val rect = android.graphics.RectF()
    /** The drawn label and its width: computed when the label changes, never in onDraw. */
    private var shown = label
    private var textW = textPaint.measureText(shown)
    private val baseTextSize = textPaint.textSize
    private val textH = textPaint.fontMetrics.let { it.descent - it.ascent }
    /** What onDraw draws: [shown], shrunk (to 70 %) or ellipsized when a narrow slot or a large font won't fit it. */
    private var drawn: CharSequence = shown

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { fit(w) }

    private fun fit(w: Int) {
        textPaint.textSize = baseTextSize
        val room = w - padH / 2f
        var tw = textPaint.measureText(shown)
        if (room > 0 && tw > room) {
            textPaint.textSize = baseTextSize * maxOf(0.7f, room / tw)
            tw = textPaint.measureText(shown)
        }
        drawn = if (room > 0 && tw > room) android.text.TextUtils.ellipsize(shown, textPaint, room, android.text.TextUtils.TruncateAt.END) else shown
    }

    init {
        isClickable = true
        isFocusable = true
        contentDescription = label
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredW = (textW + padH * 2).toInt()
        // ≥ 48 dp (Tokens.TOUCH_MIN_DP); taller when a large font scale needs it.
        val desiredH = maxOf(faceH.toFloat(), textH + padH / 2f).toInt()
        setMeasuredDimension(resolveSize(desiredW, widthMeasureSpec), resolveSize(desiredH, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val a = if (isEnabled) 255 else 90
        val s = 1f - 0.03f * press
        canvas.save()
        canvas.scale(s, s, w / 2, h / 2)
        rect.set(0f, 0f, w, h)
        facePaint.color = if (press > 0.5f) style.pressed else style.face; facePaint.alpha = a
        canvas.drawRoundRect(rect, radius, radius, facePaint)
        style.border?.let {
            borderPaint.color = it; borderPaint.alpha = a
            val b = borderPaint.strokeWidth / 2
            rect.inset(b, b)
            canvas.drawRoundRect(rect, radius, radius, borderPaint)
        }
        textPaint.color = style.ink; textPaint.alpha = a
        val cy = h / 2 - (textPaint.descent() + textPaint.ascent()) / 2
        canvas.drawText(drawn, 0, drawn.length, w / 2, cy, textPaint)
        canvas.restore()
    }

    private fun animateTo(target: Float, then: (() -> Unit)? = null) {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(press, target).apply {
            duration = Tokens.Motion.PRESS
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
