/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import com.google.android.gms.location.LocationServices
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.context.PowerEngine
import com.skynet.jarvis.events.AlarmReceiver
import com.skynet.jarvis.events.BootReceiver
import com.skynet.jarvis.events.GeofenceReceiver
import com.skynet.jarvis.events.JarvisNotificationListener
import com.skynet.jarvis.events.NotificationActionReceiver
import com.skynet.jarvis.events.SmsReceiver
import com.skynet.jarvis.gestures.GestureService
import com.skynet.jarvis.models.ModelDownloadService
import com.skynet.jarvis.net.NetConsent
import com.skynet.jarvis.voice.JarvisService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One switch that turns Skynet completely off to save battery: stops every service, cancels
 * alarms and geofences, unloads the AI model, and disables every receiver/listener component so
 * nothing (boot, SMS, notifications, alarms) can wake the app. Then the process exits.
 * Turning it back on restores components, alarms and geofences, and restarts what was running.
 * Your data (rules, people, places, ledger, logs) is kept.
 */
object KillSwitch {
    private const val PREF = "kill_switch"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun isOff(ctx: Context) = sp(ctx).getBoolean("off", false)

    /**
     * Every component that can wake Skynet without you opening it. (The power engine's receivers,
     * network/audio callbacks and sensors are registered at runtime only, so stopping the services
     * and exiting the process removes them; nothing to disable here.)
     */
    private fun wakeComponents(ctx: Context) = listOf(
        SmsReceiver::class.java, BootReceiver::class.java, AlarmReceiver::class.java,
        GeofenceReceiver::class.java, NotificationActionReceiver::class.java,
        com.skynet.jarvis.agent.TaskActionReceiver::class.java,
        JarvisNotificationListener::class.java, JarvisAccessibilityService::class.java,
        com.skynet.jarvis.suggest.SuggestionReceiver::class.java,
    ).map { ComponentName(ctx, it) }

    suspend fun turnOff(ctx: Context, exitProcess: Boolean = true) {
        val app = ctx.applicationContext
        val g = JarvisApp.graph
        sp(app).edit()
            .putBoolean("off", true)
            .putBoolean("was_listening", JarvisService.running)
            .putBoolean("was_gestures", GestureService.running)
            // Stepped aside for a banking app counts as on: it was only paused.
            .putBoolean("was_a11y", com.skynet.jarvis.actions.A11y.enabledInSettings(app) || com.skynet.jarvis.safety.BankingMode.holdingOff)
            .commit()
        Audit.record(Category.OTHER, "Kill switch: Skynet turned OFF", dedupeMs = 0)

        // Anything running or queued stops; the live task card, notification and lock-screen panel go away.
        runCatching { g.coordinator.stopAll() }
        runCatching { com.skynet.jarvis.agent.TaskUi.shutdown() }
        runCatching { android.os.Handler(android.os.Looper.getMainLooper()).post { com.skynet.jarvis.ui.cursor.CursorOverlay.removeNow() } }

        // Mic, camera, audio focus, AI model, sensors: everything registered is released now (FR-25).
        Resources.releaseAll("kill switch", includeSticky = true)

        // 0. Power engine: stop every signal listener, and switch location back off if Skynet turned it on
        runCatching { PowerEngine.shutdownForKillSwitch(app) }

        // 1. Services
        app.stopService(Intent(app, JarvisService::class.java))
        app.stopService(Intent(app, GestureService::class.java))
        app.stopService(Intent(app, ModelDownloadService::class.java))

        withContext(Dispatchers.IO) {
            // 2. Alarms and geofences
            g.ruleStore.all().forEach { g.scheduler.cancel(it.id) }
            com.skynet.jarvis.suggest.SuggestionEngine.cancelAlarm(app)
            runCatching {
                LocationServices.getGeofencingClient(app).removeGeofences(
                    PendingIntent.getBroadcast(app, 7, Intent(app, GeofenceReceiver::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                )
            }
            // 3. Memory: the AI model is the biggest thing we hold
            runCatching { g.llm.unload() }
        }
        NetConsent.revokeAll()

        // 4. Nothing can wake us: receivers, notification listener and accessibility service disabled.
        // Unbind accessibility cleanly first: if the process dies while it's bound, Android marks the
        // service "crashed" and won't bind it again even after it's re-enabled.
        JarvisAccessibilityService.instance?.let { svc ->
            runCatching { svc.disableSelf() }
            kotlinx.coroutines.delay(400)
        }
        val pm = app.packageManager
        wakeComponents(app).forEach {
            runCatching { pm.setComponentEnabledSetting(it, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP) }
        }
        app.getSystemService(NotificationManager::class.java).cancelAll()

        if (exitProcess) Process.killProcess(Process.myPid())
    }

    /**
     * @return true if accessibility was on before and still needs the user to switch it back on
     * (Android drops a disabled service from its enabled list; without the adb grant we can't re-add it).
     */
    suspend fun turnOn(ctx: Context): Boolean {
        val app = ctx.applicationContext
        val g = JarvisApp.graph
        val pm = app.packageManager
        wakeComponents(app).forEach {
            runCatching { pm.setComponentEnabledSetting(it, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP) }
        }
        withContext(Dispatchers.IO) {
            g.ruleControl.rescheduleAll() // active time rules only: paused ones stay silent
            g.places.registerAll()
        }
        val s = sp(app)
        s.edit().putBoolean("off", false).commit()
        g.scope.launch { com.skynet.jarvis.suggest.SuggestionEngine.refresh("kill switch on") } // re-arms its alarm
        Audit.record(Category.OTHER, "Kill switch: Skynet turned ON", dedupeMs = 0)
        if (s.getBoolean("was_listening", false)) runCatching { JarvisService.start(app) }
        if (s.getBoolean("was_gestures", false)) runCatching { app.startForegroundService(Intent(app, GestureService::class.java)) }
        val a11y = com.skynet.jarvis.actions.A11y
        if (!s.getBoolean("was_a11y", false) || a11y.enabledInSettings(app)) return false
        return !withContext(Dispatchers.IO) { restoreA11y(app) }
    }

    /**
     * Android only accepts our entry once its accessibility manager has re-registered the just-enabled
     * service; written earlier, it prunes the "unknown" entry. Wait for it, write, and verify.
     */
    private suspend fun restoreA11y(app: Context): Boolean {
        val a11y = com.skynet.jarvis.actions.A11y
        if (!a11y.canSelfHeal(app)) return false
        val am = app.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        val me = ComponentName(app, JarvisAccessibilityService::class.java)
        fun registered() = am.installedAccessibilityServiceList.any {
            it.resolveInfo.serviceInfo.let { si -> ComponentName(si.packageName, si.name) } == me
        }
        for (i in 0 until 20) { if (registered()) break; kotlinx.coroutines.delay(250) }
        repeat(2) {
            a11y.selfHeal(app)
            kotlinx.coroutines.delay(a11y.HEAL_GAP_MS + 1500)
            if (a11y.enabledInSettings(app)) return true
        }
        return a11y.enabledInSettings(app)
    }
}
