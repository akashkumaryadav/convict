/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * "Sequence" gestures: a short clip of the whole hand over time (open → fist → open, a wave,
 * flipping the hand over, counting 1-2-3 …). Pure Kotlin, no Android.
 *
 * Every frame becomes [SeqMath.F] floats:
 *   [0, 42)  hand shape — 21 landmarks, wrist-relative, scaled by palm size, rotated upright (like poses)
 *   [42, 44) global movement — palm-centre displacement in palm sizes (stored: from the clip start;
 *            compiled templates and the live buffer: from the LAST frame, because live matching is
 *            anchored at "now" and the start is unknown)
 *   [44, 46) roll — cos/sin of the image-plane direction wrist → middle knuckle
 *   [46]     facing — z of the palm normal (wrist, index knuckle, pinky knuckle): +1 / −1 = palm or
 *            back towards the camera, ~0 = edge-on. Turning the hand over flips its sign.
 *   [47, 52) finger extension — thumb…pinky tip distance from the wrist in palm sizes (~1.9 straight,
 *            ~1.0 curled), so one finger going up or down (counting 1-2-3) isn't lost in the shape RMS.
 */
object SeqMath {
    const val SHAPE = 42
    const val POS = 42
    const val ROLL = 44
    const val FACE = 46
    const val EXT = 47
    const val F = 52
    private val TIPS = intArrayOf(4, 8, 12, 16, 20)
    /** Frames per stored take / template (resampled uniformly in time). */
    const val FRAMES = 28
    const val TAKE_FLOATS = FRAMES * F

    // Frame distance weights. Shape RMS is in palm sizes (open vs fist ≈ 0.5); movement in palm sizes
    // (a wave swings ±1–1.5); roll is a chord (30° ≈ 0.52); facing spans 2 for a full flip.
    const val W_SHAPE = 1.0f
    const val W_POS = 0.45f
    const val W_ROLL = 0.35f
    const val W_FACE = 0.6f
    const val W_EXT = 0.5f

    /** Live buffer rate: one frame per this many ms (≈ 15 fps); compiled templates use the same rate. */
    const val LIVE_DT = 66L
    /** Sakoe–Chiba half-width as a fraction of the expected live length (covers ≈ 0.7×–1.45× speed). */
    const val BAND = 0.45f
    /** Live window searched for the clip's start, as a multiple of the recorded duration. */
    const val WINDOW = 1.5f

    // Threshold = clamp(BASE + K × leave-one-out spread) × sensitivity.
    const val SEQ_BASE = 0.10f
    const val SEQ_K = 1.3f
    const val SEQ_MIN = 0.16f
    const val SEQ_MAX = 0.34f
    /**
     * The runner-up's score (distance / its own threshold) must be at least (1 + MARGIN) × the best
     * one's — two recordings that both match well are ambiguous, whichever is a hair closer.
     */
    const val MARGIN = 0.6f
    /** A built-in gesture is deferred while some sequence's partial match is under this × its threshold. */
    const val PLAUSIBLE = 1.5f

    /** Clips whose frames all stay within this of the first one are a still pose, not a sequence. */
    const val STILL_CLIP = 0.30f

    private fun d3(a: P, b: P): Float {
        val dx = a.x - b.x; val dy = a.y - b.y; val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /** Palm size in 3D (MediaPipe z ≈ x scale): stays put when the hand tilts or turns over. */
    fun palmSize(h: List<P>): Float = (d3(h[0], h[5]) + d3(h[0], h[9]) + d3(h[0], h[17])) / 3f

    /**
     * One frame's features into [out] at [off] (movement slots get the RAW palm centre in image
     * coords). [meta] receives centre x, centre y, palm size. False for a missing/degenerate hand.
     * Allocation-free.
     */
    fun frame(h: List<P>?, out: FloatArray, off: Int, meta: FloatArray): Boolean {
        if (h == null || h.size < 21) return false
        val palm = palmSize(h)
        if (palm < 1e-4f) return false
        val wx = h[0].x; val wy = h[0].y
        val vx = h[9].x - wx; val vy = h[9].y - wy
        val angle = if (vx * vx + vy * vy < 1e-10f) (-PI / 2).toFloat() else atan2(vy, vx)
        val theta = (-PI / 2).toFloat() - angle
        val c = cos(theta) / palm; val s = sin(theta) / palm
        for (i in 0 until 21) {
            val x = h[i].x - wx; val y = h[i].y - wy
            out[off + 2 * i] = x * c - y * s
            out[off + 2 * i + 1] = x * s + y * c
        }
        val cx = (h[0].x + h[5].x + h[9].x + h[17].x) / 4f
        val cy = (h[0].y + h[5].y + h[9].y + h[17].y) / 4f
        out[off + POS] = cx; out[off + POS + 1] = cy
        out[off + ROLL] = cos(angle); out[off + ROLL + 1] = sin(angle)
        out[off + FACE] = facing(h)
        for (f in 0 until 5) {
            val x = out[off + 2 * TIPS[f]]; val y = out[off + 2 * TIPS[f] + 1]
            out[off + EXT + f] = sqrt(x * x + y * y)
        }
        meta[0] = cx; meta[1] = cy; meta[2] = palm
        return true
    }

    /** z of the unit palm normal (wrist, index knuckle, pinky knuckle). */
    fun facing(h: List<P>): Float {
        val ax = h[5].x - h[0].x; val ay = h[5].y - h[0].y; val az = h[5].z - h[0].z
        val bx = h[17].x - h[0].x; val by = h[17].y - h[0].y; val bz = h[17].z - h[0].z
        val nx = ay * bz - az * by; val ny = az * bx - ax * bz; val nz = ax * by - ay * bx
        val n = sqrt(nx * nx + ny * ny + nz * nz)
        return if (n < 1e-9f) 0f else nz / n
    }

    /** Frame [f] as made by the other hand / seen in a mirror (x flipped, roll mirrored, facing flipped). */
    fun mirrorFrame(f: FloatArray): FloatArray = f.copyOf().also { m ->
        for (i in 0 until 21) m[2 * i] = -f[2 * i]
        m[POS] = -f[POS]
        m[ROLL] = -f[ROLL]
        m[FACE] = -f[FACE]
    }

    /**
     * Weighted distance between frame a (at [ao]) and frame b (at [bo]); movement is taken from
     * ([ax],[ay]) and ([bx],[by]) so callers can supply re-anchored positions. Hot path.
     */
    fun frameDist(a: FloatArray, ao: Int, ax: Float, ay: Float, b: FloatArray, bo: Int, bx: Float, by: Float, wPos: Float = W_POS): Float {
        var s = 0f
        var i = 0
        while (i < SHAPE) { val d = a[ao + i] - b[bo + i]; s += d * d; i++ }
        val dx = ax - bx; val dy = ay - by
        val rc = a[ao + ROLL] - b[bo + ROLL]; val rs = a[ao + ROLL + 1] - b[bo + ROLL + 1]
        var e = 0f
        i = 0
        while (i < 5) { val d = a[ao + EXT + i] - b[bo + EXT + i]; e += d * d; i++ }
        return W_SHAPE * sqrt(s / 21f) + wPos * sqrt(dx * dx + dy * dy) +
            W_ROLL * sqrt(rc * rc + rs * rs) + W_FACE * abs(a[ao + FACE] - b[bo + FACE]) + W_EXT * sqrt(e)
    }

    /** One captured frame for the recorder (features with raw centre, plus centre/palm). */
    class Frame(val t: Long, val f: FloatArray, val cx: Float, val cy: Float, val palm: Float)

    fun capture(h: List<P>?, t: Long): Frame? {
        val f = FloatArray(F); val meta = FloatArray(3)
        return if (frame(h, f, 0, meta)) Frame(t, f, meta[0], meta[1], meta[2]) else null
    }

    /** Distance between two captured frames, movement measured in [b]'s palm sizes. */
    fun dist(a: Frame, b: Frame): Float =
        frameDist(a.f, 0, (a.cx - b.cx) / b.palm, (a.cy - b.cy) / b.palm, b.f, 0, 0f, 0f)

    /** A recorded take: [FRAMES] × [F] floats (movement from the clip start) + how long it took. */
    class Take(val frames: FloatArray, val durationMs: Long)

    /** Resample a trimmed clip uniformly in time to [FRAMES] frames; movement from the start, in mean palm sizes. */
    fun makeTake(clip: List<Frame>): Take? {
        if (clip.size < 2) return null
        val t0 = clip.first().t
        val dur = clip.last().t - t0
        if (dur <= 0) return null
        val palm = clip.sumOf { it.palm.toDouble() }.toFloat() / clip.size
        val out = FloatArray(TAKE_FLOATS)
        var seg = 0
        for (n in 0 until FRAMES) {
            val tt = t0 + dur * n / (FRAMES - 1).toDouble()
            while (seg < clip.size - 2 && clip[seg + 1].t < tt) seg++
            val a = clip[seg]; val b = clip[seg + 1]
            val span = (b.t - a.t).toDouble()
            val u = if (span <= 0) 0f else ((tt - a.t) / span).toFloat().coerceIn(0f, 1f)
            val o = n * F
            for (i in 0 until F) out[o + i] = a.f[i] + (b.f[i] - a.f[i]) * u
            out[o + POS] = ((a.cx + (b.cx - a.cx) * u) - clip[0].cx) / palm
            out[o + POS + 1] = ((a.cy + (b.cy - a.cy) * u) - clip[0].cy) / palm
            val rc = out[o + ROLL]; val rs = out[o + ROLL + 1]
            val rl = sqrt(rc * rc + rs * rs)
            if (rl > 1e-4f) { out[o + ROLL] = rc / rl; out[o + ROLL + 1] = rs / rl }
        }
        return Take(out, dur)
    }

    /** Stored take (any frame count) → matcher form: movement re-anchored to the LAST frame. */
    fun endAnchored(take: FloatArray): FloatArray {
        val out = take.copyOf()
        val frames = take.size / F
        val lx = take[(frames - 1) * F + POS]; val ly = take[(frames - 1) * F + POS + 1]
        for (n in 0 until frames) { out[n * F + POS] -= lx; out[n * F + POS + 1] -= ly }
        return out
    }

    /** Frames a template of [durMs] has at the live rate (6..80). */
    fun liveFrames(durMs: Long): Int = (Math.round(durMs.toDouble() / LIVE_DT).toInt() + 1).coerceIn(6, 80)

    /** Linear resample of a frame sequence to [n] frames (roll re-normalized). */
    fun resampleFrames(take: FloatArray, n: Int): FloatArray {
        val m = take.size / F
        val out = FloatArray(n * F)
        for (k in 0 until n) {
            val pos = if (n == 1) 0f else k * (m - 1).toFloat() / (n - 1)
            val a = pos.toInt().coerceIn(0, m - 1); val b = min(a + 1, m - 1)
            val u = pos - a
            for (i in 0 until F) out[k * F + i] = take[a * F + i] + (take[b * F + i] - take[a * F + i]) * u
            val rc = out[k * F + ROLL]; val rs = out[k * F + ROLL + 1]
            val rl = sqrt(rc * rc + rs * rs)
            if (rl > 1e-4f) { out[k * F + ROLL] = rc / rl; out[k * F + ROLL + 1] = rs / rl }
        }
        return out
    }

    /** Stored take → live-rate, end-anchored matcher template. */
    fun compile(take: FloatArray, durMs: Long): FloatArray = endAnchored(resampleFrames(take, liveFrames(durMs)))

    /**
     * DTW between two templates (Sakoe–Chiba band): root-mean-square frame distance along the path.
     * Same frame distance as live matching; used for calibration and the "too similar" warning.
     */
    fun dtw(a: FloatArray, b: FloatArray, bandFraction: Float = 0.3f): Float {
        val n = a.size / F; val m = b.size / F
        if (n == 0 || m == 0) return Float.MAX_VALUE
        val band = max(2, max((max(n, m) * bandFraction).toInt(), abs(n - m)))
        val inf = Float.MAX_VALUE
        var prev = FloatArray(m + 1) { inf }; var cur = FloatArray(m + 1) { inf }
        var ps = IntArray(m + 1); var cs = IntArray(m + 1)
        prev[0] = 0f
        for (i in 1..n) {
            cur.fill(inf)
            for (j in max(1, i - band)..min(m, i + band)) {
                val ao = (i - 1) * F; val bo = (j - 1) * F
                val d = frameDist(a, ao, a[ao + POS], a[ao + POS + 1], b, bo, b[bo + POS], b[bo + POS + 1])
                val cost = d * d
                var best = prev[j - 1]; var st = ps[j - 1]
                if (prev[j] < best) { best = prev[j]; st = ps[j] }
                if (cur[j - 1] < best) { best = cur[j - 1]; st = cs[j - 1] }
                if (best == inf) continue
                cur[j] = best + cost; cs[j] = st + 1
            }
            val t = prev; prev = cur; cur = t
            val u = ps; ps = cs; cs = u
        }
        return if (prev[m] == inf) inf else sqrt(prev[m] / max(1, ps[m]))
    }

    /** For each take, the distance to its closest other take (leave-one-out). Takes in stored form. */
    fun leaveOneOut(takes: List<FloatArray>): List<Float> {
        val t = takes.map(::endAnchored)
        return t.indices.map { i -> t.indices.filter { it != i }.minOfOrNull { j -> dtw(t[i], t[j]) } ?: 0f }
    }

    fun spread(takes: List<FloatArray>): Float = leaveOneOut(takes).maxOrNull() ?: 0f

    fun threshold(spread: Float, sensitivity: Int): Float =
        (SEQ_BASE + SEQ_K * spread).coerceIn(SEQ_MIN, SEQ_MAX) * CustomMath.sensitivityFactor(sensitivity)

    fun consistency(spread: Float): Consistency = when {
        spread <= 0.12f -> Consistency.GOOD
        spread <= 0.18f -> Consistency.OK
        else -> Consistency.POOR
    }

    /** Largest distance of any frame from the first one (movement from the start counts). */
    fun motionAmount(take: FloatArray): Float {
        var worst = 0f
        for (n in 1 until FRAMES) {
            val o = n * F
            worst = max(worst, frameDist(take, o, take[o + POS], take[o + POS + 1], take, 0, take[POS], take[POS + 1]))
        }
        return worst
    }

    /** True if the take is basically one still pose (suggest "Hand pose" instead). */
    fun isStillPose(take: FloatArray): Boolean = motionAmount(take) < STILL_CLIP

    /**
     * True if the hand only travels in a straight line, keeping its shape and orientation — that's a
     * built-in swipe, not a sequence.
     */
    fun isSwipeLike(take: FloatArray): Boolean {
        var orient = 0f; var path = 0f
        for (n in 1 until FRAMES) {
            val o = n * F
            orient = max(orient, frameDist(take, o, 0f, 0f, take, 0, 0f, 0f, wPos = 0f))
            val dx = take[o + POS] - take[o - F + POS]; val dy = take[o + POS + 1] - take[o - F + POS + 1]
            path += sqrt(dx * dx + dy * dy)
        }
        val lo = (FRAMES - 1) * F
        val ex = take[lo + POS] - take[POS]; val ey = take[lo + POS + 1] - take[POS + 1]
        val end = sqrt(ex * ex + ey * ey)
        return orient < 0.22f && end > 0.8f && path > 1e-4f && end / path > 0.85f
    }

    /** Approximate skeleton of frame [n] of a stored take, for replays: wrist at the movement offset. */
    fun skeleton(take: FloatArray, n: Int, out: FloatArray = FloatArray(SHAPE)): FloatArray {
        val o = n * F
        val angle = atan2(take[o + ROLL + 1], take[o + ROLL])
        val phi = angle + (PI / 2).toFloat() // undo the upright rotation
        val c = cos(phi); val s = sin(phi)
        for (i in 0 until 21) {
            val x = take[o + 2 * i]; val y = take[o + 2 * i + 1]
            out[2 * i] = take[o + POS] + x * c - y * s
            out[2 * i + 1] = take[o + POS + 1] + x * s + y * c
        }
        return out
    }
}

/**
 * Cuts one take out of the live landmark stream: waits for the hand, waits for movement, records,
 * then ends when the hand is still for [stillMs] after moving, leaves the frame (> [gapMs]), or at
 * [maxMs]. Leading/trailing stillness is trimmed. Short dropouts (≤ [gapMs]) are interpolated.
 * Feed from one thread; [take] is safe to read once [state] is DONE.
 */
class SequenceRecorder(
    private val maxMs: Long = 5_000,
    private val stillMs: Long = 600,
    private val minMs: Long = 400,
    private val gapMs: Long = 200,
    private val waitMoveMs: Long = 4_000,
    private val startDist: Float = 0.28f,
    private val stillDist: Float = 0.14f,
) {
    enum class State { WAIT_HAND, WAIT_MOVE, RECORDING, DONE, FAILED }

    @Volatile var state = State.WAIT_HAND
        private set
    @Volatile var failure: String? = null
        private set
    @Volatile var take: SeqMath.Take? = null
        private set

    private val frames = ArrayList<SeqMath.Frame>()
    private var lastHand = 0L
    private var visibleSince = 0L
    private var startIdx = 0
    @Volatile private var recStart = 0L

    /** 0..1 of the maximum clip length (for the progress bar). */
    fun progress(t: Long): Float = when (state) {
        State.RECORDING -> ((t - recStart).toFloat() / maxMs).coerceIn(0f, 1f)
        State.DONE -> ((take?.durationMs ?: 0L).toFloat() / maxMs).coerceIn(0f, 1f)
        else -> 0f
    }

    fun feed(h: List<P>?, t: Long): State {
        if (state == State.DONE || state == State.FAILED) return state
        val f = SeqMath.capture(h, t)
        if (f == null) {
            if (state != State.WAIT_HAND && t - lastHand > gapMs) {
                if (state == State.RECORDING) finish(frames.size - 1)
                else { frames.clear(); state = State.WAIT_HAND }
            }
            return state
        }
        lastHand = t
        when (state) {
            State.WAIT_HAND -> { frames.clear(); frames += f; visibleSince = t; state = State.WAIT_MOVE }
            State.WAIT_MOVE -> {
                frames += f
                while (frames.size > 2 && t - frames[1].t > 400) frames.removeAt(0)
                if (SeqMath.dist(f, frames[0]) > startDist) {
                    startIdx = 0; recStart = frames[0].t; state = State.RECORDING
                } else if (t - visibleSince > waitMoveMs) {
                    fail("Didn't see any movement. For a still hand shape, record a Hand pose instead.")
                }
            }
            State.RECORDING -> {
                frames += f
                // Still since frame i? (every frame from i on is close to the current one)
                var i = frames.size - 1
                while (i > startIdx && SeqMath.dist(frames[i - 1], f) < stillDist) i--
                when {
                    t - frames[i].t >= stillMs -> finish(i)
                    t - recStart >= maxMs -> finish(frames.size - 1)
                }
            }
            else -> Unit
        }
        return state
    }

    private fun fail(why: String) { failure = why; state = State.FAILED }

    private fun finish(endIdx: Int) {
        // Trim leading stillness: start just before the first frame that clearly left the start pose.
        val first = frames[startIdx]
        var k = startIdx + 1
        while (k < endIdx && SeqMath.dist(frames[k], first) < stillDist) k++
        val s = max(startIdx, k - 2)
        val clip = frames.subList(s, endIdx + 1).toList()
        val dur = clip.last().t - clip.first().t
        if (dur < minMs) { fail("Too short — make the whole movement at a natural pace."); return }
        val tk = SeqMath.makeTake(clip)
        if (tk == null) { fail("Couldn't read that take."); return }
        take = tk
        state = State.DONE
    }
}

/** A compiled sequence gesture (templates re-anchored at their end, threshold precomputed). */
class SeqTemplate(val g: CustomGesture, val takes: List<FloatArray>, val durMs: LongArray, val threshold: Float)

/** A sequence that just matched. */
class SeqHit(val gesture: CustomGesture, val distance: Float, val threshold: Float, val margin: Float)

/**
 * Live recognition: a ring buffer of recent frames (~[capacity] at ~15 fps ≈ 6 s) and an
 * open-begin subsequence DTW anchored at "now", run every [checkMs]. Preallocated; a check does
 * no allocation. Only created while at least one sequence exists. Single-threaded (camera thread).
 */
class SequenceMatcher(
    private val capacity: Int = 96,
    private val checkMs: Long = 130,
    private val pushMs: Long = SeqMath.LIVE_DT,
    private val gapMs: Long = 200,
    private val cooldownMs: Long = 1_200,
    private val margin: Float = SeqMath.MARGIN,
) {
    private val F = SeqMath.F
    private val feat = FloatArray(capacity * F)
    private val ts = LongArray(capacity)
    private val cx = FloatArray(capacity)
    private val cy = FloatArray(capacity)
    private val palm = FloatArray(capacity)
    private var head = -1
    var size = 0
        private set
    private var nextPush = Long.MIN_VALUE / 2
    private var lastHand = Long.MIN_VALUE / 2
    private var lastCheck = Long.MIN_VALUE / 2
    private var lastFire = Long.MIN_VALUE / 2
    private val meta = FloatArray(3)

    // DTW scratch
    private var prev = FloatArray(capacity)
    private var cur = FloatArray(capacity)
    private var prevSteps = IntArray(capacity)
    private var curSteps = IntArray(capacity)
    private var pp = FloatArray(capacity)
    private var ppSteps = IntArray(capacity)
    private var rowCost = FloatArray(capacity)
    private var prevCost = FloatArray(capacity)
    private val relX = FloatArray(capacity)
    private val relY = FloatArray(capacity)
    private val slot = IntArray(capacity)

    // Last check, for Debug.
    var best: CustomGesture? = null; private set
    var bestDistance = 0f; private set
    var bestThreshold = 0f; private set
    /** Runner-up score / best score − 1 (scores = distance / own threshold); +∞ with one candidate. */
    var bestMargin = Float.POSITIVE_INFINITY; private set
    var checks = 0L; private set
    var checkNanos = 0L; private set
    var maxCheckNanos = 0L; private set

    val spanMs: Long get() = if (size < 2) 0 else ts[head] - ts[idx(size - 1)]

    private fun idx(k: Int) = ((head - k) % capacity + capacity) % capacity

    fun clear() { size = 0; head = -1 }

    /** Feed every camera frame; keeps ~15 fps of normalized frames. */
    fun feed(hand: List<P>?, t: Long) {
        if (hand == null || hand.size < 21) {
            if (t - lastHand > gapMs && size > 0) clear() // a sequence doesn't span the hand leaving
            return
        }
        lastHand = t
        if (t < nextPush) return
        val h = (head + 1) % capacity
        if (!SeqMath.frame(hand, feat, h * F, meta)) return
        head = h
        ts[h] = t; cx[h] = meta[0]; cy[h] = meta[1]; palm[h] = meta[2]
        if (size < capacity) size++
        // Fixed ~15 fps cadence (templates are compiled at the same rate), tolerant of camera jitter.
        nextPush = if (t - nextPush > 2 * pushMs) t + pushMs - JITTER_MS else nextPush + pushMs
    }

    private fun eligible(s: SeqTemplate, armed: Boolean) = armed || !s.g.needsArm

    /** Run a check if one is due; returns the sequence that just matched (then clears + cools down). */
    fun check(t: Long, armed: Boolean, seqs: List<SeqTemplate>): SeqHit? {
        if (t - lastCheck < checkMs) return null
        lastCheck = t
        if (t - lastFire < cooldownMs || size < 4 || t - lastHand > gapMs) return null
        var any = false
        for (s in seqs) if (eligible(s, armed)) any = true
        if (!any) { best = null; return null }
        val start = System.nanoTime()
        prepare()
        var b: SeqTemplate? = null; var bD = 0f; var bS = Float.MAX_VALUE; var second = Float.MAX_VALUE
        for (s in seqs) {
            if (!eligible(s, armed)) continue
            var d = Float.MAX_VALUE
            for (k in s.takes.indices) d = min(d, anchored(s.takes[k], s.durMs[k], partial = false))
            val score = d / s.threshold
            if (score < bS) { second = bS; bS = score; bD = d; b = s } else if (score < second) second = score
        }
        val el = System.nanoTime() - start
        checks++; checkNanos += el; if (el > maxCheckNanos) maxCheckNanos = el
        best = b?.g; bestDistance = bD; bestThreshold = b?.threshold ?: 0f
        bestMargin = if (second == Float.MAX_VALUE) Float.POSITIVE_INFINITY else second / max(bS, 1e-6f) - 1f
        if (b == null || bS > 1f || bestMargin < margin) return null
        lastFire = t
        clear()
        return SeqHit(b.g, bD, b.threshold, bestMargin)
    }

    /**
     * Is some eligible sequence plausibly in progress — does the recent stream match the first part
     * (≥ 30 %) of a template within [SeqMath.PLAUSIBLE] × its threshold? On demand only (when a
     * built-in gesture is about to fire). Movement is ignored here (its anchor is unknown mid-clip).
     */
    fun plausible(t: Long, armed: Boolean, seqs: List<SeqTemplate>): Boolean {
        if (size < 3 || t - lastHand > gapMs || t - lastFire < cooldownMs) return false
        prepare()
        for (s in seqs) {
            if (!eligible(s, armed)) continue
            for (k in s.takes.indices) {
                if (anchored(s.takes[k], s.durMs[k], partial = true) <= SeqMath.PLAUSIBLE * s.threshold) return true
            }
        }
        return false
    }

    /** Ring slots and positions relative to the newest frame (in its palm sizes, smoothed over 3 frames). */
    private fun prepare() {
        var p = 0f
        val n = min(3, size)
        for (k in 0 until n) p += palm[idx(k)]
        p = max(p / n, 1e-4f)
        val nx = cx[head]; val ny = cy[head]
        for (k in 0 until size) {
            val i = idx(k)
            slot[k] = i
            relX[k] = (cx[i] - nx) / p
            relY[k] = (cy[i] - ny) / p
        }
    }

    /**
     * DTW of one template against the live buffer, both read backwards from their end: cell (j, k) =
     * template frame M−1−j vs live frame k frames ago (template and buffer share the ~15 fps rate).
     * The path starts at (0, 0) — the template's end is "now" — and may finish at any k (open begin).
     * Local steps (1,1), (1,2), (2,1) keep the local speed within 0.5×–2× (no long stalls that would
     * squash a phase onto one frame), inside a Sakoe–Chiba band of ±[SeqMath.BAND] × expected length.
     * [partial]: the path may instead start at any template frame up to 70 % in (the clip is still
     * in progress), with no band and no movement term. Returns the root-mean-square frame distance
     * along the path (squares make a badly matched phase count — a mean would dilute it), with the
     * "now" cell weighted ×3 so the pose you end on must match.
     */
    private fun anchored(tpl: FloatArray, durMs: Long, partial: Boolean): Float {
        val m = tpl.size / F
        val now = ts[head]
        var expected = 0; var window = 0
        val winMs = (durMs * SeqMath.WINDOW).toLong()
        while (window < size && now - ts[slot[window]] <= winMs) {
            if (now - ts[slot[window]] <= durMs) expected++
            window++
        }
        if (expected < 2 || (!partial && window < m / 2)) return Float.MAX_VALUE
        val n = window
        val r = (expected - 1).toFloat() / (m - 1)
        val w = max(2, ceil(SeqMath.BAND * expected).toInt())
        val startMax = (0.7f * (m - 1)).toInt()
        val wPos = if (partial) 0f else SeqMath.W_POS
        val inf = Float.MAX_VALUE
        // Three rows of accumulated squared cost: j-2 (pp), j-1 (prev), j (cur); plus this and the
        // previous row's raw squared frame costs (skipped frames of a (1,2)/(2,1) step still count).
        for (k in 0 until n) { prev[k] = inf; pp[k] = inf; prevCost[k] = inf }
        for (j in 0 until m) {
            val to = (m - 1 - j) * F
            val lo: Int; val hi: Int
            if (partial) { lo = 0; hi = n - 1 } else {
                val c = j * r
                lo = max(0, (c - w).toInt()); hi = min(n - 1, ceil(c + w).toInt())
            }
            for (k in 0 until n) { cur[k] = inf; rowCost[k] = inf }
            val tx = tpl[to + SeqMath.POS]; val ty = tpl[to + SeqMath.POS + 1]
            for (k in max(0, lo - 1)..hi) {
                val d = SeqMath.frameDist(tpl, to, tx, ty, feat, slot[k] * F, relX[k], relY[k], wPos)
                rowCost[k] = d * d
            }
            for (k in lo..hi) {
                val c2 = rowCost[k]
                var acc = inf; var steps = 0
                if (k == 0 && (j == 0 || (partial && j <= startMax))) {
                    acc = END_WEIGHT * c2; steps = END_WEIGHT.toInt() // the pose you end on matters most
                } else {
                    if (j > 0 && k > 0 && prev[k - 1] != inf) { val v = prev[k - 1] + c2; if (v / (prevSteps[k - 1] + 1) < acc / max(1, steps) || acc == inf) { acc = v; steps = prevSteps[k - 1] + 1 } }
                    if (j > 0 && k > 1 && prev[k - 2] != inf && rowCost[k - 1] != inf) {
                        val v = prev[k - 2] + rowCost[k - 1] + c2; val st = prevSteps[k - 2] + 2
                        if (acc == inf || v / st < acc / steps) { acc = v; steps = st }
                    }
                    if (j > 1 && k > 0 && pp[k - 1] != inf && prevCost[k] != inf) {
                        val v = pp[k - 1] + prevCost[k] + c2; val st = ppSteps[k - 1] + 2
                        if (acc == inf || v / st < acc / steps) { acc = v; steps = st }
                    }
                    if (acc == inf) continue
                }
                cur[k] = acc
                curSteps[k] = steps
            }
            // rotate rows: pp ← prev ← cur; prevCost ← rowCost
            val t1 = pp; pp = prev; prev = cur; cur = t1
            val t2 = ppSteps; ppSteps = prevSteps; prevSteps = curSteps; curSteps = t2
            val t3 = prevCost; prevCost = rowCost; rowCost = t3
        }
        var best = inf
        for (k in 0 until n) if (prev[k] != inf) best = min(best, prev[k] / prevSteps[k])
        return if (best == inf) inf else sqrt(best)
    }

    private companion object {
        const val JITTER_MS = 8L
        const val END_WEIGHT = 3f
    }
}
