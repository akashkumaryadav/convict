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
import com.skynet.jarvis.core.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * One-shot command recognition using Android's ON-DEVICE recognizer (no audio leaves the phone).
 * Language comes from [Prefs.speechLang] ("en-IN" or "hi-IN"); on Android 14+ we also allow
 * automatic switching between the two, which helps with Hinglish.
 */
class SpeechInput(private val ctx: Context, private val prefs: Prefs) {
    private val main = Handler(Looper.getMainLooper())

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
            com.skynet.jarvis.audit.Audit.record(com.skynet.jarvis.audit.Category.MICROPHONE, "Using cloud speech (you allowed it)")
            SpeechRecognizer.createSpeechRecognizer(ctx)
        }
        else -> null
    }

    private fun intent(lang: String = prefs.speechLang) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        if (Build.VERSION.SDK_INT >= 34) {
            val both = arrayListOf("en-IN", "hi-IN")
            putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, both)
            putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, both)
        }
    }

    suspend fun listenOnce(): String? = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            lastError = null
            val sr = create() ?: run {
                lastError = "on-device speech unavailable (cloud speech is off)"
                cont.resume(null)
                return@suspendCancellableCoroutine
            }
            com.skynet.jarvis.audit.Audit.expect(com.skynet.jarvis.audit.Category.MICROPHONE, "Voice command")
            sr.setRecognitionListener(object : RecognitionListener {
                private fun finish(text: String?) {
                    com.skynet.jarvis.audit.Audit.unexpect(com.skynet.jarvis.audit.Category.MICROPHONE, "Voice command")
                    if (cont.isActive) cont.resume(text)
                    main.post { sr.destroy() }
                }
                override fun onResults(results: Bundle?) =
                    finish(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
                override fun onError(error: Int) {
                    lastError = errorName(error)
                    Log.d("Skynet", "speech error $error ($lastError)")
                    finish(null)
                }
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            sr.startListening(intent())
            cont.invokeOnCancellation {
                com.skynet.jarvis.audit.Audit.unexpect(com.skynet.jarvis.audit.Category.MICROPHONE, "Voice command")
                main.post { sr.destroy() }
            }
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
}
