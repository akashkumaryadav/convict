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
        ratios: List<Float>? = null,
        pinch: Boolean = false,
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
            val ratio = ratios?.get(i) ?: ratio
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
        if (pinch) pts[4] = P(pts[8].x + 0.01f, pts[8].y + 0.01f) // thumb tip on index tip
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

    // ───────────── new gestures ─────────────

    private fun frames(from: Long, to: Long, h: () -> List<P>) = (from..to step 33).map { it to h() }

    private val point = listOf(2.0f, 1.05f, 1.05f, 1.05f)
    private val vSign = listOf(2.0f, 2.0f, 1.05f, 1.05f)
    private val relaxed = listOf(1.5f, 1.8f, 1.8f, 1.8f)

    @Test fun newPosesClassify() {
        assertEquals(Pose.POINT, Poses.classify(hand(1f, ratios = point, thumbOut = false)))
        assertEquals(Pose.V_SIGN, Poses.classify(hand(1f, ratios = vSign, thumbOut = false)))
        assertEquals(Pose.PINCH, Poses.classify(hand(1f, ratios = relaxed, pinch = true)))
        assertEquals(Pose.THUMBS_DOWN, Poses.classify(hand(1.05f, rollDeg = 180.0, thumbUp = true)))
        // A fist with the thumb resting near the index tip is still a fist, not a pinch.
        assertEquals(Pose.FIST, Poses.classify(hand(1.05f, thumbOut = false)))
    }

    @Test fun fastVerticalMoveIsSwipeUpOrDown() {
        val up = (1..5).map { i -> (600L + i * 30) to hand(2.0f, wrist = P(0.5f, 0.75f - 0.06f * i)) }
        assertEquals(listOf(Gesture.Armed, Gesture.Swipe(Dir.UP)), run(GestureConfig(), armFrames() + up))
        val down = (1..5).map { i -> (600L + i * 30) to hand(2.0f, wrist = P(0.5f, 0.45f + 0.06f * i)) }
        assertEquals(listOf(Gesture.Armed, Gesture.Swipe(Dir.DOWN)), run(GestureConfig(), armFrames() + down))
    }

    @Test fun verticalSwipesCanBeDisabled() {
        val up = (1..5).map { i -> (600L + i * 30) to hand(2.0f, wrist = P(0.5f, 0.75f - 0.06f * i)) }
        assertEquals(listOf(Gesture.Armed), run(GestureConfig(verticalSwipes = false), armFrames() + up))
    }

    @Test fun diagonalMoveIsNotASwipe() {
        val diag = (1..5).map { i -> (600L + i * 30) to hand(2.0f, wrist = P(0.5f - 0.06f * i, 0.75f - 0.06f * i)) }
        assertEquals(listOf(Gesture.Armed), run(GestureConfig(), armFrames() + diag))
    }

    @Test fun swipeNeedsArming() {
        val move = (1..5).map { i -> (i * 30L) to hand(2.0f, wrist = P(0.5f - 0.06f * i, 0.7f)) }
        assertTrue(run(GestureConfig(), move).isEmpty())
    }

    @Test fun raisingAnOpenHandDoesNotArm() {
        // Palm open but moving up through the frame the whole time: never still for armHoldMs.
        val raise = (0..20).map { i -> (i * 33L) to hand(2.0f, wrist = P(0.5f, 0.95f - 0.03f * i)) }
        assertTrue(run(GestureConfig(), raise).isEmpty())
    }

    @Test fun pinchTapFiresOncePerTouch() {
        val touch = frames(600, 800) { hand(1f, ratios = relaxed, pinch = true) }
        val release = frames(833, 900) { hand(1f, ratios = relaxed) }
        val touch2 = frames(933, 1100) { hand(1f, ratios = relaxed, pinch = true) }
        val out = run(GestureConfig(), armFrames() + touch + release + touch2)
        assertEquals(listOf(Gesture.Armed, Gesture.Pinch, Gesture.Pinch), out)
    }

    @Test fun pointAndVSignNeedArmingAndHold() {
        val pointHold = frames(600, 1200) { hand(1f, ratios = point, thumbOut = false) }
        assertEquals(listOf(Gesture.Armed, Gesture.Point), run(GestureConfig(), armFrames() + pointHold))
        // Not armed → nothing.
        assertTrue(run(GestureConfig(), frames(0, 1200) { hand(1f, ratios = point, thumbOut = false) }).isEmpty())
        // Unless the config allows unarmed poses.
        assertEquals(listOf(Gesture.Point),
            run(GestureConfig(requireArmForPoses = false), frames(0, 1200) { hand(1f, ratios = point, thumbOut = false) }))

        val vHold = frames(600, 1200) { hand(1f, ratios = vSign, thumbOut = false) }
        assertEquals(listOf(Gesture.Armed, Gesture.Victory), run(GestureConfig(), armFrames() + vHold))
        // A flash of the pose shorter than the hold time does nothing.
        val flash = frames(600, 700) { hand(1f, ratios = vSign, thumbOut = false) }
        assertEquals(listOf(Gesture.Armed), run(GestureConfig(), armFrames() + flash))
    }

    @Test fun thumbsDownHolds() {
        val down = frames(0, 600) { hand(1.05f, rollDeg = 180.0, thumbUp = true) }
        assertEquals(listOf(Gesture.ThumbsDown), run(GestureConfig(), down))
    }

    @Test fun disarmDropsArmedState() {
        val out = mutableListOf<Gesture>()
        val e = GestureEngine(GestureConfig()) { out += it }
        armFrames().forEach { (t, h) -> e.onFrame(h, t) }
        e.disarm()
        // Swipe right after disarm: ignored, and the held palm must be re-held to re-arm.
        (1..5).forEach { i -> e.onFrame(hand(2.0f, wrist = P(0.5f - 0.06f * i, 0.7f)), 600L + i * 30) }
        assertEquals(listOf(Gesture.Armed), out)
    }

    @Test fun kindsMapEveryGesture() {
        assertEquals(GestureKind.KNOB_CW, Gesture.Knob(1).kind)
        assertEquals(GestureKind.KNOB_CCW, Gesture.Knob(-1).kind)
        assertEquals(GestureKind.SWIPE_UP, Gesture.Swipe(Dir.UP).kind)
        assertEquals(GestureKind.FIST, Gesture.Exit.kind)
        assertEquals(null, Gesture.Armed.kind)
    }

    @Test fun engineIsFast() {
        val e = GestureEngine(GestureConfig()) {}
        val h = hand(1.45f)
        val t0 = System.nanoTime()
        repeat(20_000) { e.onFrame(h, it * 33L) }
        val perFrameUs = (System.nanoTime() - t0) / 20_000 / 1000.0
        assertTrue("engine took $perFrameUs µs/frame", perFrameUs < 200)
    }
}
