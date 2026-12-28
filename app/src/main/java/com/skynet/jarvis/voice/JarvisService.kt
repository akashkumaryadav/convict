/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.skynet.jarvis.context.Plan
import com.skynet.jarvis.context.PowerEngine
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.core.Notifications
import com.skynet.jarvis.core.Perf
import com.skynet.jarvis.events.CallMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The always-on brainstem: listens for "Convict", watches call state, keeps the process alive.
 * Must be started from a visible activity (Android's microphone FGS rule) — tap Start in the app.
 *
 * Battery: the [PowerEngine] decides when the wake word may listen (Setup → Battery → Wake word)
 * and when the AI model may stay in memory. The wake word runs only when ALL of these hold:
 * model loaded, not in a phone call, no voice session/conversation running, nobody holds it
 * paused ([pauseWakeWord]), and the power plan allows it. That one rule lives in [reconcileWake].
 */
class JarvisService : LifecycleService() {
    private lateinit var wake: WakeWordDetector
    private lateinit var session: VoiceSession
    private lateinit var calls: CallMonitor
    private lateinit var speech: SpeechInput

    private var wakeReady = false
    private var sessions = 0                    // voice sessions in progress (incl. follow-up turns)
    private val holds = mutableSetOf<String>()  // pauseWakeWord reasons
    private var plan: Plan = Plan.ALL_ON
    private var shownStatus = ""

    override fun onCreate() {
        super.onCreate()
        startForeground(
            Notifications.ID_ONGOING,
            Notifications.ongoing(this, "Listening for \"Convict\""),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        )
        running = true
        val g = JarvisApp.graph
        // Keep the LLM resident while the assistant is on (the power plan relaxes this when the
        // screen has been off a while), and start loading it now so the first complex command
        // doesn't pay the multi-second cold load.
        g.llm.keepResident = true
        g.llm.warmUp("service start")
        speech = SpeechInput(this, g.prefs, keepWarm = true, task = com.skynet.jarvis.core.Resources.TASK_VOICE)
        session = VoiceSession(speech, g.speaker, g.router)
        wake = WakeWordDetector(this) { audio -> onWake("wake word", audio) }
        // Release the mic during phone calls; resume afterwards.
        calls = CallMonitor(this, g.events) { reconcileWake() }
        calls.start()
        instance = this
        PowerEngine.acquire(this, PowerEngine.OWNER_VOICE)
        lifecycleScope.launch { PowerEngine.plan.collect { applyPlan(it) } }
        prepareWake()
        lifecycleScope.launch { g.places.registerAll() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_TALK -> { Perf.begin("talk button"); onWake("talk button") }
            ACTION_RELOAD -> { wake.release(); wakeReady = false; prepareWake() } // new wake-word model installed
        }
        return START_STICKY
    }

    private fun prepareWake() {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { JarvisApp.graph.voiceId.warm(); wake.prepare() }
            if (ok) {
                wakeReady = true
                reconcileWake()
            } else {
                Notifications.info(this@JarvisService,
                    "Wake-word model missing. Open Skynet → Models → Download. " +
                        "You can still use the Talk button.")
            }
        }
    }

    /** The single place that opens or closes the wake-word mic. Main thread. */
    private fun reconcileWake() {
        val inSession = sessions > 0 || VoiceSession.conversationOpen
        val want = wakeReady && !calls.inCall && !inSession && holds.isEmpty() && plan.wakeWord
        if (want) { wake.keepAudio = JarvisApp.graph.voiceId.active; wake.start() }
        else if (!inSession) wake.stop() // during a session the session owns the mic
        val status = when {
            inSession -> return // leave the notification alone mid-conversation
            want -> "Listening for \"Convict\""
            !wakeReady -> "Wake word not ready — Talk button works"
            calls.inCall -> "Paused during the call"
            holds.isNotEmpty() -> "Wake word paused (${holds.joinToString()})"
            else -> "Wake word paused: ${plan.wakeWhy}"
        }
        if (status != shownStatus) {
            shownStatus = status
            getSystemService(NotificationManager::class.java).notify(Notifications.ID_ONGOING, Notifications.ongoing(this, status))
        }
    }

    private fun applyPlan(p: Plan) {
        val old = plan
        plan = p
        reconcileWake()
        val llm = JarvisApp.graph.llm
        if (p.llmResident) {
            if (!llm.keepResident) llm.keepResident = true // loads again on the next wake word, not now
        } else if (old.llmResident || llm.isLoaded) {
            unloadIfIdle()
        }
    }

    /** Never pull the model out from under a running command; retried when the session ends. */
    private fun unloadIfIdle() {
        if (plan.llmResident || sessions > 0 || VoiceSession.conversationOpen) return
        val llm = JarvisApp.graph.llm
        llm.keepResident = false
        if (llm.isLoaded) {
            DebugLog.log("POWER", "unloading AI model (${plan.llmWhy})")
            lifecycleScope.launch { llm.unload() }
        }
    }

    /** @param wakeAudio the audio around the wake word (FR-41 Voice ID); null for the Talk button. */
    private fun onWake(trigger: String, wakeAudio: ShortArray? = null) {
        // No-op if already resident; overlaps the load with you speaking. Not while the power policy
        // pauses the model (phone hot / memory short): it then loads only if a command needs it.
        if (plan.allows(com.skynet.jarvis.context.Capability.LLM)) JarvisApp.graph.llm.warmUp(trigger)
        com.skynet.jarvis.agent.LockScreen.onWake(this, trigger) // locked phone: lock-screen panel
        sessions++
        wake.stop() // the session's recognizer needs the mic
        // FR-41: Everything mode starts the speaker check now, in parallel with the recognizer.
        val voice = JarvisApp.graph.voiceId.proofFor(wakeAudio, lifecycleScope)
        lifecycleScope.launch {
            try {
                session.run(trigger, voice)
            } finally {
                sessions--
                reconcileWake()
                if (!plan.llmResident) unloadIfIdle()
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        JarvisApp.graph.llm.onTrimMemory(level)
    }

    override fun onDestroy() {
        running = false
        instance = null
        PowerEngine.release(PowerEngine.OWNER_VOICE)
        JarvisApp.graph.llm.keepResident = false // idle-unload after 15 min from now
        speech.release()
        wake.release()
        calls.stop()
        super.onDestroy()
    }

    companion object {
        const val ACTION_TALK = "com.skynet.jarvis.TALK"
        const val ACTION_RELOAD = "com.skynet.jarvis.RELOAD_WAKE"
        @Volatile var running = false
            private set
        @Volatile private var instance: JarvisService? = null
        private val main = Handler(Looper.getMainLooper())

        fun start(ctx: Context, talk: Boolean = false) {
            ctx.startForegroundService(
                Intent(ctx, JarvisService::class.java).apply { if (talk) action = ACTION_TALK }
            )
        }

        /**
         * Hold the wake word off (mic released) until [resumeWakeWord] with the same [reason].
         * Any thread; no-op if the service isn't running. Holds are reference-free: one per reason.
         * Not needed around VoiceSession.run — the service already pauses it for the whole session.
         */
        fun pauseWakeWord(reason: String) = main.post { instance?.run { holds += reason; reconcileWake() } }

        /** Release a [pauseWakeWord] hold. The wake word restarts only if nothing else keeps it off. */
        fun resumeWakeWord(reason: String) = main.post { instance?.run { holds -= reason; reconcileWake() } }

        /** True while the wake-word mic is actually open. */
        val wakeListening: Boolean get() = instance?.wake?.listening == true
    }
}
