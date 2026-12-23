/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A user-recorded gesture: a still hand shape, or a path drawn with the index fingertip. */
/**
 * A user-recorded gesture: a still hand shape, a path drawn with the index fingertip, or a sequence
 * (a short clip of the whole hand moving / changing shape — see [SeqMath]).
 */
enum class CustomKind(val label: String) { POSE("Hand pose"), MOTION("Motion"), SEQUENCE("Sequence") }

/**
 * One recorded gesture. [takes] are already normalized (see [CustomMath]):
 *  - POSE: 42 floats each (x,y of 21 landmarks; wrist at 0,0, palm length 1, wrist→middle knuckle pointing up)
 *  - MOTION: 2 × [CustomMath.MOTION_POINTS] floats each (resampled fingertip path, centred, size 1)
 *  - SEQUENCE: [SeqMath.TAKE_FLOATS] floats each ([SeqMath.FRAMES] frames × [SeqMath.F] features)
 * [angles] (POSE only) = the hand's image-plane direction (wrist→middle knuckle, radians) per take,
 * used to keep e.g. "thumb up" and "thumb down" apart even though their shapes are the same.
 */
data class CustomGesture(
    val id: String,
    val name: String,
    val kind: CustomKind,
    val takes: List<FloatArray>,
    val angles: List<Float> = emptyList(),
    val spread: Float,
    /** 0 = strict, 1 = normal, 2 = relaxed — scales the match threshold. */
    val sensitivity: Int = 1,
    /** Poses only count after arming (hold an open palm), like ☝ / ✌. Motions always need arming. */
    val needsArm: Boolean = true,
    val createdAt: Long = 0,
    /** SEQUENCE only: how long each take lasted (ms) — sets the live search window and DTW band. */
    val durations: List<Long> = emptyList(),
) {
    val threshold: Float get() = CustomMath.threshold(kind, spread, sensitivity)
    val consistency: Consistency get() = CustomMath.consistency(kind, spread)
}

enum class Consistency(val label: String) {
    GOOD("Takes are consistent"),
    OK("Takes are roughly consistent"),
    POOR("Takes differ a lot — re-record holding the gesture the same way each time"),
}

/** Best custom pose for a frame (whether or not it is under its threshold). */
data class CustomPoseMatch(val gesture: CustomGesture, val distance: Float, val threshold: Float) {
    val matches: Boolean get() = distance <= threshold
}

data class CustomMotionMatch(val gesture: CustomGesture, val distance: Float, val threshold: Float) {
    val matches: Boolean get() = distance <= threshold
}

/** A finished fingertip stroke from [StrokeTracker]. */
class Stroke(val points: List<P>, val durationMs: Long) {
    val pathLength: Float by lazy {
        var s = 0f
        for (i in 1 until points.size) s += CustomMath.dist(points[i - 1], points[i])
        s
    }

    /** Endpoint distance / path length: ~1 for a straight line (= looks like a swipe). */
    val straightness: Float
        get() = if (points.size < 2 || pathLength < 1e-4f) 0f else CustomMath.dist(points.first(), points.last()) / pathLength

    /** Long and slow enough to be a drawn shape (not a twitch). */
    val drawable: Boolean
        get() = durationMs in StrokeTracker.MIN_MS..StrokeTracker.MAX_MS && pathLength >= StrokeTracker.MIN_PATH
}

/**
 * The math behind custom gestures. Pure Kotlin, allocation-light: matching a frame is ~one small
 * array normalization plus (gestures × 6 templates × 21 points) multiply-adds.
 */
object CustomMath {
    const val POSE_FLOATS = 42
    const val MOTION_POINTS = 32

    /** A pose's direction may differ from its recording by this much (each hand side is compared separately). */
    val ANGLE_TOLERANCE = Math.toRadians(65.0).toFloat()

    fun dist(a: P, b: P): Float {
        val dx = a.x - b.x; val dy = a.y - b.y
        return sqrt(dx * dx + dy * dy)
    }

    // ───────────── poses ─────────────

    /** Image-plane direction of wrist → middle-finger knuckle (radians; image y grows downward). */
    fun poseAngle(h: List<P>): Float = atan2(h[9].y - h[0].y, h[9].x - h[0].x)

    /**
     * Translate to the wrist, scale by palm length (wrist → middle knuckle), rotate so that vector
     * points straight up. Result is independent of where the hand is, how far away, and its roll.
     * Returns null for a missing or degenerate hand. [out] lets the per-frame path reuse a buffer.
     */
    fun normalizePose(h: List<P>, out: FloatArray = FloatArray(POSE_FLOATS)): FloatArray? {
        if (h.size < 21) return null
        val wx = h[0].x; val wy = h[0].y
        val vx = h[9].x - wx; val vy = h[9].y - wy
        val palm = sqrt(vx * vx + vy * vy)
        if (palm < 1e-4f) return null
        // Rotate by θ so that v maps onto (0, -palm): θ = -π/2 - angle(v).
        val theta = (-PI / 2 - atan2(vy, vx)).toFloat()
        val c = cos(theta) / palm; val s = sin(theta) / palm
        for (i in 0 until 21) {
            val x = h[i].x - wx; val y = h[i].y - wy
            out[2 * i] = x * c - y * s
            out[2 * i + 1] = x * s + y * c
        }
        return out
    }

    /** The same pose made by the other hand (left ↔ right), in normalized space. */
    fun mirrorPose(f: FloatArray): FloatArray = FloatArray(f.size) { i -> if (i % 2 == 0) -f[i] else f[i] }

    /** Direction a mirrored hand would have in the image. */
    fun mirrorAngle(a: Float): Float = wrap((PI - a).toFloat())

    fun wrap(a: Float): Float {
        var x = a
        while (x > PI) x -= (2 * PI).toFloat()
        while (x <= -PI) x += (2 * PI).toFloat()
        return x
    }

    fun angleDiff(a: Float, b: Float): Float = abs(wrap(a - b))

    /** Root-mean-square landmark distance, in palm lengths. ~0.05 = jitter, ~0.25+ = a different shape. */
    fun poseDistance(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        var i = 0
        while (i < POSE_FLOATS) {
            val dx = a[i] - b[i]; val dy = a[i + 1] - b[i + 1]
            s += dx * dx + dy * dy
            i += 2
        }
        return sqrt(s / 21f)
    }

    /** Mean of several normalized frames (one recording take). */
    fun average(frames: List<FloatArray>): FloatArray {
        val n = frames.first().size
        val out = FloatArray(n)
        frames.forEach { f -> for (i in 0 until n) out[i] += f[i] }
        for (i in 0 until n) out[i] /= frames.size
        return out
    }

    fun circularMean(angles: List<Float>): Float {
        var sx = 0.0; var sy = 0.0
        angles.forEach { sx += cos(it.toDouble()); sy += sin(it.toDouble()) }
        return atan2(sy, sx).toFloat()
    }

    // ───────────── motions ─────────────

    /** Resample a path to [n] points equally spaced along its length. */
    fun resample(points: List<P>, n: Int = MOTION_POINTS): List<P> {
        if (points.isEmpty()) return emptyList()
        if (points.size == 1) return List(n) { points[0] }
        var total = 0f
        for (i in 1 until points.size) total += dist(points[i - 1], points[i])
        if (total < 1e-6f) return List(n) { points[0] }
        val step = total / (n - 1)
        val out = ArrayList<P>(n)
        out += points[0]
        var acc = 0f
        var prev = points[0]
        var i = 1
        while (i < points.size && out.size < n) {
            val cur = points[i]
            val d = dist(prev, cur)
            if (d > 0f && acc + d >= step) {
                val t = (step - acc) / d
                val q = P(prev.x + t * (cur.x - prev.x), prev.y + t * (cur.y - prev.y))
                out += q
                prev = q
                acc = 0f
            } else {
                acc += d
                prev = cur
                i++
            }
        }
        while (out.size < n) out += points.last()
        return out
    }

    /**
     * Resample, centre on the centroid, scale so the larger bounding-box side is 1 (keeps the
     * shape's aspect — a flat line stays flat). Direction and orientation are kept on purpose:
     * a clockwise circle is not an anticlockwise one. Null if the path is too small to be a shape.
     */
    fun normalizeStroke(points: List<P>, n: Int = MOTION_POINTS): FloatArray? {
        if (points.size < 2) return null
        val r = resample(points, n)
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var cx = 0f; var cy = 0f
        r.forEach { p ->
            minX = min(minX, p.x); maxX = max(maxX, p.x); minY = min(minY, p.y); maxY = max(maxY, p.y)
            cx += p.x; cy += p.y
        }
        cx /= n; cy /= n
        val size = max(maxX - minX, maxY - minY)
        if (size < 1e-3f) return null
        return FloatArray(2 * n) { i -> if (i % 2 == 0) (r[i / 2].x - cx) / size else (r[i / 2].y - cy) / size }
    }

    /**
     * Dynamic time warping between two normalized strokes (same point count), with a Sakoe–Chiba
     * band so a stroke can't be stretched absurdly. Returns the mean matched-point distance (in
     * shape sizes; ~0.05 = same shape, 0.25+ = different).
     */
    fun dtw(a: FloatArray, b: FloatArray, bandFraction: Float = 0.25f): Float {
        val n = a.size / 2; val m = b.size / 2
        if (n == 0 || m == 0) return Float.MAX_VALUE
        val band = max((max(n, m) * bandFraction).toInt(), abs(n - m))
        val inf = Float.MAX_VALUE
        var prev = FloatArray(m + 1) { inf }
        var cur = FloatArray(m + 1) { inf }
        val steps = Array(2) { IntArray(m + 1) }
        var prevSteps = steps[0]; var curSteps = steps[1]
        prev[0] = 0f
        for (i in 1..n) {
            cur.fill(inf)
            val lo = max(1, i - band); val hi = min(m, i + band)
            for (j in lo..hi) {
                val dx = a[2 * (i - 1)] - b[2 * (j - 1)]; val dy = a[2 * (i - 1) + 1] - b[2 * (j - 1) + 1]
                val cost = sqrt(dx * dx + dy * dy)
                // Pick the cheapest predecessor; track path length so the result is a per-step mean.
                var best = prev[j - 1]; var bestSteps = prevSteps[j - 1]
                if (prev[j] < best) { best = prev[j]; bestSteps = prevSteps[j] }
                if (cur[j - 1] < best) { best = cur[j - 1]; bestSteps = curSteps[j - 1] }
                if (best == inf) continue
                cur[j] = best + cost
                curSteps[j] = bestSteps + 1
            }
            val t = prev; prev = cur; cur = t
            val ts = prevSteps; prevSteps = curSteps; curSteps = ts
        }
        val total = prev[m]
        return if (total == inf) inf else total / max(1, prevSteps[m])
    }

    // ───────────── calibration ─────────────

    /** Largest distance between any two takes (how differently you made the gesture). */
    fun spread(kind: CustomKind, takes: List<FloatArray>): Float {
        if (kind == CustomKind.SEQUENCE) return SeqMath.spread(takes)
        var worst = 0f
        for (i in takes.indices) for (j in i + 1 until takes.size) {
            val d = if (kind == CustomKind.POSE) poseDistance(takes[i], takes[j]) else dtw(takes[i], takes[j])
            worst = max(worst, d)
        }
        return worst
    }

    /**
     * Match threshold from the takes' spread: a little looser than your own variation, clamped so a
     * sloppy recording can't make it match everything and a perfect one isn't impossible to hit.
     * Conservative on purpose — raise sensitivity to Relaxed if it misses.
     */
    fun threshold(kind: CustomKind, spread: Float, sensitivity: Int = 1): Float {
        val base = when (kind) {
            CustomKind.POSE -> (POSE_BASE + POSE_K * spread).coerceIn(POSE_MIN, POSE_MAX)
            CustomKind.MOTION -> (MOTION_BASE + MOTION_K * spread).coerceIn(MOTION_MIN, MOTION_MAX)
            CustomKind.SEQUENCE -> return SeqMath.threshold(spread, sensitivity)
        }
        return base * sensitivityFactor(sensitivity)
    }

    fun sensitivityFactor(level: Int): Float = when (level) { 0 -> 0.8f; 2 -> 1.25f; else -> 1f }

    fun consistency(kind: CustomKind, spread: Float): Consistency = when (kind) {
        CustomKind.POSE -> when { spread <= 0.08f -> Consistency.GOOD; spread <= 0.14f -> Consistency.OK; else -> Consistency.POOR }
        CustomKind.MOTION -> when { spread <= 0.10f -> Consistency.GOOD; spread <= 0.16f -> Consistency.OK; else -> Consistency.POOR }
        CustomKind.SEQUENCE -> SeqMath.consistency(spread)
    }

    const val POSE_BASE = 0.10f
    const val POSE_K = 1.5f
    const val POSE_MIN = 0.14f
    const val POSE_MAX = 0.22f
    const val MOTION_BASE = 0.09f
    const val MOTION_K = 1.5f
    const val MOTION_MIN = 0.13f
    const val MOTION_MAX = 0.24f
}

/**
 * Compiled, read-only set of custom gestures for the per-frame path: mirrored templates and
 * thresholds are computed once here, not per frame. Immutable — swap the whole thing on edits.
 */
class CustomLibrary(val gestures: List<CustomGesture>) {
    private class PoseT(val g: CustomGesture, val templates: List<FloatArray>, val angles: List<Float>, val threshold: Float)
    private class MotionT(val g: CustomGesture, val templates: List<FloatArray>, val threshold: Float)

    private val poses: List<PoseT> = gestures.filter { it.kind == CustomKind.POSE && it.takes.isNotEmpty() }.map { g ->
        val angles = g.takes.indices.map { g.angles.getOrElse(it) { (-PI / 2).toFloat() } }
        PoseT(g, g.takes + g.takes.map(CustomMath::mirrorPose), angles + angles.map(CustomMath::mirrorAngle), g.threshold)
    }
    private val motions: List<MotionT> = gestures.filter { it.kind == CustomKind.MOTION && it.takes.isNotEmpty() }
        .map { MotionT(it, it.takes, it.threshold) }

    /** Compiled sequences (templates re-anchored at their end), read by [SequenceMatcher]. */
    val sequences: List<SeqTemplate> = gestures.filter { it.kind == CustomKind.SEQUENCE && it.takes.isNotEmpty() }.map { g ->
        val dur = LongArray(g.takes.size) { g.durations.getOrElse(it) { 1_000L }.coerceIn(200L, 6_000L) }
        SeqTemplate(g, g.takes.mapIndexed { i, t -> SeqMath.compile(t, dur[i]) }, dur, g.threshold)
    }

    val hasPoses: Boolean get() = poses.isNotEmpty()
    val hasMotions: Boolean get() = motions.isNotEmpty()
    val hasSequences: Boolean get() = sequences.isNotEmpty()
    val isEmpty: Boolean get() = poses.isEmpty() && motions.isEmpty() && sequences.isEmpty()

    /**
     * Best custom pose for this hand, or null if there are none (or the hand's direction fits no
     * template). Thread-safe (the library is shared by every engine).
     */
    fun matchPose(hand: List<P>): CustomPoseMatch? {
        if (poses.isEmpty()) return null
        val live = CustomMath.normalizePose(hand) ?: return null
        val angle = CustomMath.poseAngle(hand)
        var best: CustomPoseMatch? = null
        for (p in poses) {
            var d = Float.MAX_VALUE
            for (k in p.templates.indices) {
                if (CustomMath.angleDiff(angle, p.angles[k]) > CustomMath.ANGLE_TOLERANCE) continue
                d = min(d, CustomMath.poseDistance(live, p.templates[k]))
            }
            if (d == Float.MAX_VALUE) continue
            // Rank by distance relative to each gesture's own threshold.
            if (best == null || d / p.threshold < best.distance / best.threshold) best = CustomPoseMatch(p.g, d, p.threshold)
        }
        return best
    }

    /** Best custom motion for a stroke, or null if the stroke isn't a drawable shape. */
    fun matchMotion(stroke: Stroke): CustomMotionMatch? {
        if (motions.isEmpty() || !stroke.drawable) return null
        val live = CustomMath.normalizeStroke(stroke.points) ?: return null
        return matchNormalizedMotion(live)
    }

    fun matchNormalizedMotion(live: FloatArray): CustomMotionMatch? {
        var best: CustomMotionMatch? = null
        for (m in motions) {
            val d = m.templates.minOf { CustomMath.dtw(live, it) }
            if (best == null || d / m.threshold < best.distance / best.threshold) best = CustomMotionMatch(m.g, d, m.threshold)
        }
        return best
    }

    /**
     * Closest existing gesture of the same kind to a new recording (for the "too similar" warning).
     * [excludeId] skips the gesture being re-recorded.
     */
    fun closestTo(kind: CustomKind, takes: List<FloatArray>, angles: List<Float>, excludeId: String?): Pair<CustomGesture, Float>? {
        var best: Pair<CustomGesture, Float>? = null
        when (kind) {
            CustomKind.POSE -> for (p in poses) {
                if (p.g.id == excludeId) continue
                var d = Float.MAX_VALUE
                takes.forEachIndexed { i, t ->
                    val a = angles.getOrElse(i) { (-PI / 2).toFloat() }
                    p.templates.forEachIndexed { k, tpl ->
                        if (CustomMath.angleDiff(a, p.angles[k]) <= CustomMath.ANGLE_TOLERANCE) d = min(d, CustomMath.poseDistance(t, tpl))
                    }
                }
                if (d < (best?.second ?: Float.MAX_VALUE)) best = p.g to d
            }
            CustomKind.MOTION -> for (m in motions) {
                if (m.g.id == excludeId) continue
                val d = takes.minOf { t -> m.templates.minOf { CustomMath.dtw(t, it) } }
                if (d < (best?.second ?: Float.MAX_VALUE)) best = m.g to d
            }
            CustomKind.SEQUENCE -> {
                val live = takes.map(SeqMath::endAnchored)
                for (s in sequences) {
                    if (s.g.id == excludeId) continue
                    val d = live.minOf { t -> s.takes.minOf { SeqMath.dtw(t, it) } }
                    if (d < (best?.second ?: Float.MAX_VALUE)) best = s.g to d
                }
            }
        }
        return best
    }

    companion object {
        val EMPTY = CustomLibrary(emptyList())
    }
}

/**
 * Cuts a stream of fingertip positions into strokes: a stroke starts when the tip starts moving
 * and ends when it holds still (or the hand disappears). Pure Kotlin; used both by the engine
 * (recognition) and the recorder (so recording and recognition segment strokes identically).
 */
class StrokeTracker(
    private val startDist: Float = 0.035f,  // moved this far within START_WINDOW_MS = started
    private val stillDist: Float = 0.025f,  // stayed within this for STILL_MS = ended
) {
    private val pts = ArrayList<Pair<Long, P>>()
    var moving = false
        private set
    private var startIdx = 0

    fun reset() { pts.clear(); moving = false; startIdx = 0 }

    /** Feed one frame (null = no hand). Returns a stroke when one just ended (drawable or not). */
    fun feed(t: Long, p: P?): Stroke? {
        if (p == null) {
            val s = if (moving) finish(pts.size) else null
            reset()
            return s
        }
        pts += t to p
        if (!moving) {
            // Keep only a short history while idle.
            while (pts.size > 1 && t - pts[0].first > START_WINDOW_MS) pts.removeAt(0)
            val far = pts.indexOfFirst { CustomMath.dist(it.second, p) >= startDist }
            if (far >= 0) {
                moving = true
                startIdx = far
            }
            return null
        }
        if (t - pts[startIdx].first > MAX_MS + STILL_MS) { reset(); return null } // waved around too long: not a shape
        // Ended? The tip stayed within stillDist of its current position for STILL_MS.
        var i = pts.size - 1
        while (i > startIdx && CustomMath.dist(pts[i - 1].second, p) < stillDist) i--
        if (t - pts[i].first >= STILL_MS) {
            val s = finish(i + 1)
            reset()
            pts += t to p // start idle history from here
            return s
        }
        return null
    }

    private fun finish(endExclusive: Int): Stroke {
        val seg = pts.subList(startIdx, endExclusive.coerceIn(startIdx + 1, pts.size))
        return Stroke(seg.map { it.second }, seg.last().first - seg.first().first)
    }

    companion object {
        const val START_WINDOW_MS = 150L
        const val STILL_MS = 220L
        const val MIN_MS = 250L
        const val MAX_MS = 2500L
        const val MIN_PATH = 0.18f
    }
}

/** JSON persistence for custom gestures. Tolerant: a corrupt entry is skipped, not a crash. */
object CustomGestureJson {
    private fun r(f: Float) = Math.round(f * 10_000f) / 10_000f

    fun encode(list: List<CustomGesture>): String = buildJsonObject {
        put("v", JsonPrimitive(1))
        put("gestures", buildJsonArray {
            list.forEach { g ->
                add(buildJsonObject {
                    put("id", JsonPrimitive(g.id))
                    put("name", JsonPrimitive(g.name))
                    put("kind", JsonPrimitive(g.kind.name))
                    put("spread", JsonPrimitive(r(g.spread)))
                    put("sens", JsonPrimitive(g.sensitivity))
                    put("arm", JsonPrimitive(g.needsArm))
                    put("created", JsonPrimitive(g.createdAt))
                    put("angles", buildJsonArray { g.angles.forEach { add(JsonPrimitive(r(it))) } })
                    if (g.durations.isNotEmpty()) put("dur", buildJsonArray { g.durations.forEach { add(JsonPrimitive(it)) } })
                    put("takes", buildJsonArray { g.takes.forEach { t -> add(buildJsonArray { t.forEach { add(JsonPrimitive(r(it))) } }) } })
                })
            }
        })
    }.toString()

    fun decode(s: String?): List<CustomGesture> {
        if (s.isNullOrBlank()) return emptyList()
        val root = runCatching { Json.parseToJsonElement(s).jsonObject }.getOrNull() ?: return emptyList()
        val arr = root["gestures"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { e ->
            runCatching {
                val o = e.jsonObject
                val kind = CustomKind.valueOf(o["kind"]!!.jsonPrimitive.content)
                val size = when (kind) {
                    CustomKind.POSE -> CustomMath.POSE_FLOATS
                    CustomKind.MOTION -> 2 * CustomMath.MOTION_POINTS
                    CustomKind.SEQUENCE -> SeqMath.TAKE_FLOATS
                }
                val takes = o["takes"]!!.jsonArray.map { t -> t.jsonArray.map { it.jsonPrimitive.floatOrNull!! }.toFloatArray() }
                    .filter { it.size == size }
                if (takes.isEmpty()) return@runCatching null
                CustomGesture(
                    id = o["id"]!!.jsonPrimitive.content,
                    name = o["name"]!!.jsonPrimitive.content,
                    kind = kind,
                    takes = takes,
                    angles = (o["angles"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.floatOrNull }.orEmpty(),
                    spread = (o["spread"] as? JsonPrimitive)?.floatOrNull ?: 0.1f,
                    sensitivity = ((o["sens"] as? JsonPrimitive)?.intOrNull ?: 1).coerceIn(0, 2),
                    needsArm = (o["arm"] as? JsonPrimitive)?.booleanOrNull ?: true,
                    createdAt = (o["created"] as? JsonPrimitive)?.longOrNull ?: 0L,
                    durations = (o["dur"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.longOrNull }.orEmpty(),
                )
            }.getOrNull()
        }.distinctBy { it.id }
    }
}
