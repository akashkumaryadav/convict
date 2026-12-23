/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import com.skynet.jarvis.rules.actsOnYourBehalf
import android.media.AudioManager
import android.media.ToneGenerator
import com.skynet.jarvis.brain.CommandRouter
import com.skynet.jarvis.brain.FastParser
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Lang
import com.skynet.jarvis.core.Perf
import java.util.concurrent.atomic.AtomicBoolean

/** One conversational turn: beep → listen → understand → (confirm) → act → speak. */
class VoiceSession(
    private val speech: SpeechInput,
    private val speaker: Speaker,
    private val router: CommandRouter,
) {
    private val busy = AtomicBoolean(false)
    private val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70)

    /** @param trigger what started the turn ("wake word", "talk button") — for the PERF trace. */
    suspend fun run(trigger: String = "talk") {
        if (!busy.compareAndSet(false, true)) return
        if (!Perf.active) Perf.begin(trigger)
        try {
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
            // A partial that FastParser already understands is acted on without waiting for silence.
            val heard = speech.listen(earlyAccept = ::fastUnderstood)
            if (heard.isNullOrBlank()) {
                DebugLog.log("VOICE", "heard nothing (${speech.lastError ?: "silence"})")
                tone.startTone(ToneGenerator.TONE_PROP_NACK, 150)
                return
            }
            DebugLog.log("VOICE", "heard: \"$heard\"")
            val reply = router.handle(heard) { question ->
                Perf.mark("confirmation asked")
                speaker.sayAndWait(question)
                tone.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
                speech.listen(earlyAccept = ::clearAnswer).also { Perf.mark("confirmation heard", it) }
            }
            DebugLog.log("VOICE", "reply: \"$reply\"")
            Perf.mark("reply ready")
            speaker.sayAndWait(reply)
        } finally {
            Perf.end()
            busy.set(false)
        }
    }

    companion object {
        /**
         * Commit on a partial only for harmless actions. Anything that reaches another person
         * (call, message, reply, payment) waits for the full sentence: a pause after "call papa"
         * must not dial before you finish ("call papa's office").
         */
        fun fastUnderstood(partial: String): Boolean {
            val rule = FastParser.parse(partial) ?: return false
            return rule.actions.none {
                it is com.skynet.jarvis.rules.Action.Call || it is com.skynet.jarvis.rules.Action.SendMessage ||
                    it is com.skynet.jarvis.rules.Action.Pay || it is com.skynet.jarvis.rules.Action.Reply ||
                    it.actsOnYourBehalf()
            }
        }

        /** A partial that is unmistakably yes or no (confirmation answers). */
        fun clearAnswer(partial: String): Boolean {
            val a = partial.lowercase().trim()
            val no = a == "no" || a.startsWith("no ") || a == "nope" || a == "cancel" ||
                a.contains("nahi") || a.contains("नहीं") || a.startsWith("mat ")
            return no || Lang.isYes(a)
        }
    }
}
