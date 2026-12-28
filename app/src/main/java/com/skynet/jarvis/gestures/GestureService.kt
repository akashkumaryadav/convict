/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.skynet.jarvis.context.Capability
import com.skynet.jarvis.context.CapMode
import com.skynet.jarvis.context.PowerEngine
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.core.Notifications
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Camera foreground service for hand gestures.
 * Battery: the camera is released while the screen is off or the phone lies face down (the power
 * plan, see context.PowerPolicy.gestures) and reopened when that ends; the service auto-stops
 * after 10 minutes without seeing a hand (paused time counts).
 */
class GestureService : LifecycleService() {
    private var tracker: HandTracker? = null
    // Async messages skip vsync barriers, so actions don't wait behind UI frames.
    private val main = Handler.createAsync(Looper.getMainLooper())
    private lateinit var engine: GestureEngine
    private var lastActive = 0L
    private var degraded = false
    /** FR-34: while on, camera frames go only to the air cursor (swipes, circles, knob suspended). */
    @Volatile private var air: AirCursor? = null
    private var cameraRotation = 0

    override fun onCreate() {
        super.onCreate()
        startForeground(
            Notifications.ID_GESTURE,
            Notifications.ongoing(this, ACTIVE_TEXT),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        )
        running = true
        val prefs = JarvisApp.graph.prefs
        GestureMap.load(this) // into memory now, so no gesture ever touches disk
        CustomGestureStore.load(this)
        val actions = GestureActions(this, onDisarm = { engine.disarm() }, onAirCursor = ::startAir)
        engine = GestureEngine(
            GestureConfig.forSensitivity(prefs.gestureSensitivity, prefs.gestureMirrored),
            customs = { CustomGestureStore.library },
        ) { g ->
            val pkg = actions.foregroundApp() // capture the app in front at recognition time
            main.post { actions.perform(g, pkg) }
        }
        lastActive = SystemClock.uptimeMillis()
        PowerEngine.acquire(this, PowerEngine.OWNER_GESTURES)
        lifecycleScope.launch {
            PowerEngine.plan.map { it.gestures to it.gesturesWhy }.distinctUntilChanged().collect { (ok, why) ->
                if (ok) resume() else pause(why)
            }
        }
        lifecycleScope.launch {
            // FR-26: warm phone / battery saver / low memory → lower frame rate, not off.
            PowerEngine.plan.map { it.mode(Capability.GESTURES) == CapMode.DEGRADED }.distinctUntilChanged().collect { slow ->
                degraded = slow
                tracker?.degraded = slow
                if (slow) DebugLog.log("POWER", "gesture camera at reduced frame rate: ${PowerEngine.plan.value.decision(Capability.GESTURES).en}")
            }
        }

        lifecycleScope.launch {
            while (isActive) {
                delay(60_000)
                val last = maxOf(tracker?.lastHandSeenAt() ?: 0L, lastActive)
                if (SystemClock.uptimeMillis() - last > 10 * 60_000) {
                    DebugLog.log("POWER", "gesture mode stopped: no hand for 10 min")
                    stopSelf()
                }
            }
        }
    }

    private fun resume() {
        if (tracker != null) return
        lastActive = SystemClock.uptimeMillis()
        cameraRotation = displayRotationDeg(this)
        tracker = HandTracker(this, this) { hand, t ->
            val a = air
            if (a != null && a.active) a.onFrame(hand, t) else engine.onFrame(hand, t)
        }.also { it.degraded = degraded; it.start() }
        status(ACTIVE_TEXT)
    }

    private fun pause(why: String) {
        val t = tracker ?: return
        lastActive = maxOf(lastActive, t.lastHandSeenAt())
        t.close()
        tracker = null
        stopAir()
        engine.disarm()
        status("Gesture mode paused — $why. Resumes by itself.")
    }

    private fun status(text: String) =
        getSystemService(NotificationManager::class.java).notify(Notifications.ID_GESTURE, Notifications.ongoing(this, text))

    /** Main thread (a mapped gesture's action). */
    private fun startAir() {
        if (air?.active == true || tracker == null) return
        val a = AirCursor(this, JarvisApp.graph.prefs.gestureMirrored, cameraRotation) { air = null; engine.disarm() }
        if (a.start()) { air = a; lastActive = SystemClock.uptimeMillis() }
    }

    private fun stopAir() {
        air?.stop()
        air = null
    }

    override fun onDestroy() {
        stopAir()
        running = false
        tracker?.close()
        tracker = null
        PowerEngine.release(PowerEngine.OWNER_GESTURES)
        super.onDestroy()
    }

    companion object {
        private const val ACTIVE_TEXT =
            "Gesture mode: open palm to arm · then swipe ← back / → forward · ☝ circles = volume · twist / pinch / ✌ · fist = exit. Edit in Skynet → Gestures"
        @Volatile var running = false
            private set
    }
}
