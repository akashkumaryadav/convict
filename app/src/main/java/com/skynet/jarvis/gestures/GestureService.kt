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
    // Async messages skip vsync barriers, so actions don't wait behind UI frames.
    private val main = Handler.createAsync(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        startForeground(
            Notifications.ID_GESTURE,
            Notifications.ongoing(this, "Gesture mode: open palm to arm · then swipe / twist / pinch / point / ✌ · fist = exit. Edit in Skynet → Gestures"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        )
        running = true
        val prefs = JarvisApp.graph.prefs
        GestureMap.load(this) // into memory now, so no gesture ever touches disk
        lateinit var engine: GestureEngine
        val actions = GestureActions(this) { engine.disarm() }
        engine = GestureEngine(GestureConfig.forSensitivity(prefs.gestureSensitivity, prefs.gestureMirrored)) { g ->
            val pkg = actions.foregroundApp() // capture the app in front at recognition time
            main.post { actions.perform(g, pkg) }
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
