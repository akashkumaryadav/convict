/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import android.accessibilityservice.AccessibilityService
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category

/** Media keys, global navigation, torch, quick panels. Works the same whatever app is in front. */
class DeviceControl(private val ctx: Context) {
    private val audio = ctx.getSystemService(AudioManager::class.java)

    /** command: play_pause | play | pause | next | previous | stop. Goes to the active media session. */
    fun media(command: String): Boolean {
        val key = when (command.lowercase()) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev", "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        val now = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, key, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now + 10, KeyEvent.ACTION_UP, key, 0))
        return true
    }

    /** Supported system commands, for the LLM schema and Describe. */
    val systemCommands = listOf(
        "back", "home", "recents", "notifications", "quick_settings", "dismiss_notifications", "screenshot", "lock",
        "power_menu", "split_screen", "flashlight_on", "flashlight_off", "mute", "unmute", "wifi", "bluetooth",
        "volume_panel", "settings", "dnd_on", "dnd_off",
    )

    /** @return spoken-ready failure reason, or null on success. */
    fun system(command: String): String? {
        val c = command.lowercase().replace(' ', '_')
        val a11y: () -> JarvisAccessibilityService = { Screen.service() }
        if (c.startsWith("volume_pct_") || c.startsWith("volume_level_")) return setVolume(c)
        when (c) {
            "back" -> a11y().back()
            "home" -> a11y().home()
            "recents", "recent_apps" -> a11y().recents()
            "notifications" -> a11y().globalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, "Opened notifications")
            "quick_settings" -> a11y().globalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS, "Opened quick settings")
            "dismiss_notifications" -> a11y().globalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE, "Closed notifications")
            "screenshot" -> a11y().globalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT, "Took a screenshot")
            "lock", "lock_screen" -> a11y().globalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN, "Locked the screen")
            "power_menu" -> a11y().globalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG, "Opened the power menu")
            "split_screen" -> a11y().globalAction(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN, "Toggled split screen")
            "flashlight_on", "torch_on" -> return torch(true)
            "flashlight_off", "torch_off" -> return torch(false)
            "mute" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
            "unmute" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
            "wifi", "internet" -> launch(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
            "bluetooth" -> launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            "volume_panel" -> launch(Intent(Settings.Panel.ACTION_VOLUME))
            "settings" -> launch(Intent(Settings.ACTION_SETTINGS))
            "dnd_on", "do_not_disturb_on" -> return dnd(true)
            "dnd_off", "do_not_disturb_off" -> return dnd(false)
            else -> return "I don't know the system command $command."
        }
        return null
    }

    /** "volume_pct_N" → N% of max; "volume_level_N" → step N on the phone's scale (S25: 0–15). */
    private fun setVolume(c: String): String? {
        val n = c.substringAfterLast('_').toIntOrNull() ?: return "I didn't catch the volume level."
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = if (c.startsWith("volume_pct_")) Math.round(n.coerceIn(0, 100) / 100f * max) else n.coerceIn(0, max)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
        return null
    }

    private fun torch(on: Boolean): String? {
        val cm = ctx.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull { id ->
            val ch = cm.getCameraCharacteristics(id)
            ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: return "This phone has no torch I can use."
        cm.setTorchMode(id, on)
        Audit.record(Category.OTHER, if (on) "Turned the torch on" else "Turned the torch off", dedupeMs = 0)
        return null
    }

    /**
     * Do Not Disturb via the interruption filter (priority only / everything). Needs the owner's
     * "Do Not Disturb access" grant (Setup); without it, opens that settings page and says why.
     */
    private fun dnd(on: Boolean): String? {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) {
            runCatching { launch(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
            return "Allow Skynet Do Not Disturb access on the screen I opened, then ask again."
        }
        nm.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
        Audit.record(Category.OTHER, if (on) "Turned Do Not Disturb on" else "Turned Do Not Disturb off", dedupeMs = 0)
        return null
    }

    /** Starts an activity; the accessibility service context is exempt from background-start limits. */
    fun launch(intent: Intent) {
        // FR-28: a protected (banking / UPI) app: accessibility goes off first, then it opens.
        if (com.skynet.jarvis.safety.BankingMode.launchIfProtected(intent)) return
        val launcher: Context = JarvisAccessibilityService.instance ?: ctx
        launcher.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
