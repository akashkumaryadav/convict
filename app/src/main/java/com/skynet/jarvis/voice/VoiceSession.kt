/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import android.media.AudioManager
import android.media.ToneGenerator
import com.skynet.jarvis.brain.CommandRouter
import com.skynet.jarvis.core.DebugLog
import java.util.concurrent.atomic.AtomicBoolean

/** One conversational turn: beep → listen → understand → (confirm) → act → speak. */
class VoiceSession(
    private val speech: SpeechInput,
    private val speaker: Speaker,
    private val router: CommandRouter,
) {
    private val busy = AtomicBoolean(false)
    private val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70)

    suspend fun run() {
        if (!busy.compareAndSet(false, true)) return
        try {
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
            val heard = speech.listenOnce()
            if (heard.isNullOrBlank()) {
                DebugLog.log("VOICE", "heard nothing (${speech.lastError ?: "silence"})")
                tone.startTone(ToneGenerator.TONE_PROP_NACK, 150)
                return
            }
            DebugLog.log("VOICE", "heard: \"$heard\"")
            val reply = router.handle(heard) { question ->
                speaker.sayAndWait(question)
                tone.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
                speech.listenOnce()
            }
            DebugLog.log("VOICE", "reply: \"$reply\"")
            speaker.sayAndWait(reply)
        } finally {
            busy.set(false)
        }
    }
}
