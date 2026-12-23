/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.actions

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.core.DebugLog

/**
 * The real accessibility state. Android can show Skynet as ON in Settings while the service is
 * not actually connected (common after an app update or after the kill switch re-enables it).
 */
object A11y {
    enum class State { OFF, ON_NOT_CONNECTED, CONNECTED }

    private fun component(ctx: Context) = ComponentName(ctx, JarvisAccessibilityService::class.java)

    fun enabledInSettings(ctx: Context): Boolean {
        val list = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val me = component(ctx)
        return list.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    fun state(ctx: Context): State = when {
        JarvisAccessibilityService.instance != null -> State.CONNECTED
        enabledInSettings(ctx) -> State.ON_NOT_CONNECTED
        else -> State.OFF
    }

    /** Granted once with: adb shell pm grant com.skynet.jarvis android.permission.WRITE_SECURE_SETTINGS */
    fun canSelfHeal(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    const val ADB_GRANT = "adb shell pm grant com.skynet.jarvis android.permission.WRITE_SECURE_SETTINGS"

    fun explain(ctx: Context): String = when (state(ctx)) {
        State.CONNECTED -> "Connected"
        State.OFF -> "Off. Turn on Skynet in Settings → Accessibility → Installed apps"
        State.ON_NOT_CONNECTED -> "Shown as ON, but Android hasn't connected it. Turn Skynet off and on again in Accessibility" +
            if (canSelfHeal(ctx)) " (or tap Fix)" else ""
    }

    /**
     * Re-registers the service so Android binds it again. Needs WRITE_SECURE_SETTINGS (adb grant);
     * only ever touches Skynet's own entry in the list.
     */
    fun selfHeal(ctx: Context): Boolean {
        if (!canSelfHeal(ctx)) return false
        return runCatching {
            val cr = ctx.contentResolver
            val me = component(ctx).flattenToString()
            val others = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                .split(':').filter { it.isNotBlank() && ComponentName.unflattenFromString(it) != component(ctx) }
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, others.joinToString(":"))
            Thread.sleep(300)
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (others + me).joinToString(":"))
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            Audit.record(Category.ACCESSIBILITY, "Re-registered Skynet's accessibility service", dedupeMs = 0)
            DebugLog.log("A11Y", "self-heal: re-registered service")
            true
        }.getOrElse { DebugLog.log("A11Y", "self-heal failed: ${it.message}"); false }
    }

    fun openSettings(ctx: Context) =
        ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
