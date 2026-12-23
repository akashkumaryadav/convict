/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.context

import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.os.Process
import android.os.UserHandle
import android.provider.Settings
import com.skynet.jarvis.actions.A11y
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.core.DebugLog

/**
 * Turns the phone's location setting on/off — only with the optional adb-granted
 * WRITE_SECURE_SETTINGS (see [A11y.ADB_GRANT]); otherwise Skynet can only open the settings page.
 *
 * How (API 30–35): LocationManagerService.setLocationEnabledForUser() itself just writes
 * Settings.Secure.LOCATION_MODE (ON = 3 / OFF = 0) for the user and every location component
 * observes that setting. Writing it ourselves is therefore the same switch, and only needs
 * WRITE_SECURE_SETTINGS (the same thing `adb shell settings put secure location_mode 3` does).
 * If the write doesn't take effect (OEM change), we try the hidden
 * LocationManager.setLocationEnabledForUser(boolean, UserHandle) by reflection (same permission;
 * may be blocked by hidden-API rules), then report failure so the caller falls back to the panel.
 * Every attempt is verified with LocationManager.isLocationEnabled().
 */
object LocationControl {
    @Suppress("DEPRECATION")
    private const val MODE_ON = Settings.Secure.LOCATION_MODE_HIGH_ACCURACY // == LOCATION_MODE_ON (3)
    @Suppress("DEPRECATION")
    private const val MODE_OFF = Settings.Secure.LOCATION_MODE_OFF

    fun isOn(ctx: Context): Boolean =
        runCatching { ctx.getSystemService(LocationManager::class.java).isLocationEnabled }.getOrDefault(false)

    fun canControl(ctx: Context) = A11y.canSelfHeal(ctx)

    /** Blocking (≤ ~3 s): call off the main thread. @return true if location is now in the wanted state. */
    fun set(ctx: Context, on: Boolean, why: String): Boolean {
        if (isOn(ctx) == on) return true
        if (!canControl(ctx)) return false
        val word = if (on) "ON" else "OFF"
        runCatching { Settings.Secure.putInt(ctx.contentResolver, Settings.Secure.LOCATION_MODE, if (on) MODE_ON else MODE_OFF) }
            .onFailure { DebugLog.log("POWER", "location_mode write failed: ${it.message}") }
        if (await(ctx, on)) return done(word, why, "settings")
        runCatching {
            val lm = ctx.getSystemService(LocationManager::class.java)
            LocationManager::class.java
                .getMethod("setLocationEnabledForUser", Boolean::class.javaPrimitiveType, UserHandle::class.java)
                .invoke(lm, on, Process.myUserHandle())
        }.onFailure { DebugLog.log("POWER", "setLocationEnabledForUser failed: ${it.javaClass.simpleName} ${it.message}") }
        if (await(ctx, on)) return done(word, why, "system API")
        DebugLog.log("POWER", "could not turn location $word — falling back to settings")
        return false
    }

    private fun done(word: String, why: String, via: String): Boolean {
        Audit.record(Category.LOCATION, "Skynet turned location $word", why, dedupeMs = 0)
        DebugLog.log("POWER", "location $word ($why) via $via")
        return true
    }

    private fun await(ctx: Context, on: Boolean): Boolean {
        repeat(15) {
            if (isOn(ctx) == on) return true
            Thread.sleep(100)
        }
        return isOn(ctx) == on
    }

    fun settingsIntent(): Intent =
        Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
