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

    private val box = FloatArray(4)
    private val pad = Neo.dp(ctx, 10).toFloat()
    private val jointR = Neo.dp(ctx, 4).toFloat()
    /** The label and its width, rebuilt only when the pose / armed / hand-present state changes (not per frame). */
    private var label = "NO HAND"
    private var labelW = labelText.measureText(label)

    fun update(hand: List<P>?, pose: Pose, armed: Boolean) {
        val relabel = (hand == null) != (this.hand == null) || pose != this.pose || armed != this.armed
        this.hand = hand; this.pose = pose; this.armed = armed
        if (relabel) {
            label = if (hand == null) "NO HAND" else "${pose.name}${if (armed) "  ·  ARMED" else ""}"
            labelW = labelText.measureText(label)
        }
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        // ~30 Hz while the camera runs: no allocation here (FR-42). Image rect of a 3:4 portrait frame fitted into the view.
        ViewFit.letterbox(width.toFloat(), height.toFloat(), 3f / 4f, box)
        val ox = box[ViewFit.X]; val oy = box[ViewFit.Y]

        val hd = hand
        c.drawRect(ox, oy, ox + labelW + pad * 2, oy + labelText.textSize + pad * 2, labelBg)
        c.drawText(label, ox + pad, oy + pad + labelText.textSize * 0.85f, labelText)
        if (hd == null || hd.size < 21) return

        bone.color = if (armed) Neo.ACCENT else Neo.DATA
        tip.color = bone.color
        var k = 0
        while (k < BONES.size) {
            val a = hd[BONES[k]]; val b = hd[BONES[k + 1]]
            c.drawLine(px(a), py(a), px(b), py(b), bone)
            k += 2
        }
        for (i in 0 until hd.size) {
            val p = hd[i]
            val isTip = i == 4 || i == 8 || i == 12 || i == 16 || i == 20
            c.drawCircle(px(p), py(p), if (isTip) jointR * 1.6f else jointR, if (isTip) tip else joint)
        }
    }

    private fun px(p: P) = box[ViewFit.X] + (1f - p.x) * box[ViewFit.W] // mirrored like the front preview
    private fun py(p: P) = box[ViewFit.Y] + p.y * box[ViewFit.H]

    companion object {
        val CONNECTIONS = listOf(
            0 to 1, 1 to 2, 2 to 3, 3 to 4,
            0 to 5, 5 to 6, 6 to 7, 7 to 8,
            5 to 9, 9 to 10, 10 to 11, 11 to 12,
            9 to 13, 13 to 14, 14 to 15, 15 to 16,
            13 to 17, 0 to 17, 17 to 18, 18 to 19, 19 to 20,
        )
        /** [CONNECTIONS] flattened (a, b, a, b…) for allocation-free drawing. */
        val BONES: IntArray = CONNECTIONS.flatMap { listOf(it.first, it.second) }.toIntArray()
    }
}
