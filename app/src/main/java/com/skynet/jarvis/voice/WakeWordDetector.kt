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
import android.util.Log
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Perf
import com.skynet.jarvis.core.ResKind
import com.skynet.jarvis.core.Resources
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicLong

/**
 * Always-on, offline wake word: "Convict".
 *
 * Uses Vosk with a 2-word grammar (["convict", "[unk]"]) — everything that isn't
 * "convict" is absorbed by [unk], which makes this a cheap keyword spotter.
 * Model: vosk-model-small-en-in (Indian English, ~36 MB) unzipped to
 *   /sdcard/Android/data/com.skynet.jarvis/files/models/vosk/
 *
 * Battery: instead of Vosk's SpeechService (which decodes every audio frame), Skynet reads the
 * mic itself in 50 ms frames and runs an [EnergyGate] first: only frames louder than the room's
 * noise floor (plus 300 ms of pre-roll) reach the Vosk decoder. In a quiet room that skips most
 * of the decoding work. The mic itself stays open while started (it's the cheap part).
 *
 * Audit.expect/unexpect(MICROPHONE, "Wake word") brackets exactly the time the mic is open, and so
 * does a sticky MIC handle in [Resources] (a stop leaves it; the kill switch closes it).
 *
 * FR-41: with [keepAudio] on (Voice ID enrolled and not off), every frame read is also copied into a
 * fixed [PcmRing] (one array copy, no allocation); only a hit takes a snapshot, handed to [onWake]
 * for the speaker check. The audio stays in memory and is dropped after the check.
 */
class WakeWordDetector(private val ctx: Context, private val onWake: (wakeAudio: ShortArray?) -> Unit) {
    /** Keep the last [SpeakerVerifier.WAKE_AUDIO_MS] of audio for Voice ID. Read when the mic opens. */
    @Volatile var keepAudio = false

    private var model: Model? = null
    private var loop: Loop? = null
    private var lastWake = 0L
    private val main = Handler(Looper.getMainLooper())
    private val mic = Resources.slot(ResKind.MIC, "wake word")

    val modelDir: File get() = File(ctx.getExternalFilesDir("models"), "vosk")
    val modelPresent: Boolean get() = File(modelDir, "am").exists() || File(modelDir, "conf").exists()
    val listening: Boolean get() = loop != null

    /** Loads the model (slow, ~1s). Call off the main thread. */
    fun prepare(): Boolean {
        if (model != null) return true
        if (!modelPresent) return false
        return runCatching { model = Model(modelDir.absolutePath) }
            .onFailure { Log.e("Skynet", "Vosk model load failed", it) }
            .isSuccess
    }

    /** Main thread. Opens the mic and starts spotting. No-op if already listening or model not loaded. */
    fun start() {
        if (loop != null) return
        val m = model ?: return
        runCatching {
            val rec = Recognizer(m, RATE.toFloat(), """["$WORD", "[unk]"]""")
            Audit.expect(Category.MICROPHONE, "Wake word")
            loop = Loop(rec).also { it.start() }
            mic.acquire(budgetMs = null, sticky = true) { main.post { stop() } }
        }.onFailure {
            Log.e("Skynet", "wake word start failed", it)
            if (loop == null) Audit.unexpect(Category.MICROPHONE, "Wake word")
        }
    }

    /** Main thread. Closes the mic (waits briefly for the audio thread to release it). */
    fun stop() {
        val l = loop ?: return
        loop = null
        l.running = false
        if (Thread.currentThread() !== l) runCatching { l.join(600) }
        mic.release()
        Audit.unexpect(Category.MICROPHONE, "Wake word")
    }

    fun release() {
        stop()
        model?.close()
        model = null
    }

    private fun heard(text: String?, field: String): Boolean {
        if (text.isNullOrEmpty()) return false
        val words = runCatching { JSONObject(text).optString(field) }.getOrNull() ?: return false
        return words.split(' ').any { it == WORD }
    }

    /** Called on the audio thread when the word was heard. */
    private fun detected(l: Loop, field: String) {
        l.running = false // stop decoding right away; the mic closes when the thread exits
        val audio = l.ring?.let { it.snapshot(it.capacity).also { _ -> it.clear() } }
        main.post {
            if (loop !== l) return@post
            val now = SystemClock.uptimeMillis()
            if (now - lastWake < 2000) { stop(); start(); return@post }
            lastWake = now
            Perf.begin("wake word ($field)")
            DebugLog.log("VOICE", "wake word \"$WORD\" heard ($field)")
            stop() // release the mic for the command recognizer
            onWake(audio)
        }
    }

    private inner class Loop(private val rec: Recognizer) : Thread("wake-word") {
        @Volatile var running = true
        val ring: PcmRing? = if (keepAudio) PcmRing.forMillis(SpeakerVerifier.WAKE_AUDIO_MS, RATE) else null

        @SuppressLint("MissingPermission") // RECORD_AUDIO is checked by the caller's setup flow; failure is handled
        override fun run() {
            val frame = RATE / 20 // 50 ms
            val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            var ar: AudioRecord? = null
            try {
                ar = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, frame * 2 * 8))
                if (ar.state != AudioRecord.STATE_INITIALIZED) error("AudioRecord not initialized (mic busy?)")
                ar.startRecording()
                val gate = EnergyGate()
                val preRoll = ArrayDeque<ShortArray>()
                var buf = ShortArray(frame)
                while (running) {
                    val n = ar.read(buf, 0, frame)
                    if (n < 0) error("AudioRecord.read = $n")
                    if (n == 0) continue
                    ring?.write(buf, n)
                    framesTotal.incrementAndGet()
                    when (gate.offer(EnergyGate.levelDb(buf, n))) {
                        EnergyGate.Decision.SKIP -> {
                            preRoll.addLast(buf)
                            buf = if (preRoll.size > gate.preRollFrames) preRoll.removeFirst() else ShortArray(frame)
                        }
                        EnergyGate.Decision.START -> {
                            while (preRoll.isNotEmpty() && running) feed(preRoll.removeFirst())
                            feed(buf)
                        }
                        EnergyGate.Decision.FEED -> feed(buf)
                        EnergyGate.Decision.END -> if (heard(rec.finalResult, "text")) detected(this, "text") // also resets
                    }
                }
            } catch (t: Throwable) {
                Log.e("Skynet", "wake word audio failed", t)
                DebugLog.log("VOICE", "wake word stopped: ${t.message}")
                val me = this
                main.post { if (loop === me) stop() }
            } finally {
                runCatching { ar?.stop() }
                runCatching { ar?.release() }
                runCatching { rec.close() }
            }
        }

        private fun feed(b: ShortArray) {
            if (!running) return
            framesDecoded.incrementAndGet()
            if (rec.acceptWaveForm(b, b.size)) {
                if (heard(rec.result, "text")) detected(this, "text")
            } else if (heard(rec.partialResult, "partial")) detected(this, "partial")
        }
    }

    companion object {
        const val WORD = "convict"
        private const val RATE = 16000

        /** Since process start: how many mic frames were heard vs. actually decoded (Setup → Battery). */
        val framesTotal = AtomicLong()
        val framesDecoded = AtomicLong()
    }
}
