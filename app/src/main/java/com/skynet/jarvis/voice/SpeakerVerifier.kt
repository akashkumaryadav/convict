/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Perf
import com.skynet.jarvis.core.Prefs
import com.skynet.jarvis.core.ResKind
import com.skynet.jarvis.core.Resources
import com.skynet.jarvis.exec.SpeakerVerdict
import com.skynet.jarvis.exec.VoiceIdMode
import com.skynet.jarvis.exec.VoiceProof
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * FR-41 Voice ID on the phone: sherpa-onnx's speaker-embedding extractor (CAM++ model) on the downloaded
 * engine, the encrypted [VoicePrintStore], and [VoiceId]'s pure scoring. Nothing here touches the
 * network, and no audio is ever written to disk.
 *
 * Battery and memory: nothing runs until a wake-word hit. The model loads on the first check (registered
 * with [Resources] as a MODEL handle, so stop / kill switch / memory pressure unload it) and unloads
 * after [IDLE_UNLOAD_MS] without a check. A check is ~1.5 s of audio through a ~7 M-parameter model:
 * tens of ms on a recent phone, off the main thread and in parallel with the command recognizer.
 */
class SpeakerVerifier(private val ctx: Context, private val prefs: Prefs) {
    private val store = VoicePrintStore(ctx)
    private val lock = Any()
    private var extractor: SpeakerEmbeddingExtractor? = null
    private val model = Resources.slot(ResKind.MODEL, "voice id")
    private val main = Handler(Looper.getMainLooper())
    private val idleUnload = Runnable { unload("idle") }

    /** Loaded once, off the main thread ([warm]); then kept in sync by [save]/[delete]. */
    @Volatile private var print: VoicePrint? = null
    @Volatile private var loaded = false
    /** The engine refused to run the model (no speaker symbols, wrong ABI, corrupt model): don't retry. */
    @Volatile private var broken: String? = null

    var mode: VoiceIdMode
        get() = prefs.voiceIdMode
        set(v) { prefs.voiceIdMode = v }

    val engineInstalled: Boolean get() = NeuralVoice.engineInstalled(ctx)
    val modelInstalled: Boolean get() = modelFile(ctx).isFile
    val ready: Boolean get() = engineInstalled && modelInstalled && broken == null
    val brokenReason: String? get() = broken

    /** Your voiceprint, if you enrolled with the current model. */
    val voicePrint: VoicePrint? get() = print?.takeIf { it.model == MODEL_ID }

    /** The wake word should keep its audio: you enrolled and Voice ID isn't off. Cached: main-thread safe. */
    val active: Boolean get() = mode != VoiceIdMode.OFF && voicePrint != null

    /** Reads the voiceprint from disk. IO thread. */
    fun warm() {
        if (loaded) return
        print = store.load()
        loaded = true
    }

    /**
     * The proof for one wake-word session, or null when Voice ID doesn't apply (off, not enrolled, no
     * wake audio, e.g. the Talk button). Everything: the check starts now, alongside the recognizer.
     * Sensitive only: it runs only if a request needs it.
     */
    fun proofFor(wakeAudio: ShortArray?, scope: CoroutineScope): VoiceProof? {
        val m = mode
        val p = voicePrint ?: return null
        if (m == VoiceIdMode.OFF || wakeAudio == null) return null
        val run: suspend () -> SpeakerVerdict = {
            withContext(Dispatchers.Default) {
                withTimeoutOrNull(VERIFY_TIMEOUT_MS) { verify(p, wakeAudio).verdict } ?: SpeakerVerdict.UNSURE
            }
        }
        // Everything: started now (finishes on its own in ~100 ms). Sensitive only: no job at all until asked.
        val check: suspend () -> SpeakerVerdict = if (m == VoiceIdMode.EVERYTHING) scope.async { run() }.let { d -> { d.await() } } else run
        return VoiceProof(m, onRefused = { what ->
            Audit.suspicious(Category.MICROPHONE, "Voice ID: voice not recognised, request refused", what)
        }, check = check)
    }

    /** Scores a clip against your voiceprint (Setup → Test, and every wake-word check). Off the main thread. */
    fun verify(p: VoicePrint, pcm: ShortArray, fromWakeWord: Boolean = true): VoiceId.Check {
        val t0 = SystemClock.elapsedRealtime()
        val clip = VoiceAudio.trim(pcm, VoiceAudio.CLIP_MS, keepEnd = fromWakeWord)
        val problem = VoiceAudio.problem(clip, if (fromWakeWord) VoiceAudio.WAKE_MIN_VOICED_MS else VoiceAudio.MIN_VOICED_MS)
        val emb = if (problem == null) embed(clip) else null
        val c = VoiceId.judge(p, emb, problem)
        val ms = SystemClock.elapsedRealtime() - t0
        Perf.span("voice id", ms, "%.2f vs %.2f → %s".format(c.score, c.threshold, c.verdict))
        DebugLog.log("VOICE", "voice id: ${c.verdict} (score ${"%.2f".format(c.score)}, threshold ${"%.2f".format(c.threshold)}" +
            "${problem?.let { ", ${it.name.lowercase()}" } ?: ""}, $ms ms)")
        return c
    }

    sealed interface Take {
        data class Ok(val embedding: FloatArray) : Take
        data class Rejected(val problem: VoiceAudio.Problem) : Take
        data class Failed(val why: String) : Take
    }

    /** One enrolment take: quality check, then its embedding. Off the main thread. */
    fun enrolTake(pcm: ShortArray): Take {
        VoiceAudio.problem(pcm)?.let { return Take.Rejected(it) }
        val clip = VoiceAudio.trim(pcm, VoiceAudio.CLIP_MS, keepEnd = false)
        return embed(clip)?.let { Take.Ok(it) } ?: Take.Failed(broken ?: "The speaker model couldn't run.")
    }

    fun save(p: VoicePrint) {
        store.save(p)
        print = p
        loaded = true
        Audit.record(Category.MICROPHONE, "Voice ID: voiceprint saved on this phone", "${p.samples} takes", dedupeMs = 0)
    }

    fun delete() {
        store.delete()
        print = null
        loaded = true
        Audit.record(Category.MICROPHONE, "Voice ID: voiceprint deleted", dedupeMs = 0)
    }

    /** The model file was replaced or removed. */
    fun modelChanged() {
        broken = null
        unload("model changed")
    }

    /** 16 kHz PCM → embedding, or null if the engine / model can't run. */
    private fun embed(pcm: ShortArray): FloatArray? = synchronized(lock) {
        val e = extractor() ?: return null
        main.removeCallbacks(idleUnload)
        try {
            val s = e.createStream()
            try {
                s.acceptWaveform(VoiceAudio.toFloat(pcm), VoiceAudio.RATE)
                s.inputFinished()
                if (!e.isReady(s)) null else e.compute(s)
            } finally {
                s.release()
            }
        } catch (t: Throwable) {
            DebugLog.log("VOICE", "voice id embedding failed: ${t.message}")
            null
        } finally {
            main.postDelayed(idleUnload, IDLE_UNLOAD_MS)
        }
    }

    private fun extractor(): SpeakerEmbeddingExtractor? {
        extractor?.let { return it }
        if (broken != null) return null
        val f = modelFile(ctx).takeIf { it.isFile } ?: return null
        if (!NeuralVoice.loadNative(ctx)) return null
        return try {
            val t0 = SystemClock.elapsedRealtime()
            SpeakerEmbeddingExtractor(config = SpeakerEmbeddingExtractorConfig(model = f.absolutePath, numThreads = 2))
                .also {
                    extractor = it
                    model.acquire { unload("released") }
                    DebugLog.log("VOICE", "voice id model loaded in ${SystemClock.elapsedRealtime() - t0} ms (dim ${it.dim()})")
                }
        } catch (t: Throwable) { // UnsatisfiedLinkError: this engine build has no speaker-embedding support
            broken = if (t is UnsatisfiedLinkError) "The voice engine on this phone has no speaker-ID support." else "The speaker model couldn't load."
            DebugLog.log("VOICE", "voice id unavailable: ${t.javaClass.simpleName}: ${t.message}")
            null
        }
    }

    private fun unload(why: String) {
        main.removeCallbacks(idleUnload)
        val e = synchronized(lock) { extractor.also { extractor = null } } ?: return
        runCatching { e.release() }
        model.release()
        DebugLog.log("VOICE", "voice id model unloaded ($why)")
    }

    companion object {
        /** Voiceprints made with another model don't count (re-enrol). */
        const val MODEL_ID = "campplus-voxceleb-16k"
        const val IDLE_UNLOAD_MS = 2 * 60_000L
        const val VERIFY_TIMEOUT_MS = 3_000L
        /** How much audio the wake word hands over (trimmed to the voiced ~1.5 s before scoring). */
        const val WAKE_AUDIO_MS = 3_000
        const val TAKE_MS = 3_000L

        /** Internal storage: never shared storage. */
        fun modelFile(ctx: Context) = File(ctx.filesDir, "voiceid/campplus.onnx")
    }
}

/**
 * Records one Voice ID take (enrolment / test) with its own AudioRecord, reporting the level so the card
 * can draw a meter. The wake word is held off meanwhile; the mic is registered in [Resources] and the
 * access log expects it, so the take isn't reported as unexplained microphone use.
 */
object VoiceTakeRecorder {
    private const val FEATURE = "Voice ID"

    @SuppressLint("MissingPermission") // RECORD_AUDIO is part of setup; a failure is reported
    suspend fun record(ms: Long, onLevel: (Float) -> Unit): ShortArray? = withContext(Dispatchers.IO) {
        JarvisService.pauseWakeWord(FEATURE)
        val mic = Resources.slot(ResKind.MIC, "voice id take")
        var ar: AudioRecord? = null
        try {
            delay(350) // the wake-word loop releases the mic
            val rate = VoiceAudio.RATE
            val frame = rate / 20
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            Audit.expect(Category.MICROPHONE, FEATURE)
            mic.acquire(budgetMs = 30_000)
            ar = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, frame * 2 * 8))
            if (ar.state != AudioRecord.STATE_INITIALIZED) return@withContext null
            val out = ShortArray((rate * ms / 1000).toInt())
            ar.startRecording()
            var off = 0
            val buf = ShortArray(frame)
            while (off < out.size) {
                val n = ar.read(buf, 0, minOf(frame, out.size - off))
                if (n <= 0) break
                System.arraycopy(buf, 0, out, off, n)
                off += n
                onLevel(EnergyGate.levelDb(buf, n))
            }
            out.copyOf(off)
        } catch (t: Throwable) {
            DebugLog.log("VOICE", "voice id take failed: ${t.message}")
            null
        } finally {
            runCatching { ar?.stop() }
            runCatching { ar?.release() }
            mic.release()
            Audit.unexpect(Category.MICROPHONE, FEATURE)
            JarvisService.resumeWakeWord(FEATURE)
        }
    }
}
