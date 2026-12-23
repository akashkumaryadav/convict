/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.core.Notifications
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Camera foreground service for hand gestures. Auto-stops after 10 minutes without seeing a hand. */
class GestureService : LifecycleService() {
    private var tracker: HandTracker? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        startForeground(
            Notifications.ID_GESTURE,
            Notifications.ongoing(this, "Gesture mode: open palm to arm · claw-twist = volume · swipe = next/back · fist = exit"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        )
        running = true
        val actions = GestureActions(this)
        val engine = GestureEngine(GestureConfig(mirrored = JarvisApp.graph.prefs.gestureMirrored)) { g ->
            main.post { actions.perform(g) }
        }
        val started = SystemClock.uptimeMillis()
        tracker = HandTracker(this, this) { hand, t -> engine.onFrame(hand, t) }.also { it.start() }

        lifecycleScope.launch {
            while (isActive) {
                delay(60_000)
                val last = maxOf(tracker?.lastHandSeenAt() ?: 0L, started)
                if (SystemClock.uptimeMillis() - last > 10 * 60_000) stopSelf()
            }
        }
    }

    override fun onDestroy() {
        running = false
        tracker?.close()
        super.onDestroy()
    }

    companion object {
        @Volatile var running = false
            private set
    }
}
