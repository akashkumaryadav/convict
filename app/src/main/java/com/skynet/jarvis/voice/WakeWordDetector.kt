/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Perf
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File

/**
 * Always-on, offline wake word: "Convict".
 *
 * Uses Vosk with a 2-word grammar (["convict", "[unk]"]) — everything that isn't
 * "convict" is absorbed by [unk], which makes this a cheap keyword spotter.
 * Model: vosk-model-small-en-in (Indian English, ~36 MB) unzipped to
 *   /sdcard/Android/data/com.skynet.jarvis/files/models/vosk/
 *
 * If you later train a dedicated openWakeWord model, implement the same start/stop API.
 */
class WakeWordDetector(private val ctx: Context, private val onWake: () -> Unit) : RecognitionListener {

    private var model: Model? = null
    private var service: SpeechService? = null
    private var lastWake = 0L

    val modelDir: File get() = File(ctx.getExternalFilesDir("models"), "vosk")
    val modelPresent: Boolean get() = File(modelDir, "am").exists() || File(modelDir, "conf").exists()

    /** Loads the model (slow, ~1s). Call off the main thread. */
    fun prepare(): Boolean {
        if (model != null) return true
        if (!modelPresent) return false
        return runCatching { model = Model(modelDir.absolutePath) }
            .onFailure { Log.e("Skynet", "Vosk model load failed", it) }
            .isSuccess
    }

    fun start() {
        if (service != null) return
        val m = model ?: return
        runCatching {
            val rec = Recognizer(m, 16000f, """["$WORD", "[unk]"]""")
            com.skynet.jarvis.audit.Audit.expect(com.skynet.jarvis.audit.Category.MICROPHONE, "Wake word")
            service = SpeechService(rec, 16000f).also { it.startListening(this) }
        }.onFailure { Log.e("Skynet", "wake word start failed", it) }
    }

    fun stop() {
        service?.let {
            it.stop()
            it.shutdown()
        }
        if (service != null) com.skynet.jarvis.audit.Audit.unexpect(com.skynet.jarvis.audit.Category.MICROPHONE, "Wake word")
        service = null
    }

    fun release() {
        stop()
        model?.close()
        model = null
    }

    private fun check(json: String?, field: String) {
        val text = json?.let { runCatching { JSONObject(it).optString(field) }.getOrNull() } ?: return
        if (text.split(' ').any { it == WORD }) {
            val now = SystemClock.uptimeMillis()
            if (now - lastWake < 2000) return
            lastWake = now
            Perf.begin("wake word ($field)")
            DebugLog.log("VOICE", "wake word \"$WORD\" heard ($field)")
            stop() // release the mic for the command recognizer
            onWake()
        }
    }

    override fun onPartialResult(hypothesis: String?) = check(hypothesis, "partial")
    override fun onResult(hypothesis: String?) = check(hypothesis, "text")
    override fun onFinalResult(hypothesis: String?) = check(hypothesis, "text")
    override fun onError(exception: Exception?) {
        Log.e("Skynet", "wake word error", exception)
        stop()
    }
    override fun onTimeout() = Unit

    companion object { const val WORD = "convict" }
}
