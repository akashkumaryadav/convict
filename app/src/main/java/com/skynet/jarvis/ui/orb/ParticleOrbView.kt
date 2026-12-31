/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.orb

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.PowerManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.skynet.jarvis.ui.FrameMonitor
import com.skynet.jarvis.ui.neo.Motion
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.Tokens
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * The Convict orb from the portfolio, on the phone: ~2,400 glowing particles that morph between a
 * sphere (listening), a torus knot (thinking), an open hand (gestures) and a phone (on-device).
 * Drag to spin it; tap it to talk.
 *
 * Rendering is plain Canvas: [OrbProjector] blends, rotates and projects on the CPU into six buckets,
 * drawn with six additive drawPoints calls — no GL context, no textures, nothing allocated per frame.
 * [OrbPacer] decides the frame rate; when nothing is moving it stops completely.
 */
class ParticleOrbView(ctx: Context, particles: Int = 2400) : View(ctx) {

    private val set = OrbShapes.build(particles)
    private val projector = OrbProjector(set)
    private val reduceMotion = !Motion.enabled(ctx)
    private val morph = OrbMorph(OrbMode.LISTENING, reduceMotion)

    /** Called when the orb is tapped (not dragged). */
    var onTap: (() -> Unit)? = null

    private val power = ctx.getSystemService(PowerManager::class.java)

    // Rotation (radians) and its velocity (radians per 60 Hz frame, like scenes.js).
    private var rotX = 0.25f
    private var rotY = 0f
    private var velX = 0.0015f
    private var velY = 0.005f
    private var time = 0f
    private var voice = 0f
    private var lastFrameNs = 0L
    private var wakeAt = SystemClock.uptimeMillis()
    private var scheduled = false
    private val visRect = android.graphics.Rect()
    /** IDLE pacing: a frame with no drawing, then a drawn one (allocated once, not per frame). */
    private val halfRate = Runnable { postInvalidateOnAnimation() }

    // Touch.
    private var dragging = false
    private var moved = 0f
    private var lastX = 0f
    private var lastY = 0f

    private val pointPaints = Array(OrbProjector.BUCKETS) { b ->
        val colour = b / 2; val near = b % 2 == 1
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            blendMode = BlendMode.PLUS
            val t = 0.15f + colour * 0.35f // three steps from colorA to colorB
            color = mix(Tokens.Accent.ORB_A, Tokens.Accent.ORB_B, t)
            alpha = if (near) 230 else 120
        }
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private var sizePx = 0f

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "Talk to Convict"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    /** The shape to show. Changing it wakes the orb (and morphs, unless motion is off). */
    var mode: OrbMode
        get() = morph.mode
        set(m) {
            if (m == morph.mode) return
            morph.to(m)
            stateDescription = m.label
            wake()
        }

    /** A voice level 0..1: swells the sphere's breathing while you speak (decays on its own). */
    fun pulse(level: Float) {
        voice = (voice + level).coerceAtMost(1f)
        wake()
    }

    private fun wake() {
        wakeAt = SystemClock.uptimeMillis()
        schedule()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val side = minOf(w, h).toFloat()
        sizePx = side / 260f // point size scales with the orb, ~4 px at 1,080 px
        glow.shader = RadialGradient(w / 2f, h / 2f, side * 0.48f,
            intArrayOf(0x40FF7A3D, 0x14FF7A3D, 0x00FF7A3D), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        wake()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        // Square-ish: as tall as it is wide, capped so the hero still shows the text below on small screens.
        val h = minOf(w, Neo.dp(context, 340))
        setMeasuredDimension(w, resolveSize(h, heightMeasureSpec))
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); lastFrameNs = 0; wake() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); scheduled = false }
    override fun onVisibilityAggregated(isVisible: Boolean) { super.onVisibilityAggregated(isVisible); if (isVisible) wake() }
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) { super.onWindowFocusChanged(hasWindowFocus); if (hasWindowFocus) wake() }

    private fun visibleNow(): Boolean {
        if (!isAttachedToWindow || !isShown || windowVisibility != VISIBLE) return false
        return getGlobalVisibleRect(visRect) && visRect.height() > height / 5 // scrolled mostly off screen → stop
    }

    private fun rate(): OrbPacer.Rate = OrbPacer.rate(OrbPacer.Input(
        visible = visibleNow(),
        motion = !reduceMotion,
        powerSave = power?.isPowerSaveMode == true,
        settled = morph.settled,
        touching = dragging,
        spinning = abs(velX - 0.0015f) > 0.0004f || abs(velY - 0.005f) > 0.0004f,
        voice = voice > 0.01f,
        msSinceWake = SystemClock.uptimeMillis() - wakeAt,
    ))

    private fun schedule() {
        if (scheduled) return
        scheduled = true
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        scheduled = false
        val now = System.nanoTime()
        val t0 = now
        val dt = if (lastFrameNs == 0L) 1 / 60f else ((now - lastFrameNs) / 1e9f).coerceIn(0f, 0.05f)
        lastFrameNs = now
        val r = rate()
        val moving = r != OrbPacer.Rate.STOP
        if (moving) {
            time += dt
            morph.step(dt)
            voice *= exp(-dt * 4f)
            val f = dt * 60f // velocities are per 60 Hz frame
            if (!dragging) { velX += (0.0015f - velX) * 0.02f * f; velY += (0.005f - velY) * 0.02f * f }
            rotY += velY * f
            rotX = (rotX + velX * f).coerceIn(-0.9f, 0.9f)
        }
        val amp = 0.05f + if (morph.mode == OrbMode.LISTENING) voice * 0.35f + sin(time * 2.2f) * 0.02f else 0.02f
        projector.project(morph.weights, rotX, rotY, time, if (reduceMotion) 0f else amp, morph.burst, width, height)

        canvas.drawCircle(width / 2f, height / 2f, minOf(width, height) * 0.48f, glow)
        for (b in 0 until OrbProjector.BUCKETS) {
            val n = projector.count[b]
            if (n == 0) continue
            val p = pointPaints[b]
            p.strokeWidth = sizePx * (if (b % 2 == 1) 1.15f else 0.8f) * (0.8f + (b / 2) * 0.2f)
            canvas.drawPoints(projector.points[b], 0, n * 2, p)
        }
        if (FrameMonitor.on) com.skynet.jarvis.core.FrameStats.shared.record(FRAME_TAG, (System.nanoTime() - t0) / 1e6f)

        when (r) {
            OrbPacer.Rate.FULL -> schedule()
            OrbPacer.Rate.IDLE -> {
                // Every other vsync: post a no-draw frame callback, then draw on the next.
                scheduled = true
                postOnAnimation(halfRate)
            }
            OrbPacer.Rate.STOP -> lastFrameNs = 0 // next wake starts with a fresh clock
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = true; moved = 0f; lastX = e.x; lastY = e.y
                parent?.requestDisallowInterceptTouchEvent(false)
                projector.pointerX = e.x; projector.pointerY = e.y; projector.pointerForce = 0.4f
                wake(); return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - lastX; val dy = e.y - lastY
                moved += abs(dx) + abs(dy)
                // Once it's clearly a horizontal spin, keep the scroll view from stealing it.
                if (moved > touchSlop() && abs(dx) > abs(dy)) parent?.requestDisallowInterceptTouchEvent(true)
                val k = 0.004f * (Neo.dp(context, 1).toFloat() / 2.6f).coerceAtLeast(0.4f) // px → radians, density-aware
                velY = dx * k; velX = dy * k
                lastX = e.x; lastY = e.y
                projector.pointerX = e.x; projector.pointerY = e.y
                wake(); return true
            }
            MotionEvent.ACTION_UP -> {
                val tap = moved < touchSlop()
                dragging = false; projector.pointerForce = 0f
                if (tap) performClick()
                wake(); return true
            }
            MotionEvent.ACTION_CANCEL -> { dragging = false; projector.pointerForce = 0f; wake(); return true }
        }
        return super.onTouchEvent(e)
    }

    private fun touchSlop() = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    override fun performClick(): Boolean {
        super.performClick()
        performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
        onTap?.invoke()
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = android.widget.Button::class.java.name
    }

    companion object {
        const val FRAME_TAG = "orb"

        private fun mix(a: Int, b: Int, t: Float): Int = Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
        )
    }
}
