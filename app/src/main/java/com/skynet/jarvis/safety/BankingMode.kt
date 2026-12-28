/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.safety

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import com.skynet.jarvis.actions.A11y
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Notifications
import com.skynet.jarvis.core.Resources
import com.skynet.jarvis.exec.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Banking mode on the phone (FR-27…29): the Android side of [StepAside]. Banking and UPI apps (BHIM)
 * refuse to run while a non-Play-Store accessibility service is on. Skynet doesn't hide from that check:
 * it genuinely turns its service off while such an app is in front, and back on when it leaves.
 *
 * Costs nothing while no protected app is in use: no receivers, alarms or polls.
 */
object BankingMode {
    @Volatile private var core: StepAside? = null
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun init(ctx: Context) {
        app = ctx.applicationContext
        ProtectedApps.init(app)
        core = StepAside(AndroidPort(app), ProtectedApps, WallClock, scope, Resources)
    }

    /** Accessibility is off because Skynet stepped aside (A11y.selfHeal must not undo it). */
    val holdingOff: Boolean get() = core?.holdingOff == true

    /** The protected app Skynet stepped aside for, while it does. */
    fun pausedFor(): String? = core?.takeIf { it.holdingOff }?.asideFor?.let(ProtectedApps::label)

    /** Package believed in front while aside (the service can't tell us then). */
    fun asideFor(): String? = core?.takeIf { it.holdingOff }?.asideFor

    fun explain(ctx: Context): String? = pausedFor()?.let {
        val auto = A11y.canSelfHeal(ctx) && hasUsageAccess(ctx)
        "Paused while $it is open (banking mode). " +
            if (auto) "It comes back on by itself when you leave $it." else "Tap “Turn back on” in the notification when you're done."
    }

    /** Gesture targets that need accessibility: say why they don't work, once per episode. */
    fun takePauseNotice(): String? = core?.takePauseNotice()

    // ── hooks ──

    /** JarvisAccessibilityService: a protected app came to the front. */
    fun onProtectedForeground(pkg: String) {
        DebugLog.log("BANKING", "$pkg in front → stepping aside")
        core?.onProtectedForeground(pkg)
    }

    fun onServiceConnected() { core?.onServiceConnected() }

    /** Would [intent] bring up a protected app (directly, or through the "Open with" chooser)? */
    fun protectedTarget(intent: Intent): String? = runCatching {
        val pm = app.packageManager
        val direct = intent.`package` ?: intent.component?.packageName
        @Suppress("DEPRECATION")
        val resolved = direct ?: pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        val handlers = if (direct != null) emptyList()
            else @Suppress("DEPRECATION") pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).map { it.activityInfo.packageName }
        if (!ProtectedApps.launchTouchesProtected(resolved, handlers)) null
        else resolved?.takeIf(ProtectedApps::isProtected) ?: handlers.first(ProtectedApps::isProtected)
    }.getOrNull()

    /**
     * FR-28: before Skynet opens a protected app, accessibility goes off (≤800 ms), then the app starts.
     * Started from the application context (Skynet may open activities from the background with
     * "Display over apps"; the accessibility exemption is gone by then).
     */
    suspend fun launch(intent: Intent) {
        protectedTarget(intent)?.let { core?.stepAside(it) }
        app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /**
     * For callers that can't wait (os/DeviceControl): steps aside and launches in the background.
     * @return false when [intent] isn't for a protected app (the caller launches as usual).
     */
    fun launchIfProtected(intent: Intent): Boolean {
        val pkg = protectedTarget(intent) ?: return false
        scope.launch {
            core?.stepAside(pkg)
            runCatching { app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { DebugLog.log("BANKING", "launch $pkg failed: ${it.message}") }
        }
        return true
    }

    /** The notice's "Turn back on" (only offered with the adb grant). */
    fun returnFromNotice(ctx: Context) {
        scope.launch {
            if (core?.returnNow() != true) {
                Notifications.info(ctx, "Couldn't turn accessibility back on by itself. Open Settings → Accessibility → Skynet.")
            }
        }
    }

    fun hasUsageAccess(ctx: Context): Boolean = runCatching {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        val mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        if (mode == AppOpsManager.MODE_DEFAULT) ctx.checkSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
        else mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    /** Launchable apps, for the Setup suggestions (off the main thread). */
    fun installedApps(ctx: Context): List<AppInfo> = runCatching {
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { AppInfo(it.activityInfo.packageName, it.loadLabel(pm).toString().trim()) }
            .distinctBy { it.pkg }
    }.getOrDefault(emptyList())

    private object WallClock : Clock {
        override fun now(): Long = System.currentTimeMillis()
        override suspend fun sleep(ms: Long) = delay(ms)
    }

    private class AndroidPort(private val ctx: Context) : StepAside.Port {
        /** Bound, listed in Settings (apps may read that list directly), or reported by AccessibilityManager. */
        override fun serviceOn() =
            JarvisAccessibilityService.instance != null || A11y.enabledInSettings(ctx) || A11y.enabledForApps(ctx)

        override fun disableSelf(): Boolean {
            // The clean path (as the kill switch does): Android unbinds us without a "crashed" mark.
            JarvisAccessibilityService.instance?.let { svc -> return runCatching { svc.disableSelf(); true }.getOrDefault(false) }
            return A11y.enabledInSettings(ctx) && A11y.disable(ctx)
        }

        override fun canReEnable() = A11y.canSelfHeal(ctx)
        override fun reEnable() = A11y.enable(ctx)
        override fun hasUsageAccess() = hasUsageAccess(ctx)

        override fun usageEvents(sinceMs: Long): List<UsageEv>? {
            if (!hasUsageAccess()) return null
            return runCatching {
                val usm = ctx.getSystemService(UsageStatsManager::class.java)
                val it = usm.queryEvents(sinceMs, System.currentTimeMillis())
                val e = UsageEvents.Event()
                val out = ArrayList<UsageEv>()
                while (it.hasNextEvent()) {
                    it.getNextEvent(e)
                    val kind = when (e.eventType) {
                        UsageEvents.Event.ACTIVITY_RESUMED -> UsageEv.Kind.RESUMED
                        UsageEvents.Event.ACTIVITY_PAUSED -> UsageEv.Kind.PAUSED
                        UsageEvents.Event.ACTIVITY_STOPPED -> UsageEv.Kind.STOPPED
                        else -> null
                    } ?: continue
                    out += UsageEv(e.packageName, kind, e.timeStamp)
                }
                out
            }.getOrNull()
        }

        override fun notifyPaused(app: String, canReEnable: Boolean) = Notifications.bankingPaused(ctx, app, canReEnable)
        override fun clearPausedNotice() = Notifications.cancel(ctx, Notifications.ID_BANKING)
        override fun audit(what: String) = Audit.record(Category.ACCESSIBILITY, what, source = "BankingMode", dedupeMs = 0)
    }
}
