/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import com.skynet.jarvis.exec.SpeakerVerdict
import com.skynet.jarvis.exec.VoiceIdMode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** FR-41: Voice ID's pure core, with fake embeddings (no model, no mic). */
class VoiceIdTest {
    private val dim = 16
    private val rnd = Random(41)

    /** A unit "speaker direction" and noisy takes around it ([noise] = how much each take wobbles). */
    private fun speaker(seed: Int) = Random(seed).let { r -> FloatArray(dim) { r.nextFloat() * 2 - 1 } }.let(VoiceId::normalize)
    private fun take(s: FloatArray, noise: Float) = FloatArray(dim) { s[it] + (rnd.nextFloat() * 2 - 1) * noise }
    private fun takes(s: FloatArray, n: Int, noise: Float) = List(n) { take(s, noise) }

    private val owner = speaker(1)
    private val stranger = speaker(2)

    // ── enrolment: how many takes ──

    @Test fun needsAtLeastThreeTakes() {
        val r = VoiceId.enrol(takes(owner, 2, 0.1f), "m", 0)
        assertTrue(r is VoiceId.Enrolment.NeedMore)
        assertEquals(1, (r as VoiceId.Enrolment.NeedMore).missing)
    }

    @Test fun threeToFiveTakesMakeAVoicePrint() {
        for (n in 3..5) {
            val r = VoiceId.enrol(takes(owner, n, 0.1f), "m", 7)
            val p = (r as VoiceId.Enrolment.Ok).print
            assertEquals(n, p.samples)
            assertEquals("m", p.model)
            assertEquals(7L, p.enrolledAt)
            assertEquals(1f, norm(p.centroid), 1e-4f)
        }
    }

    @Test fun usesAtMostFiveTakes() {
        val p = (VoiceId.enrol(takes(owner, 7, 0.1f), "m", 0) as VoiceId.Enrolment.Ok).print
        assertEquals(VoiceId.MAX_SAMPLES, p.samples)
    }

    @Test fun aTakeThatDoesNotMatchTheOthersIsRejected() {
        val list = takes(owner, 3, 0.05f) + listOf(stranger) + takes(owner, 1, 0.05f)
        val r = VoiceId.enrol(list, "m", 0)
        assertEquals(VoiceId.Enrolment.Inconsistent(3), r)
    }

    @Test fun embeddingsOfDifferentSizesAreRejected() {
        val r = VoiceId.enrol(takes(owner, 2, 0.1f) + listOf(FloatArray(8) { 1f }), "m", 0)
        assertTrue(r is VoiceId.Enrolment.Invalid)
    }

    // ── enrolment: the audio of each take ──

    private fun tone(ms: Int, amp: Double, rate: Int = VoiceAudio.RATE) =
        ShortArray(rate * ms / 1000) { (amp * 32767 * sin(2 * PI * 220 * it / rate)).toInt().toShort() }

    private fun silence(ms: Int) = ShortArray(VoiceAudio.RATE * ms / 1000) { ((rnd.nextFloat() - 0.5f) * 20).toInt().toShort() }

    @Test fun aGoodTakePasses() {
        assertNull(VoiceAudio.problem(silence(200) + tone(1200, 0.3) + silence(300)))
    }

    @Test fun tooQuietIsRejected() {
        assertEquals(VoiceAudio.Problem.TOO_QUIET, VoiceAudio.problem(tone(1500, 0.004)))
    }

    @Test fun tooShortIsRejected() {
        assertEquals(VoiceAudio.Problem.TOO_SHORT, VoiceAudio.problem(silence(800) + tone(300, 0.3) + silence(800)))
    }

    @Test fun clippedIsRejected() {
        // A sine driven 1.6× past full scale and hard-limited: a large share of samples sit at the rails.
        val hard = ShortArray(VoiceAudio.RATE * 3 / 2) { i ->
            val v = 1.6 * 32767 * sin(2 * PI * 220 * i / VoiceAudio.RATE)
            v.coerceIn(-32768.0, 32767.0).toInt().toShort()
        }
        assertEquals(VoiceAudio.Problem.CLIPPED, VoiceAudio.problem(hard))
    }

    @Test fun trimKeepsTheVoicedPartWithALittlePadding() {
        val pcm = silence(1000) + tone(800, 0.3) + silence(1000)
        val t = VoiceAudio.trim(pcm, maxMs = 1500, keepEnd = true)
        val ms = t.size * 1000 / VoiceAudio.RATE
        assertTrue("got $ms ms", ms in 800..1100)
    }

    @Test fun trimCapsTheLengthFromTheRightEnd() {
        val pcm = tone(3000, 0.3)
        assertEquals(VoiceAudio.RATE * 3 / 2, VoiceAudio.trim(pcm, maxMs = 1500, keepEnd = true).size)
        assertEquals(VoiceAudio.RATE * 3 / 2, VoiceAudio.trim(pcm, maxMs = 1500, keepEnd = false).size)
        // keepEnd = true takes the last 1.5 s (just before the wake hit), false the first (the start of the phrase)
        val ramp = ShortArray(VoiceAudio.RATE * 3) { (if (it < VoiceAudio.RATE * 3 / 2) 8000 else -8000).toShort() }
        assertTrue(VoiceAudio.trim(ramp, 1500, keepEnd = true).all { it < 0 })
        assertTrue(VoiceAudio.trim(ramp, 1500, keepEnd = false).all { it > 0 })
    }

    @Test fun trimOfPureSilenceIsEmpty() {
        assertEquals(0, VoiceAudio.trim(silence(1500), 1500, keepEnd = true).size)
    }

    // ── calibration ──

    @Test fun thresholdFollowsTheSpreadWithinFloorAndCeiling() {
        val tight = VoiceId.calibrate(mean = 0.85f, spread = 0.02f)
        val loose = VoiceId.calibrate(mean = 0.85f, spread = 0.08f)
        assertTrue("a consistent voice gets a stricter threshold", tight > loose)
        assertEquals(VoiceId.CEILING, VoiceId.calibrate(0.99f, 0f), 1e-6f)
        assertEquals(VoiceId.FLOOR, VoiceId.calibrate(0.30f, 0.2f), 1e-6f)
        assertEquals(0.85f - VoiceId.K * 0.05f - VoiceId.MARGIN, VoiceId.calibrate(0.85f, 0.05f), 1e-6f)
    }

    @Test fun enrolmentCalibratesFromLeaveOneOutScores() {
        val p = (VoiceId.enrol(takes(owner, 4, 0.15f), "m", 0) as VoiceId.Enrolment.Ok).print
        assertTrue(p.meanScore in 0f..1f)
        assertTrue(p.spread >= 0f)
        assertEquals(VoiceId.calibrate(p.meanScore, p.spread), p.threshold, 1e-6f)
        assertTrue(p.threshold in VoiceId.FLOOR..VoiceId.CEILING)
    }

    // ── scoring and verdicts ──

    @Test fun cosineBasics() {
        val a = floatArrayOf(1f, 0f); val b = floatArrayOf(0f, 1f)
        assertEquals(1f, VoiceId.cosine(a, a), 1e-6f)
        assertEquals(0f, VoiceId.cosine(a, b), 1e-6f)
        assertEquals(-1f, VoiceId.cosine(a, floatArrayOf(-2f, 0f)), 1e-6f)
        assertEquals(0f, VoiceId.cosine(a, floatArrayOf(0f, 0f)), 1e-6f) // never NaN
    }

    @Test fun verdictBands() {
        val t = 0.55f
        assertEquals(SpeakerVerdict.OWNER, VoiceId.verdict(0.55f, t))
        assertEquals(SpeakerVerdict.OWNER, VoiceId.verdict(0.90f, t))
        assertEquals(SpeakerVerdict.UNSURE, VoiceId.verdict(0.54f, t))
        assertEquals(SpeakerVerdict.UNSURE, VoiceId.verdict(t - VoiceId.BAND, t))
        assertEquals(SpeakerVerdict.OTHER, VoiceId.verdict(t - VoiceId.BAND - 0.01f, t))
        assertEquals(SpeakerVerdict.UNSURE, VoiceId.verdict(Float.NaN, t))
    }

    @Test fun ownerIsRecognisedAndAStrangerIsNot() {
        val p = (VoiceId.enrol(takes(owner, 4, 0.12f), "m", 0) as VoiceId.Enrolment.Ok).print
        assertEquals(SpeakerVerdict.OWNER, VoiceId.check(p, take(owner, 0.12f)).verdict)
        assertEquals(SpeakerVerdict.OTHER, VoiceId.check(p, stranger).verdict)
    }

    @Test fun badWakeAudioIsUnsureNeverOther() {
        val p = (VoiceId.enrol(takes(owner, 3, 0.1f), "m", 0) as VoiceId.Enrolment.Ok).print
        assertEquals(SpeakerVerdict.UNSURE, VoiceId.judge(p, null, VoiceAudio.Problem.TOO_SHORT).verdict)
        assertEquals(SpeakerVerdict.UNSURE, VoiceId.judge(p, null, null).verdict) // engine failed
        assertEquals(SpeakerVerdict.UNSURE, VoiceId.judge(p, stranger, VoiceAudio.Problem.TOO_QUIET).verdict)
        assertEquals(SpeakerVerdict.UNSURE, VoiceId.judge(p, FloatArray(3), null).verdict) // wrong model
    }

    // ── modes ──

    @Test fun modesDefaultToSensitiveOnly() {
        assertEquals(VoiceIdMode.SENSITIVE, VoiceIdMode.DEFAULT)
        assertEquals(VoiceIdMode.SENSITIVE, VoiceIdMode.of(null))
        assertEquals(VoiceIdMode.SENSITIVE, VoiceIdMode.of("garbage"))
        assertEquals(VoiceIdMode.OFF, VoiceIdMode.of("OFF"))
        assertEquals(VoiceIdMode.EVERYTHING, VoiceIdMode.of("EVERYTHING"))
    }

    // ── storage format (the bytes the Keystore adapter encrypts) ──

    @Test fun voicePrintRoundTrips() {
        val p = (VoiceId.enrol(takes(owner, 5, 0.1f), "campplus", 123L) as VoiceId.Enrolment.Ok).print
        val q = VoicePrint.decode(p.encode())!!
        assertEquals(p.model, q.model)
        assertEquals(p.samples, q.samples)
        assertEquals(p.enrolledAt, q.enrolledAt)
        assertEquals(p.threshold, q.threshold, 0f)
        assertEquals(p.meanScore, q.meanScore, 0f)
        assertEquals(p.spread, q.spread, 0f)
        assertArrayEquals(p.centroid, q.centroid, 0f)
    }

    @Test fun corruptBytesDecodeToNull() {
        assertNull(VoicePrint.decode(byteArrayOf(1, 2, 3)))
        assertNull(VoicePrint.decode(ByteArray(0)))
    }

    // ── the model download fails closed until its checksum is pinned ──

    @Test fun anUnpinnedModelThatMustBePinnedIsNeverDownloaded() {
        val unpinned = com.skynet.jarvis.models.ModelOption("x", com.skynet.jarvis.models.ModelKind.VOICE_ID, "X", "https://github.com/x", 1, false, pinRequired = true)
        assertTrue(unpinned.integrityProblem != null)
        assertNull(unpinned.copy(sha256 = "ab".repeat(32)).integrityProblem)
        assertTrue(com.skynet.jarvis.models.ModelCatalog.voiceId.pinRequired)
        assertEquals(com.skynet.jarvis.models.ModelCatalog.VOICE_ID_SHA256.isBlank(), com.skynet.jarvis.models.ModelCatalog.voiceId.integrityProblem != null)
    }

    private fun norm(v: FloatArray) = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
}
