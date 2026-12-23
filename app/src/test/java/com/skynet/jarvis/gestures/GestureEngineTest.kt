/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class GestureEngineTest {

    /**
     * Synthetic MediaPipe hand. [ratio] = fingertip→wrist / knuckle→wrist
     * (2.0 open, ~1.45 claw, ~1.05 fist). [rollDeg] rotates the whole hand in the image plane.
     */
    private fun hand(
        ratio: Float,
        rollDeg: Double = 0.0,
        wrist: P = P(0.5f, 0.7f),
        thumbOut: Boolean = true,
        thumbUp: Boolean = false,
    ): List<P> {
        val palm = 0.2f
        val base = Math.toRadians(-90.0 + rollDeg) // fingers point up
        fun at(angle: Double, dist: Float) =
            P(wrist.x + (cos(angle) * dist).toFloat(), wrist.y + (sin(angle) * dist).toFloat())

        val pts = MutableList(21) { wrist }
        val spreads = listOf(-0.30, -0.10, 0.10, 0.30)
        val mcps = listOf(5, 9, 13, 17)
        val mcpDist = listOf(0.95f, 1.0f, 0.95f, 0.85f).map { it * palm }
        for (i in 0..3) {
            val a = base + spreads[i]
            val m = mcpDist[i]
            pts[mcps[i]] = at(a, m)
            pts[mcps[i] + 1] = at(a, m * (1 + (ratio - 1) * 0.4f))
            pts[mcps[i] + 2] = at(a, m * (1 + (ratio - 1) * 0.7f))
            pts[mcps[i] + 3] = at(a, m * ratio)
        }
        val ta = when {
            thumbUp -> base
            thumbOut -> base - 1.0
            else -> base - 0.35
        }
        val tipDist = when {
            thumbUp -> 1.6f
            thumbOut -> 1.0f
            else -> 0.8f
        }
        pts[1] = at(ta, 0.3f * palm)
        pts[2] = at(ta, 0.55f * palm)
        pts[3] = at(ta, 0.75f * palm * if (thumbUp) 1.5f else 1f)
        pts[4] = at(ta, tipDist * palm)
        return pts
    }

    private fun run(cfg: GestureConfig, frames: List<Pair<Long, List<P>?>>): List<Gesture> {
        val out = mutableListOf<Gesture>()
        val e = GestureEngine(cfg) { out += it }
        frames.forEach { (t, h) -> e.onFrame(h, t) }
        return out
    }

    private fun armFrames(until: Long = 500): List<Pair<Long, List<P>?>> =
        (0..until step 33).map { it to hand(2.0f) }

    @Test fun posesClassify() {
        assertEquals(Pose.OPEN, Poses.classify(hand(2.0f)))
        assertEquals(Pose.CLAW, Poses.classify(hand(1.45f)))
        assertEquals(Pose.FIST, Poses.classify(hand(1.05f, thumbOut = false)))
        assertEquals(Pose.THUMBS_UP, Poses.classify(hand(1.05f, thumbUp = true)))
    }

    @Test fun openPalmArms() {
        val out = run(GestureConfig(), armFrames())
        assertEquals(listOf(Gesture.Armed), out)
    }

    @Test fun clawTwistTurnsKnob() {
        // Twist 50° clockwise in the raw image = anticlockwise from the user's view (mirrored) → 3 steps down.
        val twist = (0..50 step 5).mapIndexed { i, deg -> (600L + i * 33) to hand(1.45f, rollDeg = deg.toDouble()) }
        val out = run(GestureConfig(mirrored = true), armFrames() + twist)
        assertEquals(listOf(Gesture.Armed, Gesture.Knob(-1), Gesture.Knob(-1), Gesture.Knob(-1)), out)

        val out2 = run(GestureConfig(mirrored = false), armFrames() + twist)
        assertEquals(3, out2.count { it == Gesture.Knob(1) })
    }

    @Test fun knobNeedsArming() {
        val twist = (0..90 step 5).mapIndexed { i, deg -> (i * 33L) to hand(1.45f, rollDeg = deg.toDouble()) }
        assertTrue(run(GestureConfig(), twist).isEmpty())
    }

    @Test fun fastHorizontalMoveIsSwipe() {
        val move = (1..5).map { i -> (600L + i * 30) to hand(2.0f, wrist = P(0.5f - 0.06f * i, 0.7f)) }
        val out = run(GestureConfig(mirrored = true), armFrames() + move)
        // Hand moved left in the raw image = user's RIGHT.
        assertEquals(listOf(Gesture.Armed, Gesture.Swipe(Dir.RIGHT)), out)
    }

    @Test fun fistHoldExits() {
        val fist = (0..1300 step 33).map { it.toLong() to hand(1.05f, thumbOut = false) }
        assertEquals(listOf(Gesture.Exit), run(GestureConfig(), fist))
    }

    @Test fun thumbsUpConfirms() {
        val thumbs = (0..600 step 33).map { it.toLong() to hand(1.05f, thumbUp = true) }
        assertEquals(listOf(Gesture.ThumbsUp), run(GestureConfig(), thumbs))
    }
}
