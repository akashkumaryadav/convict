/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import com.skynet.jarvis.agent.TaskTracker
import com.skynet.jarvis.brain.CommandRouter
import com.skynet.jarvis.brain.FastParser
import com.skynet.jarvis.brain.SessionContext
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.core.Lang
import com.skynet.jarvis.core.Perf
import com.skynet.jarvis.core.Prefs
import com.skynet.jarvis.core.ResKind
import com.skynet.jarvis.core.Resources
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
    private val tracker: TaskTracker = TaskTracker.shared,
) {
    private val busy = AtomicBoolean(false)
    private val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70)
    private val audio = ctx.getSystemService(AudioManager::class.java)

    /**
     * @param trigger what started the conversation ("wake word", "talk button") — for the PERF trace.
     * @param voice FR-41: the wake word's speaker check; follow-up turns in the same conversation share it.
     */
    suspend fun run(trigger: String = "talk", voice: com.skynet.jarvis.exec.VoiceProof? = null) {
        if (!busy.compareAndSet(false, true)) return
        if (!Perf.active) Perf.begin(trigger)
        val session = SessionContext()
        // Jarvis-style: media keeps playing but ducks while we listen and talk, then comes back.
        val mediaWasPlaying = audio?.isMusicActive == true
        if (mediaWasPlaying) duckMedia()
        tracker.sessionStarted()
        try {
            var turn = 0
            while (true) {
                val followUp = turn > 0
                val heard: String?
                if (!followUp) {
                    tracker.listening()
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
                    // Subtle "still listening" cue — unless a silent confirmation already played its own tone.
                    if (!lastReplyWasTone) tone.startTone(ToneGenerator.TONE_SUP_PIP, 70)
                    tracker.listening()
                    DebugLog.log("VOICE", "conversation open (turn ${turn + 1}, ${prefs.conversationWindowMs / 1000}s window) · $session")
                    heard = listenWindow(prefs.conversationWindowMs)
                    if (heard.isNullOrBlank()) {
                        DebugLog.log("VOICE", "conversation closed: silence (${speech.lastError ?: "no speech"})")
                        closeCue()
                        return
                    }
                    if (SessionContext.isSessionEnd(heard)) {
                        // "bas" / "stop" also stops anything still running or queued (automations…).
                        if (com.skynet.jarvis.brain.StopCommand.matches(heard)) router.stop()
                        DebugLog.log("VOICE", "conversation closed: \"$heard\"")
                        closeCue()
                        return
                    }
                    // With a video playing, the mic can pick up its dialogue. In a follow-up (no wake
                    // word), only act on things the instant grammar understands; anything else is
                    // treated as background speech and ends the conversation quietly.
                    if (mediaWasPlaying && FastParser.parse(heard) == null && FastParser.correction(heard) == null &&
                        com.skynet.jarvis.rules.Routines.match(heard) == null) {
                        DebugLog.log("VOICE", "conversation closed: ignored background speech \"$heard\"")
                        closeCue()
                        return
                    }
                }
                DebugLog.log("VOICE", "${if (followUp) "follow-up ${turn}" else "heard"}: \"$heard\"")
                tracker.heard(heard)
                val reply = router.handle(heard, session, voice) { question ->
                    // Confirmation is just another turn: speak (mic closed), then listen for yes/no.
                    // The card's / notification's buttons may answer first: then this is cancelled.
                    try {
                        Perf.mark("confirmation asked")
                        speakThenSettle(question)
                        tone.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
                        speech.listen(earlyAccept = ::clearAnswer).also { Perf.mark("confirmation heard", it) }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        speaker.stop()
                        DebugLog.log("VOICE", "confirmation answered on screen")
                        throw e
                    }
                }
                tracker.finish(reply, ok = true) // no-op for a task the router already finished
                DebugLog.log("VOICE", "reply: \"$reply\"")
                Perf.mark("reply ready")
                lastReplyWasTone = reply.isBlank()
                speakThenSettle(reply)
                Perf.end(if (followUp) "follow-up turn done" else "turn done")
                if (!prefs.conversationMode) return
                turn++
                Perf.begin("follow-up $turn")
            }
        } finally {
            tracker.sessionEnded()
            restoreMedia()
            Resources.endTask(Resources.TASK_VOICE) // anything still open now is a leak: reported + released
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

    @Volatile private var focus: android.media.AudioFocusRequest? = null
    private val focusHandle = Resources.slot(ResKind.AUDIO_FOCUS, "media duck")
    private var lastReplyWasTone = false

    private fun duckMedia() {
        val am = audio ?: return
        val req = android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            .setOnAudioFocusChangeListener { }
            .build()
        if (runCatching { am.requestAudioFocus(req) }.getOrNull() == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            focus = req
            focusHandle.acquire(task = Resources.TASK_VOICE) { restoreMedia() }
            DebugLog.log("VOICE", "media ducked while listening")
        }
    }

    private fun restoreMedia() {
        focus?.let { f -> runCatching { audio?.abandonAudioFocusRequest(f) } }
        focus = null
        focusHandle.release()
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
         * Commit on a partial (without waiting for end-of-speech silence) only for short commands
         * that are complete by themselves: scroll, back, volume, media, torch, screenshot…
         * "open YouTube" or "search for m…" are often only the start of the sentence ("open YouTube
         * and search for MKBHD"), so they wait for you to finish. Anything that reaches another
         * person (call, message, reply, payment) always waits for the full sentence too.
         */
        fun fastUnderstood(partial: String): Boolean {
            if (FastParser.endsWithConnector(partial)) return false
            val rule = FastParser.parse(partial) ?: return false
            // Defining a routine ("when I say movie night, … turn on dnd") or any scheduled rule waits
            // for the whole sentence — only immediate commands may commit early.
            if (rule.trigger !is com.skynet.jarvis.rules.Trigger.Now) return false
            return rule.actions.isNotEmpty() && rule.actions.all { isTerminal(it) }
        }

        private fun isTerminal(a: com.skynet.jarvis.rules.Action): Boolean = when (a) {
            is com.skynet.jarvis.rules.Action.Scroll, is com.skynet.jarvis.rules.Action.Media,
            is com.skynet.jarvis.rules.Action.SystemCmd, is com.skynet.jarvis.rules.Action.Volume,
            is com.skynet.jarvis.rules.Action.GestureMode -> true
            else -> false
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
