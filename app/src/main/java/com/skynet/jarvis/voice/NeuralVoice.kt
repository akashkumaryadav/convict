/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Perf
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Neural on-device voice: Piper (VITS) models run by sherpa-onnx, played through an AudioTrack.
 * Synthesis is per sentence, so the first sentence plays while the next is being generated.
 * Nothing touches the network. The native engine ([engineFile], arm64) and the voices ([dir]) are
 * downloaded with consent by ModelManager; the engine is not bundled in the APK because it contains
 * espeak-ng (GPL-3.0), which Piper needs to turn text into phonemes.
 * Any failure (engine or model missing, wrong ABI, bad model) → [speak] returns false and Speaker
 * falls back to the system voice.
 */
class NeuralVoice(private val ctx: Context) {
    private val engines = ConcurrentHashMap<String, OfflineTts>()
    private val broken = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var stopped = false
    @Volatile private var track: AudioTrack? = null
    private val lock = Any()

    fun installed(lang: String): Boolean = engineInstalled(ctx) && files(lang) != null && lang !in broken

    /** Display name of the installed voice ("Neural voice · English (Amy…)"), or null. */
    fun name(lang: String): String? = File(dir(ctx, lang), NAME_FILE).takeIf { it.exists() }?.readText()?.trim()

    /** Loads the model(s) and runs one tiny synthesis so the first real reply starts fast. */
    fun warmUp() {
        for (lang in LANGS) if (installed(lang)) runCatching {
            val t0 = SystemClock.elapsedRealtime()
            val e = engine(lang)
            synchronized(lock) { e?.generate(if (lang == "hi") "नमस्ते" else "Hi.", 0, 1f) } // one synthesis at a time
            DebugLog.log("VOICE", "neural $lang warmed up in ${SystemClock.elapsedRealtime() - t0} ms")
        }.onFailure { DebugLog.log("VOICE", "neural $lang warm-up failed: ${it.message}") }
    }

    /** Drops a loaded model (it was replaced or deleted). */
    fun unload(lang: String) {
        broken -= lang
        engines.remove(lang)?.let { runCatching { it.release() } }
    }

    /**
     * Speaks [text] to completion (blocking — call off the main thread).
     * @return false if the neural voice couldn't speak (the caller falls back to the system voice).
     */
    fun speak(text: String, lang: String, rate: Float): Boolean {
        val tts = engine(lang) ?: return false
        stopped = false
        val t0 = SystemClock.elapsedRealtime()
        var frames = 0L
        var first = true
        val out = try {
            synchronized(lock) {
                val sr = tts.sampleRate()
                val at = audioTrack(sr)
                at.play()
                // An explicit object, not a lambda: the native side calls invoke([F)Ljava/lang/Integer;,
                // which Kotlin 2 / D8 lambdas don't have (they only get the erased invoke(Object)).
                val sink = object : (FloatArray) -> Int {
                    override fun invoke(samples: FloatArray): Int {
                        if (stopped) return 0
                        if (first) {
                            first = false
                            Perf.span("tts first audio", SystemClock.elapsedRealtime() - t0, "neural $lang · ${text.length} chars")
                        }
                        var off = 0
                        while (off < samples.size && !stopped) {
                            val n = at.write(samples, off, samples.size - off, AudioTrack.WRITE_BLOCKING)
                            if (n <= 0) break
                            off += n
                        }
                        frames += off
                        return if (stopped) 0 else 1
                    }
                }
                // The first clause is synthesised on its own so audio starts sooner; the rest is generated
                // while it plays (the track buffers ~2 s, so there is no gap).
                for (chunk in chunks(text)) {
                    if (stopped) break
                    tts.generateWithCallback(chunk, 0, rate.coerceIn(0.6f, 1.6f), sink)
                }
                drain(at, frames, sr)
                com.skynet.jarvis.core.Power.span(com.skynet.jarvis.core.PowerFeature.NEURAL_TTS, SystemClock.elapsedRealtime() - t0)
                true
            }
        } catch (t: Throwable) {
            DebugLog.log("VOICE", "neural $lang failed: ${t.message} — using the system voice")
            false
        }
        return out
    }

    /** Stops mid-sentence. */
    fun stop() {
        stopped = true
        track?.let { runCatching { it.pause(); it.flush() } }
    }

    /** Waits until everything written has actually been played (or [stop]). */
    private fun drain(at: AudioTrack, frames: Long, sr: Int) {
        val deadline = SystemClock.elapsedRealtime() + frames * 1000 / sr + 1_500
        while (!stopped && SystemClock.elapsedRealtime() < deadline) {
            val head = at.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            if (head >= frames) break
            Thread.sleep(15)
        }
        runCatching { at.pause(); at.flush() }
        // The head position counts from the track's creation; recreate per utterance to keep it simple.
        runCatching { at.release() }
        track = null
    }

    private fun audioTrack(sr: Int): AudioTrack {
        val min = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sr)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(min, sr * 4 * 2)) // ~2 s: the next clause is synthesised while this plays
            .build()
            .also {
                // Start playing as soon as ~20 ms are written, not when the whole buffer is full.
                runCatching { it.setStartThresholdInFrames(maxOf(sr / 50, 1)) }
                track = it
            }
    }

    private fun engine(lang: String): OfflineTts? {
        engines[lang]?.let { return it }
        if (lang in broken) return null
        val f = files(lang) ?: return null
        if (!loadNative(ctx)) { broken += lang; return null }
        return synchronized(engines) {
            engines[lang] ?: try {
                val t0 = SystemClock.elapsedRealtime()
                val cfg = OfflineTtsConfig(
                    model = OfflineTtsModelConfig(
                        vits = OfflineTtsVitsModelConfig(
                            model = f.model.path, tokens = f.tokens.path, dataDir = f.espeak.path,
                        ),
                        numThreads = 4,
                        debug = false,
                        provider = "cpu",
                    ),
                    maxNumSentences = 1,
                )
                OfflineTts(config = cfg).also {
                    engines[lang] = it
                    DebugLog.log("VOICE", "neural $lang loaded in ${SystemClock.elapsedRealtime() - t0} ms (${it.sampleRate()} Hz)")
                }
            } catch (t: Throwable) { // UnsatisfiedLinkError on a non-arm64 device, corrupt model…
                broken += lang
                DebugLog.log("VOICE", "neural $lang unavailable: ${t.message}")
                null
            }
        }
    }

    private data class Files(val model: File, val tokens: File, val espeak: File)

    private fun files(lang: String): Files? {
        val d = dir(ctx, lang)
        val model = d.listFiles()?.firstOrNull { it.isFile && it.name.endsWith(".onnx") } ?: return null
        val tokens = File(d, "tokens.txt").takeIf { it.isFile } ?: return null
        val espeak = File(d, "espeak-ng-data").takeIf { it.isDirectory } ?: return null
        return Files(model, tokens, espeak)
    }

    companion object {
        val LANGS = listOf("en", "hi")

        /**
         * Splits off the first phrase so the first audio is ready sooner; the rest is synthesised while it
         * plays. "Sure, opening YouTube." → "Sure," + "opening YouTube."; a long English clause without a
         * comma breaks before a preposition ("Searching for mkbhd" + "on YouTube."). Sentence splitting is
         * the engine's job.
         */
        fun chunks(text: String): List<String> {
            val t = text.trim()
            val sentenceEnd = t.indexOfFirst { it == '.' || it == '?' || it == '!' || it == '।' }.let { if (it < 0) t.length else it }
            val comma = t.indexOfFirst { it == ',' || it == '—' }
            if (comma in 1 until sentenceEnd) {
                val head = t.substring(0, comma + 1).trim()
                val tail = t.substring(comma + 1).trim()
                return if (head.length >= 2 && tail.count { it == ' ' } >= 1) listOf(head, tail) else listOf(t)
            }
            if (sentenceEnd >= LONG_CLAUSE) {
                val m = PHRASE_BREAK.findAll(t.substring(0, sentenceEnd)).lastOrNull { it.range.first >= 12 }
                if (m != null) return listOf(t.substring(0, m.range.first).trim(), t.substring(m.range.first).trim())
            }
            return listOf(t)
        }

        private const val LONG_CLAUSE = 28
        private val PHRASE_BREAK = Regex(" (?=(on|in|to|for|from|with|at) )")

        const val NAME_FILE = "voice-name.txt"
        @Volatile private var nativeLoaded = false

        /** The downloaded sherpa-onnx JNI library. Internal storage: native code can't load from shared storage. */
        fun engineFile(ctx: Context): File = File(ctx.filesDir, "tts-engine/libsherpa-onnx-jni.so")

        fun engineInstalled(ctx: Context) = engineFile(ctx).isFile

        /** Loads the engine once per process. */
        @Synchronized fun loadNative(ctx: Context): Boolean {
            if (nativeLoaded) return true
            if (!android.os.Build.SUPPORTED_ABIS.contains("arm64-v8a")) return false
            val f = engineFile(ctx).takeIf { it.isFile } ?: return false
            return try {
                System.load(f.absolutePath)
                nativeLoaded = true
                true
            } catch (t: Throwable) {
                DebugLog.log("VOICE", "neural engine failed to load: ${t.message}")
                false
            }
        }

        /** Where the installed Piper voice for [lang] lives. */
        fun dir(ctx: Context, lang: String): File = File(ctx.getExternalFilesDir("models"), "tts/$lang")
    }
}
