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
        SECONDARY(Tokens.Button.SECONDARY_FACE, Tokens.Button.SECONDARY_RIGHT, Tokens.Button.SECONDARY_BOTTOM, Neo.TEXT, Tokens.Button.SECONDARY_BORDER),
        LIGHT(Tokens.Button.LIGHT_FACE, Tokens.Button.LIGHT_RIGHT, Tokens.Button.LIGHT_BOTTOM, Neo.BG, null),
        DANGER(Tokens.Button.DANGER_FACE, Tokens.Button.DANGER_RIGHT, Tokens.Button.DANGER_BOTTOM, Neo.TEXT, null),
    }

    /** Setting the same text is free; a new text re-measures only if its width changed (no layout pass per poll). */
    var label: String = label
        set(v) {
            if (v == field) return
            field = v
            contentDescription = v
            val oldW = textW
            shown = v.uppercase()
            textPaint.textSize = baseTextSize
            textW = textPaint.measureText(shown)
            if (textW != oldW) requestLayout()
            if (width > 0) fit(width)
            invalidate()
        }

    private val depth = Neo.dp(ctx, if (compact) Tokens.Pop.DEPTH_COMPACT else Tokens.Pop.DEPTH).toFloat()
    private val padH = Neo.dp(ctx, if (compact) Tokens.Pop.PAD_H_COMPACT else Tokens.Pop.PAD_H)
    private val faceH = Neo.dp(ctx, if (compact) Tokens.Pop.FACE_HEIGHT_COMPACT else Tokens.Pop.FACE_HEIGHT)
    private var press = 0f
    private var anim: ValueAnimator? = null

    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = Neo.dp(ctx, 1).toFloat() }
    private val textPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Neo.bold
        // sp, so the label follows the phone's font size; the face grows with it (no clipping).
        textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
            if (compact) Tokens.Type.CAPTION else Tokens.Type.BODY, ctx.resources.displayMetrics)
        letterSpacing = 0.14f
        textAlign = Paint.Align.CENTER
    }
    private val path = Path()
    /** The drawn (uppercase) label and its width: computed when the label changes, never in onDraw. */
    private var shown = label.uppercase()
    private var textW = textPaint.measureText(shown)
    private val baseTextSize = textPaint.textSize
    private val textH = textPaint.fontMetrics.let { it.descent - it.ascent }
    /** What onDraw draws: [shown], shrunk (to 70 %) or ellipsized when a narrow slot or a large font won't fit it. */
    private var drawn: CharSequence = shown

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { fit(w) }

    private fun fit(w: Int) {
        textPaint.textSize = baseTextSize
        val room = w - depth - padH / 2f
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
        val desiredW = (textW + padH + depth).toInt()
        // ≥ 48 dp including the edge (Tokens.TOUCH_MIN_DP); taller when a large font scale needs it.
        val desiredH = (maxOf(faceH.toFloat(), textH + padH / 2f) + depth).toInt()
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
        canvas.drawText(drawn, 0, drawn.length, cx, cy, textPaint)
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
