/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import com.skynet.jarvis.exec.SpeakerVerdict
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import kotlin.math.sqrt

/**
 * FR-41 Voice ID, the pure part (JVM-tested in VoiceIdTest with fake embeddings).
 *
 * Speaker embeddings (ECAPA-TDNN / CAM++ style, run by sherpa-onnx in [SpeakerVerifier]) are compared by
 * cosine similarity, the standard scoring for these models. Enrolment takes 3–5 takes of "Convict, open
 * YouTube", rejects a take that doesn't match the others, and calibrates the accept threshold from how
 * consistent your takes were (leave-one-out scores), clamped to [FLOOR]…[CEILING]. Scores just under
 * the threshold (within [BAND]) are UNSURE (Skynet asks on the screen); below that, OTHER.
 */
object VoiceId {
    const val MIN_SAMPLES = 3
    const val MAX_SAMPLES = 5
    /** Threshold = mean − [K]·spread − [MARGIN] (short wake clips score a little lower than enrolment takes). */
    const val K = 2f
    const val MARGIN = 0.08f
    const val FLOOR = 0.40f
    const val CEILING = 0.70f
    /** Width of the UNSURE band under the threshold. */
    const val BAND = 0.12f
    /** A take whose leave-one-out score is below this is not the same voice as the others (or not speech). */
    const val MIN_CONSISTENCY = 0.45f

    sealed interface Enrolment {
        data class Ok(val print: VoicePrint) : Enrolment
        data class NeedMore(val missing: Int) : Enrolment
        /** Take [index] doesn't sound like the others: record it again. */
        data class Inconsistent(val index: Int) : Enrolment
        data class Invalid(val why: String) : Enrolment
    }

    /** One verification: the score against your voiceprint, the threshold it was held to, and the verdict. */
    data class Check(val score: Float, val threshold: Float, val verdict: SpeakerVerdict)

    fun enrol(embeddings: List<FloatArray>, model: String, now: Long): Enrolment {
        if (embeddings.size < MIN_SAMPLES) return Enrolment.NeedMore(MIN_SAMPLES - embeddings.size)
        val dim = embeddings.first().size
        if (dim == 0 || embeddings.any { it.size != dim }) return Enrolment.Invalid("embeddings differ in size")
        val takes = embeddings.take(MAX_SAMPLES).map(::normalize)
        // Leave-one-out: each take against the average of the others (a take always matches itself).
        val loo = takes.indices.map { i -> cosine(takes[i], mean(takes.filterIndexed { j, _ -> j != i })) }
        val worst = loo.indices.minBy { loo[it] }
        if (loo[worst] < MIN_CONSISTENCY) return Enrolment.Inconsistent(worst)
        val m = loo.average().toFloat()
        val spread = sqrt(loo.sumOf { ((it - m) * (it - m)).toDouble() } / loo.size).toFloat()
        return Enrolment.Ok(VoicePrint(model, mean(takes), calibrate(m, spread), m, spread, takes.size, now))
    }

    fun calibrate(mean: Float, spread: Float): Float = (mean - K * spread - MARGIN).coerceIn(FLOOR, CEILING)

    fun verdict(score: Float, threshold: Float): SpeakerVerdict = when {
        score.isNaN() -> SpeakerVerdict.UNSURE
        score >= threshold -> SpeakerVerdict.OWNER
        score >= threshold - BAND - 1e-6f -> SpeakerVerdict.UNSURE
        else -> SpeakerVerdict.OTHER
    }

    fun check(print: VoicePrint, embedding: FloatArray): Check {
        val s = cosine(print.centroid, embedding)
        return Check(s, print.threshold, verdict(s, print.threshold))
    }

    /**
     * The verdict for one wake-word hit. Bad audio ([problem]), an engine failure (null [embedding]) or a
     * model mismatch is UNSURE: Skynet asks rather than accusing you of being someone else.
     */
    fun judge(print: VoicePrint, embedding: FloatArray?, problem: VoiceAudio.Problem?): Check =
        if (problem != null || embedding == null || embedding.size != print.centroid.size) Check(Float.NaN, print.threshold, SpeakerVerdict.UNSURE)
        else check(print, embedding)

    fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        var dot = 0.0; var na = 0.0; var nb = 0.0
        for (i in a.indices) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
        if (na == 0.0 || nb == 0.0) return 0f
        return (dot / (sqrt(na) * sqrt(nb))).toFloat()
    }

    fun normalize(v: FloatArray): FloatArray {
        val n = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        return if (n == 0f) v.copyOf() else FloatArray(v.size) { v[it] / n }
    }

    private fun mean(vs: List<FloatArray>): FloatArray {
        val out = FloatArray(vs.first().size)
        for (v in vs) for (i in out.indices) out[i] += v[i]
        return normalize(out)
    }
}

/** Your voiceprint: the unit average embedding and its calibration. Stored encrypted on the phone only. */
class VoicePrint(
    /** The embedding model it was made with: a different model means re-enrol. */
    val model: String,
    val centroid: FloatArray,
    val threshold: Float,
    /** Mean and spread of the enrolment's leave-one-out scores. */
    val meanScore: Float,
    val spread: Float,
    val samples: Int,
    val enrolledAt: Long,
) {
    fun encode(): ByteArray = ByteArrayOutputStream().also { bo ->
        DataOutputStream(bo).use { o ->
            o.writeInt(MAGIC); o.writeInt(VERSION)
            o.writeUTF(model); o.writeInt(samples); o.writeLong(enrolledAt)
            o.writeFloat(threshold); o.writeFloat(meanScore); o.writeFloat(spread)
            o.writeInt(centroid.size); centroid.forEach(o::writeFloat)
        }
    }.toByteArray()

    companion object {
        private const val MAGIC = 0x534B5650 // "SKVP"
        private const val VERSION = 1

        fun decode(bytes: ByteArray): VoicePrint? = runCatching {
            DataInputStream(ByteArrayInputStream(bytes)).use { i ->
                if (i.readInt() != MAGIC || i.readInt() != VERSION) return null
                val model = i.readUTF(); val samples = i.readInt(); val at = i.readLong()
                val t = i.readFloat(); val m = i.readFloat(); val s = i.readFloat()
                val dim = i.readInt()
                if (dim !in 1..4096) return null
                VoicePrint(model, FloatArray(dim) { i.readFloat() }, t, m, s, samples, at)
            }
        }.getOrNull()
    }
}

/** Checks and trims the audio Voice ID looks at (16 kHz mono PCM). Levels use [EnergyGate.levelDb] (one definition). */
object VoiceAudio {
    const val RATE = 16_000
    private const val FRAME = RATE / 50 // 20 ms
    private const val FRAME_MS = 20
    /** A frame louder than this counts as voice. */
    const val VOICED_DB = -42f
    /** The loudest frame must reach this, or the take is too quiet. */
    const val MIN_PEAK_DB = -32f
    /** An enrolment take ("Convict, open YouTube") has at least this much voice … */
    const val MIN_VOICED_MS = 600
    /** … a wake-word clip ("Convict" alone) at least this much. */
    const val WAKE_MIN_VOICED_MS = 300
    /** How much voiced audio an embedding is computed from (enrolment and wake clips alike). */
    const val CLIP_MS = 1_500
    /** More than this share of samples at the rails = clipped (too close / too loud). */
    const val MAX_CLIPPED = 0.01f
    private const val RAIL = 32_000
    private const val PAD_MS = 100

    enum class Problem(val en: String) {
        TOO_QUIET("Too quiet: hold the phone closer and speak up."),
        CLIPPED("Too loud (distorted): hold the phone a little further away."),
        TOO_SHORT("Too short: say the whole phrase, \"Convict, open YouTube\"."),
    }

    data class Stats(val voicedMs: Int, val peakDb: Float, val clipped: Float)

    fun stats(pcm: ShortArray): Stats {
        var voiced = 0; var peak = -120f; var rails = 0
        val frame = ShortArray(FRAME)
        var off = 0
        while (off < pcm.size) {
            val n = minOf(FRAME, pcm.size - off)
            System.arraycopy(pcm, off, frame, 0, n)
            val db = EnergyGate.levelDb(frame, n)
            if (db > VOICED_DB) voiced++
            if (db > peak) peak = db
            off += n
        }
        for (s in pcm) if (s >= RAIL || s <= -RAIL) rails++
        return Stats(voiced * FRAME_MS, peak, if (pcm.isEmpty()) 0f else rails.toFloat() / pcm.size)
    }

    fun problem(pcm: ShortArray, minVoicedMs: Int = MIN_VOICED_MS): Problem? = problem(stats(pcm), minVoicedMs)

    fun problem(s: Stats, minVoicedMs: Int = MIN_VOICED_MS): Problem? = when {
        s.peakDb < MIN_PEAK_DB -> Problem.TOO_QUIET
        s.clipped > MAX_CLIPPED -> Problem.CLIPPED
        s.voicedMs < minVoicedMs -> Problem.TOO_SHORT
        else -> null
    }

    /**
     * The voiced span (first to last voiced frame, plus [PAD_MS] each side), at most [maxMs] long:
     * the end of it when [keepEnd] (the wake word just before the hit), else the start (an enrolment take
     * begins with "Convict"). Empty when nothing is voiced.
     */
    fun trim(pcm: ShortArray, maxMs: Int, keepEnd: Boolean): ShortArray {
        val frames = (pcm.size + FRAME - 1) / FRAME
        val buf = ShortArray(FRAME)
        var first = -1; var last = -1
        for (f in 0 until frames) {
            val off = f * FRAME
            val n = minOf(FRAME, pcm.size - off)
            System.arraycopy(pcm, off, buf, 0, n)
            if (EnergyGate.levelDb(buf, n) > VOICED_DB) { if (first < 0) first = f; last = f }
        }
        if (first < 0) return ShortArray(0)
        val pad = RATE * PAD_MS / 1000
        var start = (first * FRAME - pad).coerceAtLeast(0)
        var end = ((last + 1) * FRAME + pad).coerceAtMost(pcm.size)
        val max = RATE * maxMs / 1000
        if (end - start > max) { if (keepEnd) start = end - max else end = start + max }
        return pcm.copyOfRange(start, end)
    }

    /** PCM16 → the float samples (−1…1) the embedding extractor takes. */
    fun toFloat(pcm: ShortArray): FloatArray = FloatArray(pcm.size) { pcm[it] / 32768f }
}

/**
 * A fixed ring of the latest PCM samples. The wake-word loop writes every frame into it (one array copy,
 * no allocation); only a wake-word hit takes a [snapshot]. Not thread-safe: the audio thread owns it.
 */
class PcmRing(val capacity: Int) {
    private val buf = ShortArray(capacity)
    private var head = 0 // next write position
    var size = 0
        private set

    fun write(src: ShortArray, n: Int) {
        if (n <= 0) return
        var from = 0
        var count = n
        if (count > capacity) { from = count - capacity; count = capacity }
        val first = minOf(count, capacity - head)
        System.arraycopy(src, from, buf, head, first)
        if (count > first) System.arraycopy(src, from + first, buf, 0, count - first)
        head = (head + count) % capacity
        size = minOf(capacity, size + count)
    }

    /** The latest [n] samples (fewer if not that many were written), oldest first. */
    fun snapshot(n: Int): ShortArray {
        val k = minOf(n, size)
        val out = ShortArray(k)
        val start = (head - k + capacity) % capacity
        val first = minOf(k, capacity - start)
        System.arraycopy(buf, start, out, 0, first)
        if (k > first) System.arraycopy(buf, 0, out, first, k - first)
        return out
    }

    fun clear() { head = 0; size = 0 }

    companion object {
        fun forMillis(ms: Int, rate: Int) = PcmRing(rate * ms / 1000)
    }
}
