/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import com.skynet.jarvis.brain.CommandRouter
import com.skynet.jarvis.brain.FastParser
import com.skynet.jarvis.brain.SessionContext
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.core.Lang
import com.skynet.jarvis.core.Perf
import com.skynet.jarvis.core.Prefs
import com.skynet.jarvis.rules.actsOnYourBehalf
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One conversation: beep → listen → understand → (confirm) → act → speak, then — in conversation
 * mode — keep listening for a follow-up WITHOUT the wake word. Each follow-up is a normal command
 * (chains and confirmations included) and re-opens the window; the conversation ends after
 * [Prefs.conversationWindowMs] of silence or on "bas / thanks / that's all / धन्यवाद".
 *
 * The mic is never open while Skynet speaks (every reply is spoken to completion first), and the
 * caller keeps the wake-word detector paused for the whole of [run] (JarvisService stops it before
 * and restarts it after). A [SessionContext] carries the last app / contact / query across turns.
 */
class VoiceSession(
    private val speech: SpeechInput,
    private val speaker: Speaker,
    private val router: CommandRouter,
    private val prefs: Prefs = JarvisApp.graph.prefs,
    private val ctx: Context = JarvisApp.instance,
) {
    private val busy = AtomicBoolean(false)
    private val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70)
    private val audio = ctx.getSystemService(AudioManager::class.java)

    /** @param trigger what started the conversation ("wake word", "talk button") — for the PERF trace. */
    suspend fun run(trigger: String = "talk") {
        if (!busy.compareAndSet(false, true)) return
        if (!Perf.active) Perf.begin(trigger)
        val session = SessionContext()
        try {
            var turn = 0
            while (true) {
                val followUp = turn > 0
                val heard: String?
                if (!followUp) {
                    tone.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
                    // A partial that FastParser already understands is acted on without waiting for silence.
                    heard = speech.listen(earlyAccept = ::fastUnderstood)
                    if (heard.isNullOrBlank()) {
                        DebugLog.log("VOICE", "heard nothing (${speech.lastError ?: "silence"})")
                        tone.startTone(ToneGenerator.TONE_PROP_NACK, 150)
                        return
                    }
                } else {
                    if (!canFollowUp(turn)) return
                    conversationOpen = true
                    tone.startTone(ToneGenerator.TONE_SUP_PIP, 70) // subtle "still listening" cue
                    DebugLog.log("VOICE", "conversation open (turn ${turn + 1}, ${prefs.conversationWindowMs / 1000}s window) · $session")
                    heard = listenWindow(prefs.conversationWindowMs)
                    if (heard.isNullOrBlank()) {
                        DebugLog.log("VOICE", "conversation closed: silence (${speech.lastError ?: "no speech"})")
                        closeCue()
                        return
                    }
                    if (SessionContext.isSessionEnd(heard)) {
                        DebugLog.log("VOICE", "conversation closed: \"$heard\"")
                        closeCue()
                        return
                    }
                }
                DebugLog.log("VOICE", "${if (followUp) "follow-up ${turn}" else "heard"}: \"$heard\"")
                val reply = router.handle(heard, session) { question ->
                    // Confirmation is just another turn: speak (mic closed), then listen for yes/no.
                    Perf.mark("confirmation asked")
                    speakThenSettle(question)
                    tone.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
                    speech.listen(earlyAccept = ::clearAnswer).also { Perf.mark("confirmation heard", it) }
                }
                DebugLog.log("VOICE", "reply: \"$reply\"")
                Perf.mark("reply ready")
                speakThenSettle(reply)
                Perf.end(if (followUp) "follow-up turn done" else "turn done")
                if (!prefs.conversationMode) return
                turn++
                Perf.begin("follow-up $turn")
            }
        } finally {
            conversationOpen = false
            if (Perf.active) Perf.end()
            busy.set(false)
        }
    }

    private fun canFollowUp(turn: Int): Boolean {
        if (turn >= MAX_TURNS) {
            DebugLog.log("VOICE", "conversation closed: $MAX_TURNS turns")
            return false
        }
        if (!prefs.conversationDuringMedia && audio?.isMusicActive == true) {
            // The mic would hear the music/video and might act on lyrics. Wake word still works.
            DebugLog.log("VOICE", "conversation closed: media is playing (say the wake word for more)")
            return false
        }
        return true
    }

    /**
     * Listens until someone speaks or [windowMs] passes with nobody speaking. The recognizer may give
     * up on silence earlier on its own; then it is restarted for the rest of the window.
     */
    private suspend fun listenWindow(windowMs: Long): String? {
        val end = SystemClock.elapsedRealtime() + windowMs
        while (true) {
            val left = end - SystemClock.elapsedRealtime()
            if (left < MIN_RELISTEN_MS) return null
            val heard = speech.listen(
                earlyAccept = ::fastUnderstood, noSpeechTimeoutMs = left, purpose = "Voice follow-up",
            )
            if (!heard.isNullOrBlank()) return heard
            if (!SpeechInput.isSilence(speech.lastError)) return null // mic/recognizer problem: stop
        }
    }

    /** Speaks to completion, then a short pause so the TTS tail/echo never reaches the mic. */
    private suspend fun speakThenSettle(text: String) {
        speaker.sayAndWait(text)
        delay(POST_TTS_MS)
    }

    private fun closeCue() {
        conversationOpen = false
        tone.startTone(ToneGenerator.TONE_PROP_PROMPT, 60)
    }

    companion object {
        /** Safety cap on follow-ups in one conversation (each one still needs speech within the window). */
        const val MAX_TURNS = 20
        const val POST_TTS_MS = 180L
        private const val MIN_RELISTEN_MS = 800L

        /** True while the follow-up window is open (shown on the Home status). */
        @Volatile var conversationOpen = false
            private set

        /**
         * Commit on a partial only for harmless actions. Anything that reaches another person
         * (call, message, reply, payment) waits for the full sentence: a pause after "call papa"
         * must not dial before you finish ("call papa's office"). A partial ending in "and" / "phir"
         * isn't finished either — another command is coming.
         */
        fun fastUnderstood(partial: String): Boolean {
            if (FastParser.endsWithConnector(partial)) return false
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
