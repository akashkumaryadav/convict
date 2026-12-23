/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.voice

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.core.Notifications
import com.skynet.jarvis.events.CallMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The always-on brainstem: listens for "Convict", watches call state, keeps the process alive.
 * Must be started from a visible activity (Android's microphone FGS rule) — tap Start in the app.
 */
class JarvisService : LifecycleService() {
    private lateinit var wake: WakeWordDetector
    private lateinit var session: VoiceSession
    private lateinit var calls: CallMonitor

    override fun onCreate() {
        super.onCreate()
        startForeground(
            Notifications.ID_ONGOING,
            Notifications.ongoing(this, "Listening for \"Convict\""),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        )
        running = true
        val g = JarvisApp.graph
        session = VoiceSession(SpeechInput(this, g.prefs), g.speaker, g.router)
        wake = WakeWordDetector(this) { onWake() }
        // Release the mic during phone calls; resume afterwards.
        calls = CallMonitor(this, g.events) { inCall -> if (inCall) wake.stop() else startWake() }
        calls.start()
        startWake()
        lifecycleScope.launch { g.places.registerAll() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_TALK -> onWake()
            ACTION_RELOAD -> { wake.release(); startWake() } // new wake-word model installed
        }
        return START_STICKY
    }

    private fun startWake() {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { wake.prepare() }
            if (ok) {
                if (!calls.inCall) wake.start()
            } else {
                Notifications.info(this@JarvisService,
                    "Wake-word model missing. Open Skynet → Models → Download. " +
                        "You can still use the Talk button.")
            }
        }
    }

    private fun onWake() {
        lifecycleScope.launch {
            wake.stop()
            session.run()
            if (!calls.inCall) wake.start()
        }
    }

    override fun onDestroy() {
        running = false
        wake.release()
        calls.stop()
        super.onDestroy()
    }

    companion object {
        const val ACTION_TALK = "com.skynet.jarvis.TALK"
        const val ACTION_RELOAD = "com.skynet.jarvis.RELOAD_WAKE"
        @Volatile var running = false
            private set

        fun start(ctx: Context, talk: Boolean = false) {
            ctx.startForegroundService(
                Intent(ctx, JarvisService::class.java).apply { if (talk) action = ACTION_TALK }
            )
        }
    }
}
