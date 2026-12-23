/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.skynet.jarvis.core.Lang
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * On-device TTS. Devanagari text → Hindi (India) voice, otherwise English (India).
 * Install voices offline: Settings → General management → Text-to-speech → Samsung/Google engine →
 * download English (India) + Hindi.
 */
class Speaker(context: Context) : TextToSpeech.OnInitListener {
    private val tts = TextToSpeech(context.applicationContext, this)
    @Volatile private var ready = false
    private val queued = ConcurrentLinkedQueue<String>()
    private val waiting = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    private val en = Locale("en", "IN")
    private val hi = Locale("hi", "IN")

    override fun onInit(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) = Unit
            override fun onDone(id: String) { waiting.remove(id)?.complete(Unit) }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String) { waiting.remove(id)?.complete(Unit) }
            override fun onError(id: String, errorCode: Int) { waiting.remove(id)?.complete(Unit) }
        })
        while (ready) speakNow(queued.poll() ?: break, UUID.randomUUID().toString())
    }

    fun say(text: String) {
        if (text.isBlank()) return
        if (!ready) queued += text else speakNow(text, UUID.randomUUID().toString())
    }

    /** Speaks and suspends until finished — needed before listening again so we don't hear ourselves. */
    suspend fun sayAndWait(text: String) {
        if (text.isBlank() || !ready) { say(text); return }
        val id = UUID.randomUUID().toString()
        val done = CompletableDeferred<Unit>()
        waiting[id] = done
        speakNow(text, id)
        withTimeoutOrNull(30_000) { done.await() }
    }

    private fun speakNow(text: String, id: String) {
        tts.setLanguage(if (Lang.isDevanagari(text)) hi else en)
        tts.speak(text, TextToSpeech.QUEUE_ADD, null, id)
    }
}
