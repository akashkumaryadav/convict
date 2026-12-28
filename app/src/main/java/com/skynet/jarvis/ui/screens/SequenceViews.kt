/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator
import com.skynet.jarvis.gestures.SeqMath
import com.skynet.jarvis.ui.debug.LandmarkOverlay
import com.skynet.jarvis.ui.neo.Motion
import com.skynet.jarvis.ui.neo.Neo
import kotlin.math.max

/**
 * Looping stick-figure replay of one recorded sequence take, so a review feels like watching the
 * clip. Drawn mirrored like the camera preview. With system animations off it shows a static
 * ghost trail of key frames instead.
 */
class SkeletonReplayView(ctx: Context, private val take: FloatArray, private val durationMs: Long) : View(ctx) {
    private val frames = Array(SeqMath.FRAMES) { SeqMath.skeleton(take, it) }
    private var phase = 0f
    private var anim: ValueAnimator? = null
    private val bone = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = Neo.dp(ctx, 2).toFloat(); strokeCap = Paint.Cap.ROUND }
    private val joint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Neo.TEXT }
    private val trail = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = Neo.dp(ctx, 1).toFloat(); color = Neo.FAINT
    }
    private val bg = Paint().apply { color = Neo.BG }
    private val scratch = FloatArray(SeqMath.SHAPE)
    private val path = Path()
    private val rect = android.graphics.RectF()
    private val fit = FloatArray(3)
    private val radius = Neo.dp(ctx, 8).toFloat()
    private val pad = Neo.dp(ctx, 10).toFloat()
    private val jointR = Neo.dp(ctx, 2).toFloat()

    // Fit every frame (hand + travel) into the view.
    private val minX: Float; private val maxX: Float; private val minY: Float; private val maxY: Float
    init {
        var a = Float.MAX_VALUE; var b = -Float.MAX_VALUE; var c = Float.MAX_VALUE; var d = -Float.MAX_VALUE
        frames.forEach { f -> for (i in 0 until 21) { a = minOf(a, f[2 * i]); b = maxOf(b, f[2 * i]); c = minOf(c, f[2 * i + 1]); d = maxOf(d, f[2 * i + 1]) } }
        minX = a; maxX = b; minY = c; maxY = d
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!Motion.enabled(context)) return
        // Play at real speed, then rest briefly on the last frame before looping.
        val playMs = durationMs.coerceIn(400, 5_000)
        anim = ValueAnimator.ofFloat(0f, 1f + REST_MS.toFloat() / playMs).apply {
            duration = playMs + REST_MS
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { phase = (it.animatedValue as Float).coerceAtMost(1f); invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        anim?.cancel(); anim = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        // Allocation-free per frame (FR-42): the fit is pure (ViewFit), the rect and arrays are reused.
        val w = width.toFloat(); val h = height.toFloat()
        rect.set(0f, 0f, w, h)
        c.drawRoundRect(rect, radius, radius, bg)
        com.skynet.jarvis.ui.debug.ViewFit.fitMirrored(minX, maxX, minY, maxY, w, h, pad, fit)

        // Wrist travel path (the same every frame for a given size).
        if (pathW != w || pathH != h) {
            pathW = w; pathH = h
            path.reset()
            for (i in frames.indices) { val f = frames[i]; if (i == 0) path.moveTo(px(f[0]), py(f[1])) else path.lineTo(px(f[0]), py(f[1])) }
        }
        c.drawPath(path, trail)

        if (anim == null) {
            // Static: ghosted key frames, last one solid.
            for (k in KEY_FRAMES.indices) { val n = KEY_FRAMES[k]; drawHand(c, frames[n], n, if (k == KEY_FRAMES.size - 1) 255 else 70) }
            return
        }
        val pos = phase * (SeqMath.FRAMES - 1)
        val n = pos.toInt().coerceIn(0, SeqMath.FRAMES - 2)
        val u = pos - n
        val a = frames[n]; val b = frames[n + 1]
        for (i in scratch.indices) scratch[i] = a[i] + (b[i] - a[i]) * u
        drawHand(c, scratch, n, 255)
    }

    private var pathW = -1f
    private var pathH = -1f
    private fun px(x: Float) = com.skynet.jarvis.ui.debug.ViewFit.mx(fit, x)
    private fun py(y: Float) = com.skynet.jarvis.ui.debug.ViewFit.my(fit, y)

    private fun drawHand(c: Canvas, f: FloatArray, n: Int, alpha: Int) {
        // Palm towards the camera = blue, back of the hand = lime (so turning over is visible).
        val facing = take[n * SeqMath.F + SeqMath.FACE]
        bone.color = if (facing >= 0f) Neo.DATA else Neo.ACCENT
        bone.alpha = alpha; joint.alpha = alpha
        val bones = LandmarkOverlay.BONES
        var k = 0
        while (k < bones.size) {
            val i = bones[k]; val j = bones[k + 1]
            c.drawLine(px(f[2 * i]), py(f[2 * i + 1]), px(f[2 * j]), py(f[2 * j + 1]), bone)
            k += 2
        }
        for (i in 0 until 21) c.drawCircle(px(f[2 * i]), py(f[2 * i + 1]), jointR, joint)
    }

    private companion object {
        const val REST_MS = 500L
        val KEY_FRAMES = intArrayOf(0, SeqMath.FRAMES / 3, 2 * SeqMath.FRAMES / 3, SeqMath.FRAMES - 1)
    }
}

/** Recording timeline: a thin track that fills as the clip grows towards the 5 s maximum. */
class RecTimeline(ctx: Context) : View(ctx) {
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Neo.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Neo.ACCENT }
    private var shown = 0f
    private var target = 0f
    private var anim: ValueAnimator? = null

    /** Set progress 0..1; small steps glide (≤ 160 ms) so per-frame updates look continuous. */
    fun setProgress(p: Float, recording: Boolean) {
        fill.color = if (recording) Neo.CRIT else Neo.ACCENT
        val next = p.coerceIn(0f, 1f)
        if (next == target) { invalidate(); return }
        target = next
        anim?.cancel()
        if (!Motion.enabled(context) || next < shown) { shown = next; invalidate(); return }
        anim = ValueAnimator.ofFloat(shown, next).apply {
            duration = Motion.SHORT
            interpolator = Motion.EASE
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() { anim?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat(); val w = width.toFloat()
        val r = h / 2
        c.drawRoundRect(0f, 0f, w, h, r, r, track)
        if (shown > 0f) c.drawRoundRect(0f, 0f, max(h, w * shown), h, r, r, fill)
    }
}
