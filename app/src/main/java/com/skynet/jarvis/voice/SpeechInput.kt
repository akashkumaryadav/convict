/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.core.Perf
import com.skynet.jarvis.core.Prefs
import com.skynet.jarvis.core.ResKind
import com.skynet.jarvis.core.Resources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Command recognition using Android's ON-DEVICE recognizer (no audio leaves the phone).
 * Language comes from [Prefs.speechLang] ("en-IN" or "hi-IN"); on Android 14+ we also allow
 * automatic switching between the two, which helps with Hinglish.
 *
 * Latency features:
 *  - short end-of-speech silence ([SILENCE_MS]) instead of the 1.5 s default;
 *  - partial results: if a partial hypothesis satisfies `earlyAccept` (e.g. FastParser understands
 *    it, or it's a clear yes/no) and stays unchanged for `stableMs`, it is committed immediately;
 *  - [keepWarm]: the recognizer is created once and reused across turns (saves the bind each time).
 *    Call [release] when done (the voice service does).
 *
 * FR-25: the mic is registered with [Resources] for exactly the time a listen is open (under
 * [task], so a task that ends with the mic still open is reported); a forced release cancels it.
 */
class SpeechInput(
    private val ctx: Context,
    private val prefs: Prefs,
    private val keepWarm: Boolean = false,
    private val task: String? = null,
) {
    private val main = Handler(Looper.getMainLooper())
    private var warm: SpeechRecognizer? = null // main thread only

    /** Human-readable reason the last listen returned nothing (for Debug). */
    @Volatile var lastError: String? = null
        private set

    private fun errorName(code: Int) = when (code) {
        SpeechRecognizer.ERROR_NO_MATCH -> "no match"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "no speech"
        SpeechRecognizer.ERROR_AUDIO -> "audio error (mic busy?)"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "recognizer busy"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "microphone permission missing"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "language not supported"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "offline language pack not downloaded"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "needs offline speech pack"
        else -> "error $code"
    }

    /**
     * On-device only. The default recognizer may send audio to Google's servers, so it is used only
     * if you explicitly turned on "Cloud speech" in Setup (off by default).
     */
    private fun create(): SpeechRecognizer? = when {
        SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx) -> SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
        prefs.allowCloudSpeech -> {
            Audit.record(Category.MICROPHONE, "Using cloud speech (you allowed it)")
            SpeechRecognizer.createSpeechRecognizer(ctx)
        }
        else -> null
    }

    private fun obtain(): SpeechRecognizer? =
        if (keepWarm) warm ?: create()?.also { warm = it } else create()

    /** Main thread. Destroys the recognizer unless it is the healthy warm one. */
    private fun recycle(sr: SpeechRecognizer, healthy: Boolean) {
        if (keepWarm && healthy && sr === warm) return
        if (sr === warm) warm = null
        runCatching { sr.destroy() }
    }

    /** Frees the warm recognizer. */
    fun release() = main.post { warm?.let { runCatching { it.destroy() } }; warm = null }

    private fun intent(lang: String = prefs.speechLang) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, SILENCE_MS)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, POSSIBLY_COMPLETE_MS)
        if (Build.VERSION.SDK_INT >= 34) {
            val both = arrayListOf("en-IN", "hi-IN")
            putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, both)
            putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, both)
        }
    }

    suspend fun listenOnce(): String? = listen(null)

    /**
     * Listens for one utterance.
     * @param earlyAccept if a partial hypothesis satisfies this and is unchanged for [stableMs],
     *   it is returned right away (no waiting for end-of-speech silence / final result).
     * @param noSpeechTimeoutMs if nobody starts speaking within this time, stop and return null
     *   ([lastError] = [ERROR_WINDOW_CLOSED]). Used by the conversation follow-up window.
     * @param purpose label for the expected-microphone marker in the access log.
     */
    suspend fun listen(
        earlyAccept: ((String) -> Boolean)?,
        stableMs: Long = STABLE_MS,
        noSpeechTimeoutMs: Long? = null,
        purpose: String = "Voice command",
    ): String? =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                lastError = null
                val sr = obtain() ?: run {
                    lastError = "on-device speech unavailable (cloud speech is off)"
                    cont.resume(null)
                    return@suspendCancellableCoroutine
                }
                // Expected-mic marker: the access log flags mic use outside these as suspicious.
                Audit.expect(Category.MICROPHONE, purpose)
                var done = false
                var heardSomething = false
                var lastPartial: String? = null
                var commit: Runnable? = null
                var silenceCutoff: Runnable? = null
                var mic = 0L

                fun finish(text: String?, healthy: Boolean, stop: Boolean) {
                    if (done) return
                    done = true
                    Resources.release(mic)
                    Audit.unexpect(Category.MICROPHONE, purpose)
                    commit?.let(main::removeCallbacks)
                    silenceCutoff?.let(main::removeCallbacks)
                    if (stop) runCatching { sr.cancel() }
                    if (cont.isActive) cont.resume(text?.takeIf { it.isNotBlank() })
                    main.post { recycle(sr, healthy) }
                }

                mic = Resources.acquire(ResKind.MIC, "speech: $purpose", task) {
                    main.post { lastError = "stopped"; finish(null, healthy = false, stop = true) }
                }
                sr.setRecognitionListener(object : RecognitionListener {
                    override fun onResults(results: Bundle?) {
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        Perf.mark("speech final result")
                        finish(text ?: lastPartial, healthy = true, stop = false)
                    }
                    override fun onError(error: Int) {
                        lastError = errorName(error)
                        Log.d("Skynet", "speech error $error ($lastError)")
                        // A final-result failure after we already heard words: use what we heard.
                        val fallback = lastPartial?.takeIf {
                            error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        }
                        finish(fallback, healthy = false, stop = false)
                    }
                    override fun onPartialResults(partialResults: Bundle?) {
                        val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: return
                        heardSomething = true
                        if (text == lastPartial) return
                        if (lastPartial == null) Perf.mark("first partial", text)
                        lastPartial = text
                        commit?.let(main::removeCallbacks)
                        commit = null
                        if (earlyAccept != null && runCatching { earlyAccept(text) }.getOrDefault(false)) {
                            commit = Runnable {
                                if (lastPartial == text) {
                                    Perf.mark("speech early commit (stable ${stableMs}ms)", text)
                                    finish(text, healthy = true, stop = true)
                                }
                            }.also { main.postDelayed(it, stableMs) }
                        }
                    }
                    override fun onReadyForSpeech(params: Bundle?) = Perf.mark("mic ready")
                    override fun onBeginningOfSpeech() { heardSomething = true; Perf.mark("speech start") }
                    override fun onEndOfSpeech() = Perf.mark("speech end (silence)")
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
                runCatching { sr.startListening(intent()) }.onFailure {
                    lastError = "start failed: ${it.message}"
                    finish(null, healthy = false, stop = false)
                }
                // Follow-up window: nobody started speaking in time → close the mic (saves battery).
                if (noSpeechTimeoutMs != null && !done) {
                    silenceCutoff = Runnable {
                        if (!heardSomething) {
                            lastError = ERROR_WINDOW_CLOSED
                            finish(null, healthy = true, stop = true)
                        }
                    }.also { main.postDelayed(it, noSpeechTimeoutMs) }
                }
                cont.invokeOnCancellation { main.post { finish(null, healthy = false, stop = true) } }
            }
        }

    /** Asks the system to download offline speech packs for English (India) and Hindi. */
    fun downloadLanguagePacks() {
        if (Build.VERSION.SDK_INT < 33 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) return
        main.post {
            listOf("en-IN", "hi-IN").forEach { lang ->
                val sr = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
                runCatching { sr.triggerModelDownload(intent(lang)) }
                    .onFailure { Log.w("Skynet", "model download $lang failed", it) }
                main.postDelayed({ sr.destroy() }, 5_000)
            }
        }
    }

    companion object {
        /** End-of-speech silence. 1500 ms felt sluggish; 700 ms still tolerates a short pause. */
        const val SILENCE_MS = 700L
        const val POSSIBLY_COMPLETE_MS = 500L
        /** How long a FastParser-understood partial must stay unchanged before acting on it. */
        const val STABLE_MS = 450L
        /** [lastError] when a follow-up window ended with nobody speaking. */
        const val ERROR_WINDOW_CLOSED = "no speech (window closed)"

        /** Errors that just mean "nobody said anything (yet)" — the follow-up window keeps waiting. */
        fun isSilence(error: String?) = error == "no speech" || error == "no match" || error == ERROR_WINDOW_CLOSED
    }
}
