/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class AirCircleTest {
    /**
     * Fingertip positions tracing [turns] circles of radius [r] in the RAW image (y down), starting
     * at the top. [cwInImage] = clockwise as drawn on the raw (unmirrored) image.
     */
    private fun circlePath(turns: Double, r: Float = 0.11f, periodMs: Long = 900, t0: Long = 0, cwInImage: Boolean = true,
                           c: P = P(0.5f, 0.5f), noise: Float = 0.002f, rnd: Random = Random(1)): List<Pair<Long, P>> {
        val n = (turns * periodMs / 33).toInt()
        return (0..n).map { i ->
            val a = -PI / 2 + (if (cwInImage) 1 else -1) * 2 * PI * (i * 33.0 / periodMs)
            (t0 + i * 33L) to P(c.x + r * cos(a).toFloat() + rnd.nextGaussian().toFloat() * noise,
                c.y + r * sin(a).toFloat() + rnd.nextGaussian().toFloat() * noise)
        }
    }

    private fun steps(path: List<Pair<Long, P>>, mirrored: Boolean, palm: Float = 0.2f): List<Int> {
        val d = AirDial(mirrored = mirrored)
        return path.mapNotNull { (t, p) -> d.feed(p, palm, t).takeIf { it != 0 } }
    }

    @Test fun clockwiseIsAsTheUserSeesIt_mirrorAware() {
        // Clockwise on the raw front-camera image is anticlockwise for the user (the preview is a mirror).
        assertEquals(listOf(-1, -1), steps(circlePath(2.0), mirrored = true))
        assertEquals(listOf(1, 1), steps(circlePath(2.0), mirrored = false))
        assertEquals(listOf(1, 1), steps(circlePath(2.0, cwInImage = false), mirrored = true))
    }

    @Test fun directionSurvivesTheUprightRotation() {
        // The S25 front camera reports 270°: build the path in the sensor frame, turn it upright like
        // HandTracker does — a rotation, so the turning direction is unchanged.
        val upright = circlePath(2.0).map { (t, p) -> t to p }
        val sensor = upright.map { (t, p) -> t to P(1f - p.y, p.x) } // inverse of upright(…, 270)
        val back = sensor.map { (t, p) -> t to HandTracker.upright(p.x, p.y, 0f, 270) }
        back.zip(upright).forEach { (a, b) -> assertEquals(b.second.x, a.second.x, 1e-5f); assertEquals(b.second.y, a.second.y, 1e-5f) }
        assertEquals(steps(upright, true), steps(back, true))
    }

    @Test fun oneStepPer300Degrees() {
        assertEquals(0, steps(circlePath(0.7), true).size)   // 252°: not yet
        assertEquals(1, steps(circlePath(1.15), true).size)  // 414°
        assertEquals(2, steps(circlePath(2.0), true).size)   // 720°
        assertEquals(3, steps(circlePath(3.0), true).size)   // 1080°
    }

    @Test fun tinyCirclesAndJitterDontCount() {
        assertTrue(steps(circlePath(3.0, r = 0.02f), true).isEmpty())
        val rnd = Random(4)
        val jitter = (0..120).map { i -> (i * 33L) to P(0.5f + rnd.nextGaussian().toFloat() * 0.01f, 0.5f + rnd.nextGaussian().toFloat() * 0.01f) }
        assertTrue(steps(jitter, true).isEmpty())
    }

    @Test fun straightBackAndForthIsNotACircle() {
        val line = (0..120).map { i -> (i * 33L) to P(0.5f + 0.15f * sin(2 * PI * i * 33 / 800).toFloat(), 0.5f) }
        assertTrue(steps(line, true).isEmpty())
        val swipe = (0..15).map { i -> (i * 33L) to P(0.2f + 0.04f * i, 0.5f + 0.002f * i) }
        assertTrue(steps(swipe, true).isEmpty())
    }

    @Test fun stoppingResetsTheAccumulator() {
        val first = circlePath(0.7)                       // 252°
        val t = first.last().first
        val pause = (1..12).map { i -> (t + i * 33L) to first.last().second } // 400 ms still
        val second = circlePath(0.7, t0 = t + 13 * 33L)   // another 252°, from the top again
        assertTrue(steps(first + pause + second, true).isEmpty())
    }

    @Test fun reversingCountsTheOtherWay() {
        val cw = circlePath(0.7, cwInImage = true)
        val t = cw.last().first
        // Continue from the same point, now anticlockwise in the image for ~1.1 turns.
        val back = circlePath(1.1, t0 = t + 33, cwInImage = false).map { (tt, p) ->
            // start where the first path ended: rotate the second path by the first one's end angle
            val a = 2 * PI * 0.7
            val dx = p.x - 0.5f; val dy = p.y - 0.5f
            tt to P(0.5f + (dx * cos(a) - dy * sin(a)).toFloat(), 0.5f + (dx * sin(a) + dy * cos(a)).toFloat())
        }
        assertEquals(listOf(1), steps(cw + back, mirrored = true)) // raw ccw = user's clockwise
    }

    // ───────────── engine ─────────────

    private fun run(frames: List<Pair<Long, List<P>?>>, lib: CustomLibrary = CustomLibrary.EMPTY, mirrored: Boolean = true): List<Gesture> {
        val out = mutableListOf<Gesture>()
        val e = GestureEngine(GestureConfig(mirrored = mirrored), customs = { lib }) { out += it }
        frames.forEach { (t, h) -> e.onFrame(h, t) }
        return out
    }

    private val arm = (0..500L step 33).map { it to SeqSynth.hand(SeqSynth.OPEN, P(0.5f, 0.65f)) }

    /** A pointing hand whose index fingertip follows [path]. */
    private fun pointing(path: List<Pair<Long, P>>): List<Pair<Long, List<P>?>> = path.map { (t, tip) ->
        val h = SeqSynth.hand(SeqSynth.POINT, P(0.5f, 0.65f), thumb = 0f)
        val dx = tip.x - h[8].x; val dy = tip.y - h[8].y
        t to h.map { P(it.x + dx, it.y + dy, it.z) }
    }

    @Test fun engineTurnsAirCirclesIntoDialStepsAndNoSwipes() {
        val circles = pointing(circlePath(2.0, t0 = 600, cwInImage = false))
        val out = run(arm + circles)
        assertTrue("$out", Poses.classify(circles[0].second!!) == Pose.POINT)
        assertEquals("$out", listOf(Gesture.Armed, Gesture.Circle(1), Gesture.Circle(1)), out)
        assertEquals(GestureKind.CIRCLE_CW, Gesture.Circle(1).kind)
        assertEquals(GestureKind.CIRCLE_CCW, Gesture.Circle(-1).kind)
        assertFalse(out.any { it is Gesture.Swipe || it == Gesture.Point })
    }

    @Test fun airCircleNeedsArmingAndAPointingFinger() {
        assertTrue(run(pointing(circlePath(2.0))).isEmpty())
        // An open palm moving in a circle is not the dial (that's for recorded sequences / swipes).
        val palm = circlePath(2.0, t0 = 600).map { (t, p) -> t to SeqSynth.hand(SeqSynth.OPEN, P(p.x, p.y + 0.2f)) }
        assertFalse(run(arm + palm).any { it is Gesture.Circle })
    }

    @Test fun clawKnobStillWorks() {
        val claw = listOf(1.45f, 1.45f, 1.45f, 1.45f)
        val twist = (0..10).map { i -> (600L + i * 33) to SeqSynth.hand(claw, rollDeg = i * 5.0) }
        val out = run(arm + twist)
        assertTrue("$out", out.count { it is Gesture.Knob } >= 3)
        assertFalse(out.any { it is Gesture.Circle })
    }

    @Test fun recordedCircleMotionBeatsTheDialStep() {
        // A recorded fingertip circle (one turn, user-clockwise = raw anticlockwise).
        fun path(seed: Long) = circlePath(1.05, cwInImage = false, rnd = Random(seed)).map { it.second }
        val takes = (1..3L).map { CustomMath.normalizeStroke(path(it))!! }
        val g = CustomGesture("loop", "loop", CustomKind.MOTION, takes, spread = CustomMath.spread(CustomKind.MOTION, takes))
        val lib = CustomLibrary(listOf(g))
        val one = pointing(circlePath(1.05, t0 = 600, cwInImage = false))
        val hold = (1..15).map { i -> (one.last().first + i * 33L) to one.last().second }
        val out = run(arm + one + hold, lib)
        assertEquals("$out", listOf(Gesture.Armed, Gesture.Custom("loop", "loop", motion = true)), out)
        // Keep circling: it's the dial — both steps come out, no recorded match.
        val more = pointing(circlePath(2.2, t0 = 600, cwInImage = false))
        val out2 = run(arm + more + (1..15).map { i -> (more.last().first + i * 33L) to more.last().second }, lib)
        assertEquals("$out2", listOf(Gesture.Armed, Gesture.Circle(1), Gesture.Circle(1)), out2)
    }

    // ───────────── swipes: left = back, right = forward ─────────────

    @Test fun swipeDirectionIsAsTheUserSeesIt() {
        fun move(dx: Float) = (1..5).map { i -> (600L + i * 30) to SeqSynth.hand(SeqSynth.OPEN, P(0.5f + dx * i, 0.65f)) }
        // Raw image: hand moves toward larger x. On the mirrored preview that's the user's LEFT.
        assertEquals(listOf(Gesture.Armed, Gesture.Swipe(Dir.LEFT)), run(arm + move(0.06f), mirrored = true))
        assertEquals(listOf(Gesture.Armed, Gesture.Swipe(Dir.RIGHT)), run(arm + move(0.06f), mirrored = false))
        assertEquals(listOf(Gesture.Armed, Gesture.Swipe(Dir.RIGHT)), run(arm + move(-0.06f), mirrored = true))
    }

    @Test fun defaultsSwipeLeftBackRightForward_circlesTurnVolume() {
        val m = GestureMapping()
        assertEquals(TargetType.SMART_PREVIOUS, m.resolve(GestureKind.SWIPE_LEFT, null).target.type)
        assertEquals(TargetType.FORWARD, m.resolve(GestureKind.SWIPE_RIGHT, null).target.type)
        assertEquals(TargetType.VOLUME_UP, m.resolve(GestureKind.CIRCLE_CW, "any.app").target.type)
        assertEquals(TargetType.VOLUME_DOWN, m.resolve(GestureKind.CIRCLE_CCW, null).target.type)
        assertTrue(TargetType.SMART_PREVIOUS.label.startsWith("Back"))
        // Explicit Back / Forward are offered in the picker, and a per-app choice still wins.
        assertTrue(TargetType.BACK in TargetType.entries && TargetType.FORWARD in TargetType.entries)
        val yt = m.with("com.google.android.youtube", GestureKind.CIRCLE_CW, GestureTarget.of(TargetType.SCROLL_DOWN))
        assertEquals(TargetType.SCROLL_DOWN, yt.resolve(GestureKind.CIRCLE_CW, "com.google.android.youtube").target.type)
        assertEquals(GestureMapping.fromJson(yt.toJson()), yt)
        assertEquals(GestureTarget.of(TargetType.FORWARD), GestureTarget.decode("FORWARD"))
    }
}
