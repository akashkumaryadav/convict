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

    fun explain(ctx: Context): String = com.skynet.jarvis.safety.BankingMode.explain(ctx) ?: when (state(ctx)) {
        State.CONNECTED -> "Connected"
        State.OFF -> "Off. Turn on Skynet in Settings → Accessibility → Installed apps"
        State.ON_NOT_CONNECTED -> "Shown as ON, but Android hasn't connected it. Turn Skynet off and on again in Accessibility" +
            if (canSelfHeal(ctx)) " (or tap Fix)" else ""
    }

    /**
     * Re-registers the service so Android binds it again. Needs WRITE_SECURE_SETTINGS (adb grant);
     * only ever touches Skynet's own entry in the list. Our entry stays out for 2 s: that clears
     * Android's "crashed" mark (set when the process dies while bound), which otherwise blocks the
     * rebind even though the service shows as ON. Returns at once; the re-add happens on a Handler.
     * Never while banking mode holds the service off for a protected app (FR-28).
     */
    fun selfHeal(ctx: Context): Boolean {
        if (!canSelfHeal(ctx)) return false
        if (com.skynet.jarvis.safety.BankingMode.holdingOff) return false
        // One heal at a time: a repeat call inside the window would pull the entry out again.
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastHealAt < HEAL_GAP_MS + 3000) return true
        lastHealAt = now
        val app = ctx.applicationContext
        return runCatching {
            writeEntry(app, present = false)
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (writeEntry(app, present = true)) DebugLog.log("A11Y", "self-heal: re-registered service")
            }, HEAL_GAP_MS)
            Audit.record(Category.ACCESSIBILITY, "Re-registered Skynet's accessibility service", dedupeMs = 0)
            true
        }.getOrElse { DebugLog.log("A11Y", "self-heal failed: ${it.message}"); false }
    }

    /**
     * Banking mode coming back (FR-29): puts Skynet's entry back after a clean `disableSelf()`, which leaves
     * no "crashed" mark, so no 2 s gap is needed. Needs the adb grant.
     */
    fun enable(ctx: Context): Boolean = canSelfHeal(ctx) && writeEntry(ctx.applicationContext, present = true)

    /** Takes Skynet's entry out (used only when the service is listed but not bound, so disableSelf can't run). */
    fun disable(ctx: Context): Boolean = canSelfHeal(ctx) && writeEntry(ctx.applicationContext, present = false)

    /** What other apps see: Android lists Skynet among the enabled (bound) accessibility services. */
    fun enabledForApps(ctx: Context): Boolean = runCatching {
        val me = component(ctx)
        ctx.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            .getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo.serviceInfo.let { si -> ComponentName(si.packageName, si.name) } == me }
    }.getOrDefault(false)

    /** Adds or removes only Skynet's own entry in the enabled-services list. */
    private fun writeEntry(app: Context, present: Boolean): Boolean = runCatching {
        val cr = app.contentResolver
        val me = component(app)
        val others = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(':').filter { it.isNotBlank() && ComponentName.unflattenFromString(it) != me }
        Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            (if (present) others + me.flattenToString() else others).joinToString(":"))
        if (present) Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        true
    }.getOrElse { DebugLog.log("A11Y", "write ${if (present) "add" else "remove"} failed: ${it.message}"); false }

    const val HEAL_GAP_MS = 2000L
    @Volatile private var lastHealAt = -1_000_000L

    fun openSettings(ctx: Context) =
        ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
