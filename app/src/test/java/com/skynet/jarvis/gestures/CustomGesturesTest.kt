/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class CustomGesturesTest {

    // ───────────── synthetic hands ─────────────

    /** Same construction as GestureEngineTest: [ratios] per finger (2.0 straight, 1.05 curled). */
    private fun hand(
        ratios: List<Float>,
        rollDeg: Double = 0.0,
        wrist: P = P(0.5f, 0.7f),
        palm: Float = 0.2f,
        thumbOut: Boolean = true,
        noise: Float = 0f,
        rnd: Random = Random(1),
    ): List<P> {
        val base = Math.toRadians(-90.0 + rollDeg)
        fun at(angle: Double, dist: Float) =
            P(wrist.x + (cos(angle) * dist).toFloat(), wrist.y + (sin(angle) * dist).toFloat())
        val pts = MutableList(21) { wrist }
        val spreads = listOf(-0.30, -0.10, 0.10, 0.30)
        val mcps = listOf(5, 9, 13, 17)
        val mcpDist = listOf(0.95f, 1.0f, 0.95f, 0.85f).map { it * palm }
        for (i in 0..3) {
            val a = base + spreads[i]
            val m = mcpDist[i]
            val r = ratios[i]
            pts[mcps[i]] = at(a, m)
            pts[mcps[i] + 1] = at(a, m * (1 + (r - 1) * 0.4f))
            pts[mcps[i] + 2] = at(a, m * (1 + (r - 1) * 0.7f))
            pts[mcps[i] + 3] = at(a, m * r)
        }
        val ta = if (thumbOut) base - 1.0 else base - 0.35
        val tipDist = if (thumbOut) 1.0f else 0.8f
        pts[1] = at(ta, 0.3f * palm)
        pts[2] = at(ta, 0.55f * palm)
        pts[3] = at(ta, 0.75f * palm)
        pts[4] = at(ta, tipDist * palm)
        if (noise > 0f) for (i in pts.indices) {
            pts[i] = P(pts[i].x + rnd.nextGaussian().toFloat() * noise, pts[i].y + rnd.nextGaussian().toFloat() * noise)
        }
        return pts
    }

    private val ROCK = listOf(2.0f, 1.05f, 1.05f, 2.0f)   // 🤘 index + pinky (built-ins read it as OTHER)
    private val OPEN = listOf(2.0f, 2.0f, 2.0f, 2.0f)
    private val VSIGN = listOf(2.0f, 2.0f, 1.05f, 1.05f)
    private val THREE = listOf(2.0f, 2.0f, 2.0f, 1.05f)    // index + middle + ring

    private fun mirrorImage(h: List<P>) = h.map { P(1f - it.x, it.y, it.z) }

    private fun transform(h: List<P>, dx: Float, dy: Float, scale: Float, rotDeg: Double): List<P> {
        val a = Math.toRadians(rotDeg); val c = cos(a).toFloat(); val s = sin(a).toFloat()
        val cx = h[0].x; val cy = h[0].y
        return h.map {
            val x = (it.x - cx) * scale; val y = (it.y - cy) * scale
            P(cx + dx + x * c - y * s, cy + dy + x * s + y * c)
        }
    }

    private fun assertArrayClose(a: FloatArray, b: FloatArray, eps: Float = 1e-4f) {
        assertEquals(a.size, b.size)
        for (i in a.indices) assertEquals("index $i", a[i], b[i], eps)
    }

    /** Record a pose gesture the way the recorder does: 3 takes, each the mean of several noisy frames. */
    private fun recordPose(ratios: List<Float>, id: String = "rock", seed: Long = 7, needsArm: Boolean = true, thumbOut: Boolean = true): CustomGesture {
        val rnd = Random(seed)
        val takes = mutableListOf<FloatArray>()
        val angles = mutableListOf<Float>()
        repeat(3) { take ->
            val frames = (0 until 12).map {
                hand(ratios, rollDeg = take * 6.0 - 6.0, wrist = P(0.45f + take * 0.05f, 0.65f), noise = 0.004f, rnd = rnd, thumbOut = thumbOut)
            }
            takes += CustomMath.average(frames.map { CustomMath.normalizePose(it)!! })
            angles += CustomMath.circularMean(frames.map(CustomMath::poseAngle))
        }
        return CustomGesture(id, id, CustomKind.POSE, takes, angles, CustomMath.spread(CustomKind.POSE, takes), needsArm = needsArm)
    }

    // ───────────── normalization ─────────────

    @Test fun poseNormalizationIgnoresPositionSizeAndRoll() {
        val h = hand(ROCK)
        val n = CustomMath.normalizePose(h)!!
        val moved = transform(h, dx = -0.2f, dy = 0.1f, scale = 0.6f, rotDeg = 37.0)
        assertArrayClose(n, CustomMath.normalizePose(moved)!!)
        // Wrist at the origin, middle knuckle straight up at distance 1.
        assertEquals(0f, n[0], 1e-6f); assertEquals(0f, n[1], 1e-6f)
        assertEquals(0f, n[18], 1e-5f); assertEquals(-1f, n[19], 1e-5f)
    }

    @Test fun mirroredHandNormalizesToMirroredTemplate() {
        val h = hand(ROCK, rollDeg = 15.0)
        val n = CustomMath.normalizePose(h)!!
        val m = CustomMath.normalizePose(mirrorImage(h))!!
        assertArrayClose(CustomMath.mirrorPose(n), m)
        assertEquals(CustomMath.mirrorAngle(CustomMath.poseAngle(h)), CustomMath.poseAngle(mirrorImage(h)), 1e-4f)
    }

    @Test fun degenerateHandIsRejected() {
        assertNull(CustomMath.normalizePose(List(21) { P(0.5f, 0.5f) }))
        assertNull(CustomMath.normalizePose(List(5) { P(0.1f * it, 0.5f) }))
    }

    // ───────────── pose matching ─────────────

    @Test fun recordedPoseMatchesItselfAnywhereButNotOtherPoses() {
        val rock = recordPose(ROCK)
        assertEquals(Consistency.GOOD, rock.consistency)
        val lib = CustomLibrary(listOf(rock))
        val rnd = Random(99)
        val live = transform(hand(ROCK, noise = 0.004f, rnd = rnd), 0.1f, -0.1f, 1.4f, 25.0)
        val m = lib.matchPose(live)!!
        assertTrue("distance ${m.distance} vs ${m.threshold}", m.matches)

        for (other in listOf(OPEN, VSIGN, THREE, listOf(1.05f, 1.05f, 1.05f, 1.05f))) {
            val o = lib.matchPose(hand(other, noise = 0.004f, rnd = rnd))
            assertTrue("$other should not match (${o?.distance} vs ${o?.threshold})", o == null || !o.matches)
        }
    }

    @Test fun otherHandMatchesThroughMirroredTemplate() {
        val lib = CustomLibrary(listOf(recordPose(ROCK)))
        val left = mirrorImage(hand(ROCK, noise = 0.004f, rnd = Random(5)))
        assertTrue(lib.matchPose(left)!!.matches)
    }

    @Test fun upsideDownPoseDoesNotMatch() {
        val lib = CustomLibrary(listOf(recordPose(ROCK)))
        val flipped = hand(ROCK, rollDeg = 180.0)
        val m = lib.matchPose(flipped)
        assertTrue(m == null || !m.matches)
    }

    @Test fun picksTheCloserOfTwoGestures() {
        val lib = CustomLibrary(listOf(recordPose(ROCK, "rock"), recordPose(THREE, "three", seed = 3)))
        assertEquals("three", lib.matchPose(hand(THREE))!!.gesture.id)
        assertEquals("rock", lib.matchPose(hand(ROCK))!!.gesture.id)
    }

    // ───────────── calibration ─────────────

    @Test fun thresholdIsCalibratedFromSpreadAndClamped() {
        val same = List(3) { CustomMath.normalizePose(hand(ROCK))!! }
        assertEquals(0f, CustomMath.spread(CustomKind.POSE, same), 1e-6f)
        assertEquals(CustomMath.POSE_MIN, CustomMath.threshold(CustomKind.POSE, 0f), 1e-6f)
        assertEquals(CustomMath.POSE_MAX, CustomMath.threshold(CustomKind.POSE, 1f), 1e-6f)
        val mid = CustomMath.threshold(CustomKind.POSE, 0.06f)
        assertEquals(CustomMath.POSE_BASE + CustomMath.POSE_K * 0.06f, mid, 1e-6f)
        assertTrue(CustomMath.threshold(CustomKind.POSE, 0.06f, 0) < mid)
        assertTrue(CustomMath.threshold(CustomKind.POSE, 0.06f, 2) > mid)
        assertEquals(CustomMath.MOTION_MIN, CustomMath.threshold(CustomKind.MOTION, 0f), 1e-6f)

        // Inconsistent takes (rock, rock, open palm) are flagged.
        val mixed = listOf(CustomMath.normalizePose(hand(ROCK))!!, CustomMath.normalizePose(hand(ROCK))!!, CustomMath.normalizePose(hand(OPEN))!!)
        assertEquals(Consistency.POOR, CustomMath.consistency(CustomKind.POSE, CustomMath.spread(CustomKind.POSE, mixed)))
    }

    @Test fun closestToFlagsNearDuplicates() {
        val rock = recordPose(ROCK)
        val lib = CustomLibrary(listOf(rock))
        val again = recordPose(ROCK, "rock2", seed = 11)
        val (g, d) = lib.closestTo(CustomKind.POSE, again.takes, again.angles, excludeId = null)!!
        assertEquals("rock", g.id)
        assertTrue(d < rock.threshold)
        assertNull(lib.closestTo(CustomKind.POSE, again.takes, again.angles, excludeId = "rock"))
    }

    // ───────────── motions ─────────────

    private fun circle(cx: Float = 0.5f, cy: Float = 0.5f, r: Float = 0.12f, n: Int = 30, clockwise: Boolean = true, startDeg: Double = -90.0, noise: Float = 0f, rnd: Random = Random(2)) =
        (0..n).map { i ->
            val a = Math.toRadians(startDeg) + (if (clockwise) 1 else -1) * 2 * PI * i / n
            P(cx + r * cos(a).toFloat() + rnd.nextGaussian().toFloat() * noise, cy + r * sin(a).toFloat() + rnd.nextGaussian().toFloat() * noise)
        }

    private fun zigzag(x: Float = 0.4f, y: Float = 0.4f, s: Float = 0.2f, noise: Float = 0f, rnd: Random = Random(3)): List<P> {
        val corners = listOf(P(x, y), P(x + s, y), P(x, y + s), P(x + s, y + s))
        val out = mutableListOf<P>()
        for (k in 0 until 3) for (i in 0 until 10) {
            val a = corners[k]; val b = corners[k + 1]; val t = i / 10f
            out += P(a.x + (b.x - a.x) * t + rnd.nextGaussian().toFloat() * noise, a.y + (b.y - a.y) * t + rnd.nextGaussian().toFloat() * noise)
        }
        out += corners.last()
        return out
    }

    private fun check(x: Float = 0.4f, y: Float = 0.5f, s: Float = 0.15f) =
        (0..8).map { P(x + s * 0.4f * it / 8, y + s * 0.4f * it / 8) } + (1..16).map { P(x + s * 0.4f + s * it / 16, y + s * 0.4f - s * 1.2f * it / 16) }

    @Test fun resampleSpacesPointsEvenly() {
        val r = CustomMath.resample(listOf(P(0f, 0f), P(1f, 0f), P(1f, 1f)), 21)
        assertEquals(21, r.size)
        for (i in 1 until r.size) assertEquals(0.1f, CustomMath.dist(r[i - 1], r[i]), 1e-4f)
        assertEquals(1f, r.last().x, 1e-4f); assertEquals(1f, r.last().y, 1e-4f)
    }

    @Test fun strokeNormalizationIgnoresPositionAndSize() {
        val a = CustomMath.normalizeStroke(circle(0.3f, 0.3f, 0.1f))!!
        val b = CustomMath.normalizeStroke(circle(0.6f, 0.7f, 0.2f))!!
        assertArrayClose(a, b, 1e-3f)
        assertNull(CustomMath.normalizeStroke(listOf(P(0.5f, 0.5f), P(0.5f, 0.5f))))
    }

    @Test fun dtwSeparatesShapes() {
        val c1 = CustomMath.normalizeStroke(circle(noise = 0.004f, rnd = Random(1)))!!
        val c2 = CustomMath.normalizeStroke(circle(0.4f, 0.6f, 0.18f, n = 45, noise = 0.004f, rnd = Random(2)))!!
        val z = CustomMath.normalizeStroke(zigzag())!!
        val ccw = CustomMath.normalizeStroke(circle(clockwise = false))!!
        val same = CustomMath.dtw(c1, c2)
        assertTrue("circle vs circle $same", same < CustomMath.MOTION_MIN)
        assertTrue("circle vs Z", CustomMath.dtw(c1, z) > CustomMath.MOTION_MAX)
        assertTrue("clockwise vs anticlockwise", CustomMath.dtw(c1, ccw) > CustomMath.MOTION_MAX)
        assertEquals(0f, CustomMath.dtw(c1, c1), 1e-6f)
    }

    private fun recordMotion(id: String, paths: List<List<P>>): CustomGesture {
        val takes = paths.map { CustomMath.normalizeStroke(it)!! }
        return CustomGesture(id, id, CustomKind.MOTION, takes, spread = CustomMath.spread(CustomKind.MOTION, takes))
    }

    @Test fun motionLibraryPicksTheRightShape() {
        val lib = CustomLibrary(listOf(
            recordMotion("circle", (1..3).map { circle(noise = 0.003f, rnd = Random(it.toLong())) }),
            recordMotion("z", (1..3).map { zigzag(noise = 0.003f, rnd = Random(10L + it)) }),
            recordMotion("check", listOf(check(), check(0.3f, 0.6f, 0.2f), check(0.5f, 0.4f, 0.12f))),
        ))
        fun best(path: List<P>) = lib.matchMotion(Stroke(path, 900))!!
        assertEquals("circle", best(circle(0.6f, 0.4f, 0.15f, noise = 0.004f, rnd = Random(50))).gesture.id)
        assertTrue(best(circle(0.6f, 0.4f, 0.15f)).matches)
        assertEquals("z", best(zigzag(0.3f, 0.3f, 0.25f, noise = 0.004f, rnd = Random(51))).gesture.id)
        assertTrue(best(zigzag(0.3f, 0.3f, 0.25f)).matches)
        assertEquals("check", best(check(0.45f, 0.55f, 0.18f)).gesture.id)
        // A straight line is none of them.
        val line = (0..20).map { P(0.3f + 0.02f * it, 0.5f) }
        assertFalse(best(line).matches)
        // Too short / too quick to be a drawn shape.
        assertNull(lib.matchMotion(Stroke(circle(), 100)))
    }

    @Test fun strokeTrackerCutsStrokesAtStillness() {
        val st = StrokeTracker()
        var t = 0L
        val out = mutableListOf<Stroke>()
        fun feed(p: P?) { st.feed(t, p)?.let { out += it }; t += 33 }
        repeat(10) { feed(P(0.5f, 0.38f)) }           // still
        circle(n = 30).forEach { feed(it) }           // ~1 s circle starting at the top
        repeat(12) { feed(P(0.5f, 0.38f)) }           // still again
        assertEquals(1, out.size)
        val s = out[0]
        assertTrue("duration ${s.durationMs}", s.durationMs in 800..1200)
        assertTrue(s.drawable)
        assertTrue(s.straightness < 0.2f)
        // Hand disappearing mid-stroke also ends it.
        repeat(12) { feed(P(0.2f, 0.5f)) } // (the jump here is its own tiny stroke)
        out.clear()
        (0..10).forEach { feed(P(0.2f + 0.04f * it, 0.5f)) }
        feed(null)
        assertEquals(1, out.size)
        assertTrue(out[0].straightness > 0.95f)
    }

    // ───────────── engine integration ─────────────

    private fun run(lib: CustomLibrary, frames: List<Pair<Long, List<P>?>>, cfg: GestureConfig = GestureConfig()): List<Gesture> {
        val out = mutableListOf<Gesture>()
        val e = GestureEngine(cfg, customs = { lib }) { out += it }
        frames.forEach { (t, h) -> e.onFrame(h, t) }
        return out
    }

    private fun frames(from: Long, to: Long, h: (Long) -> List<P>) = (from..to step 33).map { it to h(it) }

    @Test fun customPoseFiresOnceAfterHold() {
        val lib = CustomLibrary(listOf(recordPose(ROCK, needsArm = false)))
        val rnd = Random(4)
        val out = run(lib, frames(0, 1500) { hand(ROCK, noise = 0.003f, rnd = rnd) })
        assertEquals(listOf<Gesture>(Gesture.Custom("rock", "rock", motion = false)), out)
        // Too short a hold: nothing.
        assertTrue(run(lib, frames(0, 300) { hand(ROCK) }).isEmpty())
    }

    @Test fun customPoseNeedingArmWaitsForArming() {
        val lib = CustomLibrary(listOf(recordPose(ROCK, needsArm = true)))
        assertTrue(run(lib, frames(0, 1500) { hand(ROCK) }).isEmpty())
        val out = run(lib, frames(0, 500) { hand(OPEN) } + frames(533, 1500) { hand(ROCK) })
        assertEquals(listOf(Gesture.Armed, Gesture.Custom("rock", "rock", false)), out)
    }

    @Test fun builtInPosesKeepPriority() {
        // Even a recorded V sign doesn't replace the built-in one (and open palm still arms).
        val lib = CustomLibrary(listOf(recordPose(VSIGN, "v", needsArm = false), recordPose(OPEN, "palm", needsArm = false)))
        val out = run(lib, frames(0, 500) { hand(OPEN) } + frames(533, 1300) { hand(VSIGN) })
        assertEquals(listOf(Gesture.Armed, Gesture.Victory), out)
    }

    @Test fun emptyLibraryChangesNothing() {
        val move = (1..5).map { i -> (600L + i * 30) to hand(OPEN, wrist = P(0.5f - 0.06f * i, 0.7f)) }
        val out = run(CustomLibrary.EMPTY, frames(0, 500) { hand(OPEN) } + move)
        assertEquals(listOf(Gesture.Armed, Gesture.Swipe(Dir.RIGHT)), out)
    }

    /** Open palm whose index fingertip traces [path] (wrist follows, offset). */
    private fun palmAt(tip: P): List<P> {
        val h0 = hand(OPEN)
        val dx = tip.x - h0[8].x; val dy = tip.y - h0[8].y
        return h0.map { P(it.x + dx, it.y + dy) }
    }

    @Test fun drawnCircleBeatsSwipe() {
        val lib = CustomLibrary(listOf(recordMotion("circle", (1..3).map { circle(r = 0.15f, noise = 0.003f, rnd = Random(it.toLong())) })))
        val start = circle(r = 0.15f).first()
        var t = 0L
        val f = mutableListOf<Pair<Long, List<P>?>>()
        repeat(17) { f += t to palmAt(start); t += 33 }                         // arm (still palm)
        repeat(6) { f += t to palmAt(start); t += 33 }                          // past the arm guard
        circle(r = 0.15f, n = 30).forEach { f += t to palmAt(it); t += 33 }     // draw
        repeat(12) { f += t to palmAt(circle(r = 0.15f).last()); t += 33 }      // hold still
        val out = run(lib, f)
        assertEquals(listOf(Gesture.Armed, Gesture.Custom("circle", "circle", motion = true)), out)
    }

    @Test fun swipeStillWorksWithRecordedMotions() {
        val lib = CustomLibrary(listOf(recordMotion("circle", (1..3).map { circle(r = 0.15f) })))
        val move = (1..6).map { i -> (700L + i * 30) to hand(OPEN, wrist = P(0.5f - 0.06f * i, 0.7f)) }
        val after = frames(900, 1400) { hand(OPEN, wrist = P(0.14f, 0.7f)) }
        val out = run(lib, frames(0, 660) { hand(OPEN) } + move + after)
        assertEquals(listOf(Gesture.Armed, Gesture.Swipe(Dir.RIGHT)), out)
    }

    // ───────────── persistence ─────────────

    @Test fun jsonRoundTrip() {
        val rock = recordPose(ROCK).copy(name = "Rock “on”", sensitivity = 2, needsArm = false, createdAt = 42)
        val circ = recordMotion("circle", (1..3).map { circle() })
        val back = CustomGestureJson.decode(CustomGestureJson.encode(listOf(rock, circ)))
        assertEquals(2, back.size)
        val r = back[0]
        assertEquals(rock.id, r.id); assertEquals(rock.name, r.name); assertEquals(CustomKind.POSE, r.kind)
        assertEquals(2, r.sensitivity); assertFalse(r.needsArm); assertEquals(42L, r.createdAt)
        assertEquals(rock.spread, r.spread, 1e-4f)
        rock.takes.zip(r.takes).forEach { (a, b) -> assertArrayClose(a, b, 1e-4f) }
        assertEquals(CustomKind.MOTION, back[1].kind)
        // Recognition survives the round trip.
        assertTrue(CustomLibrary(back).matchPose(hand(ROCK))!!.matches)
        assertTrue(CustomGestureJson.decode("garbage").isEmpty())
        assertTrue(CustomGestureJson.decode("""{"gestures":[{"id":"x","kind":"POSE","takes":[[1,2]]}]}""").isEmpty())
    }

    @Test fun customMappingsResolveAndPersist() {
        val yt = "com.google.android.youtube"
        val m = GestureMapping()
            .withCustom(null, "rock", GestureTarget.of(TargetType.MEDIA_PLAY_PAUSE))
            .withCustom(yt, "rock", GestureTarget.command("open YouTube Music"))
            .with(null, GestureKind.PINCH, GestureTarget.of(TargetType.HOME))
        assertEquals(Resolved(GestureTarget.command("open YouTube Music"), MapScope.APP), m.resolveCustom("rock", yt))
        assertEquals(MapScope.GLOBAL, m.resolveCustom("rock", "other").scope)
        assertEquals(Resolved(GestureTarget.NONE, MapScope.DEFAULT), m.resolveCustom("nope", yt))
        assertTrue(yt in m.appScopes)
        val back = GestureMapping.fromJson(m.toJson())
        assertEquals(m, back)
        assertEquals(setOf("open YouTube Music"), back.commands())
        val gone = back.withoutCustom("rock")
        assertEquals(MapScope.DEFAULT, gone.resolveCustom("rock", yt).scope)
        assertTrue(gone.customApps.isEmpty())
        assertEquals(TargetType.HOME, gone.resolve(GestureKind.PINCH, yt).target.type)
        assertNotNull(GestureMapping().resetScope(yt))
    }
}
