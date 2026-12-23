/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.debug

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import com.skynet.jarvis.gestures.P
import com.skynet.jarvis.gestures.Pose
import com.skynet.jarvis.ui.neo.Neo

/**
 * Draws the 21 hand landmarks + skeleton over the camera preview, exactly where MediaPipe
 * thinks your hand is. Preview is FIT_CENTER 4:3 portrait and mirrored (front camera),
 * so landmarks are letterboxed the same way and x is flipped.
 */
class LandmarkOverlay(ctx: Context) : View(ctx) {
    private var hand: List<P>? = null
    private var pose: Pose = Pose.OTHER
    private var armed = false

    private val bone = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = Neo.dp(ctx, 3).toFloat(); strokeCap = Paint.Cap.ROUND }
    private val joint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Neo.TEXT }
    private val tip = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelBg = Paint().apply { color = Neo.BG; alpha = 200 }
    private val labelText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Neo.TEXT; typeface = Neo.bold; textSize = Neo.dp(ctx, 14).toFloat(); letterSpacing = 0.12f
    }

    fun update(hand: List<P>?, pose: Pose, armed: Boolean) {
        this.hand = hand; this.pose = pose; this.armed = armed
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        // Image rect of a 3:4 portrait frame fitted into the view.
        val imgAspect = 3f / 4f
        val (iw, ih) = if (w / h > imgAspect) (h * imgAspect) to h else w to (w / imgAspect)
        val ox = (w - iw) / 2; val oy = (h - ih) / 2
        fun px(p: P) = ox + (1f - p.x) * iw // mirrored like the front preview
        fun py(p: P) = oy + p.y * ih

        val hd = hand
        val label = if (hd == null) "NO HAND" else "${pose.name}${if (armed) "  ·  ARMED" else ""}"
        val tw = labelText.measureText(label)
        val pad = Neo.dp(context, 10).toFloat()
        c.drawRect(ox, oy, ox + tw + pad * 2, oy + labelText.textSize + pad * 2, labelBg)
        c.drawText(label, ox + pad, oy + pad + labelText.textSize * 0.85f, labelText)
        if (hd == null || hd.size < 21) return

        bone.color = if (armed) Neo.ACCENT else Neo.DATA
        for ((a, b) in CONNECTIONS) c.drawLine(px(hd[a]), py(hd[a]), px(hd[b]), py(hd[b]), bone)
        val r = Neo.dp(context, 4).toFloat()
        hd.forEachIndexed { i, p ->
            val isTip = i in TIPS
            tip.color = if (armed) Neo.ACCENT else Neo.DATA
            c.drawCircle(px(p), py(p), if (isTip) r * 1.6f else r, if (isTip) tip else joint)
        }
    }

    companion object {
        private val TIPS = setOf(4, 8, 12, 16, 20)
        val CONNECTIONS = listOf(
            0 to 1, 1 to 2, 2 to 3, 3 to 4,
            0 to 5, 5 to 6, 6 to 7, 7 to 8,
            5 to 9, 9 to 10, 10 to 11, 11 to 12,
            9 to 13, 13 to 14, 14 to 15, 15 to 16,
            13 to 17, 0 to 17, 17 to 18, 18 to 19, 19 to 20,
        )
    }
}
