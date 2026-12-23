/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import com.skynet.jarvis.gestures.SeqSynth.Move
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.cos
import kotlin.math.sin

class SequencesTest {
    private val F = SeqMath.F

    private fun feat(h: List<P>): FloatArray = SeqMath.capture(h, 0)!!.f

    private fun transform(h: List<P>, dx: Float, dy: Float, scale: Float, rotDeg: Double): List<P> {
        val a = Math.toRadians(rotDeg); val c = cos(a).toFloat(); val s = sin(a).toFloat()
        val cx = h[0].x; val cy = h[0].y
        return h.map {
            val x = (it.x - cx) * scale; val y = (it.y - cy) * scale
            P(cx + dx + x * c - y * s, cy + dy + x * s + y * c, it.z * scale)
        }
    }

    private fun close(a: FloatArray, b: FloatArray, from: Int, to: Int, eps: Float = 1e-4f) {
        for (i in from until to) assertEquals("index $i", a[i], b[i], eps)
    }

    // ───────────── frame features ─────────────

    @Test fun frameFeaturesIgnorePositionAndSize_andRotateOnlyTheRoll() {
        val h = SeqSynth.hand(SeqSynth.ROCK, flipDeg = 25.0)
        val f = feat(h)
        val moved = feat(transform(h, -0.2f, 0.1f, 0.6f, 0.0))
        close(f, moved, 0, SeqMath.SHAPE); close(f, moved, SeqMath.ROLL, F)
        // Rotating in the image keeps the (upright) shape, facing and fingers; only the roll changes.
        val rot = feat(transform(h, 0f, 0f, 1f, 40.0))
        close(f, rot, 0, SeqMath.SHAPE); close(f, rot, SeqMath.FACE, F)
        val dRoll = Math.toDegrees(kotlin.math.atan2(rot[SeqMath.ROLL + 1], rot[SeqMath.ROLL]).toDouble() -
            kotlin.math.atan2(f[SeqMath.ROLL + 1], f[SeqMath.ROLL]).toDouble())
        assertEquals(40.0, dRoll, 0.01)
    }

    @Test fun mirroredHandGivesMirroredFeatures() {
        val h = SeqSynth.hand(SeqSynth.VSIGN, rollDeg = 15.0, flipDeg = 30.0)
        val mirror = feat(h.map { P(1f - it.x, it.y, it.z) })
        val expected = SeqMath.mirrorFrame(feat(h))
        close(expected, mirror, 0, SeqMath.SHAPE); close(expected, mirror, SeqMath.ROLL, F)
    }

    @Test fun turningTheHandOverFlipsFacingButNotPalmSize() {
        val palm = SeqSynth.hand(SeqSynth.OPEN)
        val back = SeqSynth.hand(SeqSynth.OPEN, flipDeg = 180.0)
        val edge = SeqSynth.hand(SeqSynth.OPEN, flipDeg = 90.0)
        assertTrue(SeqMath.facing(palm) > 0.9f)
        assertTrue(SeqMath.facing(back) < -0.9f)
        assertEquals(0f, SeqMath.facing(edge), 0.05f)
        assertEquals(SeqMath.palmSize(palm), SeqMath.palmSize(SeqSynth.hand(SeqSynth.OPEN, flipDeg = 60.0)), 1e-4f)
    }

    @Test fun fingerExtensionTracksCounting() {
        val one = feat(SeqSynth.hand(SeqSynth.POINT)); val three = feat(SeqSynth.hand(SeqSynth.THREE))
        assertTrue(one[SeqMath.EXT + 1] > 1.6f && one[SeqMath.EXT + 3] < 1.2f)
        assertTrue(three[SeqMath.EXT + 3] > 1.6f)
    }

    @Test fun degenerateHandIsRejected() {
        assertNull(SeqMath.capture(List(21) { P(0.5f, 0.5f) }, 0))
        assertNull(SeqMath.capture(null, 0))
    }

    // ───────────── recorder ─────────────

    @Test fun recorderTrimsStillnessAndTimesTheClip() {
        val tk = SeqSynth.recordTake(SeqSynth.pump, 1500)!!
        // The movement is u 0.15 → 0.9 of 1.5 s ≈ 1.1 s; holds before/after are trimmed.
        assertTrue("duration ${tk.durationMs}", tk.durationMs in 750..1350)
        val first = SeqMath.capture(SeqSynth.hand(SeqSynth.OPEN), 0)!!.f
        val fist = SeqMath.capture(SeqSynth.hand(SeqSynth.FIST, thumb = 0f), 0)!!.f
        fun d(n: Int, ref: FloatArray) = SeqMath.frameDist(tk.frames, n * F, 0f, 0f, ref, 0, 0f, 0f, 0f)
        assertTrue(d(0, first) < 0.2f)
        assertTrue(d(SeqMath.FRAMES - 1, first) < 0.25f)
        assertTrue((0 until SeqMath.FRAMES).any { d(it, fist) < 0.15f })
    }

    @Test fun recorderRefusesAStillHand() {
        val rec = SequenceRecorder()
        for ((t, h) in SeqSynth.hold(SeqSynth.still, 0.0, 0, 5_000, noise = 0.003f)) rec.feed(h, t)
        assertEquals(SequenceRecorder.State.FAILED, rec.state)
        assertTrue(rec.failure!!.contains("Hand pose"))
    }

    @Test fun recorderBridgesShortDropoutsButEndsWhenTheHandLeaves() {
        // 130 ms dropout mid-movement: interpolated, clip keeps going.
        val all = SeqSynth.hold(SeqSynth.pump, 0.0, 0, 500) + SeqSynth.frames(SeqSynth.pump, 533, 1500) +
            SeqSynth.hold(SeqSynth.pump, 1.0, 2066, 1200)
        val gappy = all.map { (t, h) -> t to (if (t in 1000L..1130L) null else h) }
        val rec = SequenceRecorder()
        gappy.forEach { (t, h) -> rec.feed(h, t) }
        assertEquals(SequenceRecorder.State.DONE, rec.state)
        assertTrue(rec.take!!.durationMs > 750)
        // Hand gone for good halfway: the clip ends there (shorter).
        val gone = all.map { (t, h) -> t to (if (t > 1300L) null else h) }
        val rec2 = SequenceRecorder()
        gone.forEach { (t, h) -> rec2.feed(h, t) }
        assertEquals(SequenceRecorder.State.DONE, rec2.state)
        assertTrue(rec2.take!!.durationMs < rec.take!!.durationMs)
    }

    @Test fun recorderStopsAtFiveSecondsAndRejectsTwitches() {
        val rec = SequenceRecorder()
        val waving = Move { u, o, n, rnd -> SeqSynth.wave.at((u * 6) % 1.0, o, n, rnd) } // keeps waving for 9 s
        val endless = SeqSynth.hold(waving, 0.0, 0, 300) + SeqSynth.frames(waving, 333, 9_000)
        for ((t, h) in endless) if (rec.feed(h, t) == SequenceRecorder.State.DONE) break
        assertEquals(SequenceRecorder.State.DONE, rec.state)
        assertTrue("dur ${rec.take!!.durationMs}", rec.take!!.durationMs in 4_000..5_100)
        // A 200 ms flick then stillness is too short.
        val twitch = SequenceRecorder()
        val fl = SeqSynth.hold(SeqSynth.pump, 0.0, 0, 400) + SeqSynth.frames(SeqSynth.pump, 433, 260) + SeqSynth.hold(SeqSynth.pump, 1.0, 700, 1000)
        fl.forEach { (t, h) -> twitch.feed(h, t) }
        assertEquals(SequenceRecorder.State.FAILED, twitch.state)
    }

    // ───────────── recognition ─────────────

    /** Everyday filler: a relaxed hand drifting slowly, then a still 🤘 — nothing sequence-like. */
    private fun filler(t0: Long, ms: Long, rnd: Random): List<Pair<Long, List<P>?>> {
        val n = (ms / 33).toInt()
        return (0..n).map { i ->
            val u = i.toFloat() / n
            val r = if (u < 0.5f) SeqSynth.RELAXED else SeqSynth.ROCK
            (t0 + i * 33L) to SeqSynth.hand(r, P(0.45f + 0.05f * u, 0.62f + 0.02f * u), noise = 0.002f, rnd = rnd)
        }
    }

    /** Stream frames into a matcher; returns (gesture id, time) for each fire. */
    private fun stream(lib: CustomLibrary, frames: List<Pair<Long, List<P>?>>, armed: Boolean = true): List<Pair<String, Long>> {
        val m = SequenceMatcher()
        val out = mutableListOf<Pair<String, Long>>()
        frames.forEach { (t, h) -> m.feed(h, t); m.check(t, armed, lib.sequences)?.let { out += it.gesture.id to t } }
        return out
    }

    private fun perform(m: Move, t0: Long, ms: Long, rnd: Random, off: P = P(0.02f, -0.01f)) =
        SeqSynth.frames(m, t0, ms, off, noise = 0.003f, rnd = rnd).let { it + SeqSynth.hold(m, 1.0, it.last().first + 33, 500, off, rnd = rnd) }

    @Test fun subsequenceDtwFindsATemplateInsideALongerStreamAtAnySpeed() {
        val lib = CustomLibrary(listOf(SeqSynth.record("pump", SeqSynth.pump)))
        for (speed in listOf(0.7, 0.85, 1.0, 1.2, 1.4)) {
            val rnd = Random((speed * 100).toLong())
            val pre = filler(0, 2_500, rnd)
            val ms = (1500 / speed).toLong()
            val g = perform(SeqSynth.pump, 2_533, ms, rnd)
            val fires = stream(lib, pre + g)
            assertEquals("speed $speed: $fires", 1, fires.size)
            assertEquals("pump", fires[0].first)
            // Fires once the hand has re-opened: after the fist phase, within half a second of the end.
            val t = fires[0].second - 2_533
            assertTrue("speed $speed fired at $t of $ms", t > ms * 0.6 && t < ms + 500)
        }
    }

    @Test fun pumpWaveAndFlipAreSeparable() {
        val moves = linkedMapOf("pump" to SeqSynth.pump, "wave" to SeqSynth.wave, "flip" to SeqSynth.flip)
        val lib = CustomLibrary(moves.map { (k, m) -> SeqSynth.record(k, m) })
        for ((k, m) in moves) for (speed in listOf(0.75, 1.0, 1.35)) {
            val rnd = Random(k.hashCode().toLong() + (speed * 10).toLong())
            val fires = stream(lib, filler(0, 1_500, rnd) + perform(m, 1_533, (1500 / speed).toLong(), rnd))
            assertEquals("$k ×$speed → $fires", listOf(k), fires.map { it.first })
        }
    }

    @Test fun everyExampleSequenceIsRecognisedAsItself() {
        val moves = linkedMapOf(
            "pump" to SeqSynth.pump, "wave" to SeqSynth.wave, "flip" to SeqSynth.flip,
            "pinchPull" to SeqSynth.pinchPull, "count" to SeqSynth.count, "circle" to SeqSynth.circle,
        )
        val lib = CustomLibrary(moves.map { (k, m) -> SeqSynth.record(k, m) })
        for ((k, m) in moves) {
            val rnd = Random(k.length.toLong())
            val fires = stream(lib, filler(0, 1_500, rnd) + perform(m, 1_533, 1_400, rnd, off = P(-0.04f, 0.03f)))
            assertEquals("$k → $fires", listOf(k), fires.map { it.first })
        }
        // Everyday movement alone never fires.
        assertTrue(stream(lib, filler(0, 6_000, Random(3))).isEmpty())
    }

    @Test fun stillPoseAndPlainSwipeAreFlaggedAtRecordTime() {
        val still = SeqMath.makeTake(SeqSynth.hold(SeqSynth.still, 0.0, 0, 1_000, noise = 0.003f).map { SeqMath.capture(it.second, it.first)!! })!!
        assertTrue(SeqMath.isStillPose(still.frames))
        val swipe = SeqSynth.recordTake(SeqSynth.swipe, 600)!!
        assertTrue(SeqMath.isSwipeLike(swipe.frames))
        val pump = SeqSynth.recordTake(SeqSynth.pump, 1_500)!!
        assertFalse(SeqMath.isStillPose(pump.frames)); assertFalse(SeqMath.isSwipeLike(pump.frames))
        // And a still hand never fires a recorded sequence.
        val lib = CustomLibrary(listOf(SeqSynth.record("pump", SeqSynth.pump)))
        assertTrue(stream(lib, SeqSynth.hold(SeqSynth.pump, 0.0, 0, 4_000, noise = 0.003f)).isEmpty())
    }

    @Test fun thresholdIsCalibratedFromLeaveOneOutAndClamped() {
        assertEquals(SeqMath.SEQ_MIN, SeqMath.threshold(0f, 1), 1e-6f)
        assertEquals(SeqMath.SEQ_MAX, SeqMath.threshold(5f, 1), 1e-6f)
        val mid = SeqMath.threshold(0.1f, 1)
        assertEquals(SeqMath.SEQ_BASE + SeqMath.SEQ_K * 0.1f, mid, 1e-6f)
        assertTrue(SeqMath.threshold(0.1f, 0) < mid && mid < SeqMath.threshold(0.1f, 2))
        val g = SeqSynth.record("pump", SeqSynth.pump)
        val loo = SeqMath.leaveOneOut(g.takes)
        assertEquals(3, loo.size)
        assertEquals(loo.max(), g.spread, 1e-6f)
        assertEquals(Consistency.GOOD, g.consistency)
    }

    @Test fun nearDuplicateSequencesDontFire_marginRequired() {
        // The same movement recorded twice under two names: always ambiguous → never fires.
        val a = SeqSynth.record("a", SeqSynth.pump, seed = 1)
        val b = SeqSynth.record("b", SeqSynth.pump, seed = 2)
        val lib = CustomLibrary(listOf(a, b))
        assertTrue(stream(lib, filler(0, 1_000, Random(1)) + perform(SeqSynth.pump, 1_033, 1_500, Random(2))).isEmpty())
        // …and the recorder's "too similar" check sees it.
        val (other, d) = CustomLibrary(listOf(a)).closestTo(CustomKind.SEQUENCE, b.takes, emptyList(), null)!!
        assertEquals("a", other.id)
        assertTrue(d < maxOf(a.threshold, b.threshold) * 1.2f)
    }

    @Test fun armingOptionIsRespected() {
        val lib = CustomLibrary(listOf(SeqSynth.record("pump", SeqSynth.pump, needsArm = true)))
        val frames = filler(0, 1_000, Random(4)) + perform(SeqSynth.pump, 1_033, 1_500, Random(5))
        assertTrue(stream(lib, frames, armed = false).isEmpty())
        assertEquals(1, stream(lib, frames, armed = true).size)
    }

    @Test fun firingClearsTheBufferAndCoolsDown() {
        val lib = CustomLibrary(listOf(SeqSynth.record("pump", SeqSynth.pump)))
        val m = SequenceMatcher()
        val rnd = Random(8)
        val first = perform(SeqSynth.pump, 0, 1_500, rnd)
        var fired: SeqHit? = null
        for ((t, h) in first) { m.feed(h, t); m.check(t, true, lib.sequences)?.let { fired = it } }
        assertNotNull(fired)
        assertTrue("size ${m.size}", m.size < 15) // cleared on fire, refilled only by the hold after it
        // A second pump right after still works (cooldown is 1.2 s).
        val second = perform(SeqSynth.pump, first.last().first + 400, 1_500, rnd)
        var again = 0
        for ((t, h) in second) { m.feed(h, t); if (m.check(t, true, lib.sequences) != null) again++ }
        assertEquals("fired $again times", 1, again)
    }

    @Test fun handLeavingClearsTheBuffer() {
        val m = SequenceMatcher()
        SeqSynth.hold(SeqSynth.pump, 0.0, 0, 1_000).forEach { (t, h) -> m.feed(h, t) }
        assertTrue(m.size > 10)
        m.feed(null, 1_100); assertTrue(m.size > 10) // brief dropout: kept
        m.feed(null, 1_300); assertEquals(0, m.size)
    }

    @Test fun matchingIsCheap() {
        val moves = listOf(SeqSynth.pump, SeqSynth.wave, SeqSynth.flip, SeqSynth.pinchPull, SeqSynth.count, SeqSynth.circle)
        val lib = CustomLibrary(moves.mapIndexed { i, m -> SeqSynth.record("g$i", m, ms = 2_000) })
        val m = SequenceMatcher(checkMs = 0, cooldownMs = 0)
        val rnd = Random(1)
        val frames = filler(0, 6_000, rnd)
        frames.forEach { (t, h) -> m.feed(h, t) }
        repeat(50) { m.check(frames.last().first + it, true, lib.sequences) } // warm up
        val t0 = System.nanoTime()
        repeat(200) { m.check(frames.last().first + 100 + it, true, lib.sequences) }
        val us = (System.nanoTime() - t0) / 200 / 1000
        println("sequence check: $us µs with 6 sequences × 3 takes and a full 6 s buffer")
        assertTrue("check took $us µs", us < 5_000)
    }

    // ───────────── persistence ─────────────

    @Test fun jsonRoundTripKeepsSequencesAndDurations() {
        val g = SeqSynth.record("pump", SeqSynth.pump).copy(name = "Pump", sensitivity = 2, needsArm = false)
        val back = CustomGestureJson.decode(CustomGestureJson.encode(listOf(g))).single()
        assertEquals(CustomKind.SEQUENCE, back.kind)
        assertEquals(g.durations, back.durations)
        assertFalse(back.needsArm); assertEquals(2, back.sensitivity)
        g.takes.zip(back.takes).forEach { (a, b) -> for (i in a.indices) assertEquals(a[i], b[i], 1e-4f) }
        assertEquals(1, stream(CustomLibrary(listOf(back)), filler(0, 1_000, Random(1)) + perform(SeqSynth.pump, 1_033, 1_500, Random(2))).size)
    }

    @Test fun oldPoseAndMotionJsonStillLoads() {
        // Written by the previous build (v1, no "dur", only POSE / MOTION).
        val pose = (0 until 42).joinToString(",") { "%.3f".format(java.util.Locale.US, (it % 7) * 0.1f - 0.3f) }
        val motion = (0 until 64).joinToString(",") { "%.3f".format(java.util.Locale.US, (it % 5) * 0.1f - 0.2f) }
        val json = """{"v":1,"gestures":[
            {"id":"p","name":"Rock","kind":"POSE","spread":0.05,"sens":1,"arm":true,"created":1,"angles":[-1.57,-1.5,-1.6],"takes":[[$pose],[$pose],[$pose]]},
            {"id":"m","name":"Zed","kind":"MOTION","spread":0.08,"sens":0,"arm":true,"created":2,"angles":[],"takes":[[$motion],[$motion],[$motion]]},
            {"id":"bad","name":"Broken","kind":"SEQUENCE","takes":[[1,2,3]]}
        ]}"""
        val list = CustomGestureJson.decode(json)
        assertEquals(listOf("p", "m"), list.map { it.id })
        assertTrue(list.all { it.durations.isEmpty() })
        val lib = CustomLibrary(list)
        assertTrue(lib.hasPoses && lib.hasMotions && !lib.hasSequences)
        assertEquals(CustomMath.threshold(CustomKind.MOTION, 0.08f, 0), list[1].threshold, 1e-6f)
        // Re-encoding doesn't add sequence-only fields to old gestures.
        assertFalse(CustomGestureJson.encode(list).contains("\"dur\""))
    }

    // ───────────── engine integration ─────────────

    private val OPEN_TO_FIST = Move { u, o, n, rnd ->
        val c = SeqSynth.lerp(SeqSynth.OPEN, SeqSynth.FIST, kotlin.math.min(1.0, kotlin.math.max(0.0, (u - 0.1) / 0.7)).toFloat())
        val k = ((u - 0.1) / 0.7).coerceIn(0.0, 1.0).toFloat()
        SeqSynth.hand(c, P(0.5f + o.x, 0.65f + o.y), thumb = 1 - k, noise = n, rnd = rnd)
    }

    private val POINT_TO_V = Move { u, o, n, rnd ->
        val k = ((u - 0.2) / 0.5).coerceIn(0.0, 1.0).toFloat()
        SeqSynth.hand(SeqSynth.lerp(SeqSynth.POINT, SeqSynth.VSIGN, k), P(0.5f + o.x, 0.65f + o.y), thumb = 0f, noise = n, rnd = rnd)
    }

    private fun engine(lib: CustomLibrary, frames: List<Pair<Long, List<P>?>>, diags: MutableList<GestureDiag>? = null): List<Gesture> {
        val out = mutableListOf<Gesture>()
        val e = GestureEngine(GestureConfig(), onDiag = diags?.let { d -> { g: GestureDiag -> d += g } }, customs = { lib }) { out += it }
        frames.forEach { (t, h) -> e.onFrame(h, t) }
        return out
    }

    @Test fun sequenceEndingInAFistDoesNotAlsoExitGestureMode() {
        val lib = CustomLibrary(listOf(SeqSynth.record("grab", OPEN_TO_FIST, ms = 1_000)))
        val rnd = Random(3)
        val frames = SeqSynth.frames(OPEN_TO_FIST, 0, 1_000, noise = 0.002f, rnd = rnd) +
            SeqSynth.hold(OPEN_TO_FIST, 1.0, 1_033, 2_500, rnd = rnd)
        val out = engine(lib, frames)
        assertTrue("$out", out.contains(Gesture.Custom("grab", "grab", motion = true)))
        assertFalse("$out", out.contains(Gesture.Exit))
        // Without the recording, the same fist hold exits as before.
        assertTrue(engine(CustomLibrary.EMPTY, frames).contains(Gesture.Exit))
    }

    @Test fun builtInThatStartsASequenceIsDeferredAndDroppedWhenTheSequenceFires() {
        val lib = CustomLibrary(listOf(SeqSynth.record("onetwo", POINT_TO_V, ms = 1_600)))
        val rnd = Random(4)
        val arm = SeqSynth.hold(SeqSynth.pump, 0.0, 0, 600, rnd = rnd) // open palm → Armed
        // Point held ~0.6 s (☝ would fire at 450 ms), then on to V.
        val seq = SeqSynth.frames(POINT_TO_V, 633, 1_600, noise = 0.002f, rnd = rnd) + SeqSynth.hold(POINT_TO_V, 1.0, 2_266, 800, rnd = rnd)
        val out = engine(lib, arm + seq)
        assertEquals("$out", listOf(Gesture.Armed, Gesture.Custom("onetwo", "onetwo", motion = true)), out)
    }

    @Test fun deferredBuiltInStillFiresWhenNoSequenceFollows() {
        val lib = CustomLibrary(listOf(SeqSynth.record("onetwo", POINT_TO_V, ms = 1_600)))
        val rnd = Random(5)
        val arm = SeqSynth.hold(SeqSynth.pump, 0.0, 0, 600, rnd = rnd)
        val point = SeqSynth.hold(POINT_TO_V, 0.0, 633, 1_800, rnd = rnd)
        val out = mutableListOf<Pair<Long, Gesture>>()
        val e = GestureEngine(GestureConfig(), customs = { lib }) { g -> out += 0L to g }
        var pointAt = -1L
        (arm + point).forEach { (t, h) -> val before = out.size; e.onFrame(h, t); if (out.size > before && out.last().second == Gesture.Point) pointAt = t }
        assertEquals(listOf(Gesture.Armed, Gesture.Point), out.map { it.second })
        // ☝ normally fires 450 ms into the hold (≈ 1083 ms); deferred by at most 600 ms.
        assertTrue("point at $pointAt", pointAt in 1_083L..1_083L + 650)
    }

    @Test fun noSequencesMeansNoMatcherWork() {
        val diags = mutableListOf<GestureDiag>()
        engine(CustomLibrary.EMPTY, SeqSynth.hold(SeqSynth.pump, 0.0, 0, 1_000), diags)
        assertTrue(diags.all { it.sequence == null })
        val diags2 = mutableListOf<GestureDiag>()
        engine(CustomLibrary(listOf(SeqSynth.record("pump", SeqSynth.pump))), SeqSynth.hold(SeqSynth.pump, 0.0, 0, 1_000), diags2)
        assertTrue(diags2.last().sequence!!.bufferFrames > 5)
    }

    @Test fun pumpFiresThroughTheEngineWithItsName() {
        val lib = CustomLibrary(listOf(SeqSynth.record("pump", SeqSynth.pump)))
        val out = engine(lib, filler(0, 1_000, Random(9)) + perform(SeqSynth.pump, 1_033, 1_500, Random(10)))
        assertTrue("$out", out.contains(Gesture.Custom("pump", "pump", motion = true)))
        assertEquals("pump", (out.first { it is Gesture.Custom } as Gesture.Custom).displayName)
    }
}
