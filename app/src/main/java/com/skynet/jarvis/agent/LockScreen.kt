/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.agent

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.exec.UnlockGate
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.core.Notifications
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The phone is locked: quick requests run from the lock-screen panel; anything sensitive
 * ([com.skynet.jarvis.exec.Risk.needsUnlock]) asks for a real unlock first and continues only if it succeeds.
 * Every unlock request and every command run without unlocking is recorded in the access log.
 */
object LockScreen : UnlockGate {
    private val app get() = JarvisApp.instance

    override fun locked(): Boolean =
        app.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    /** Wake word / Talk fired: on a locked phone, bring up the panel (if the setting allows). */
    fun onWake(ctx: Context, trigger: String) {
        if (!locked() || !JarvisApp.graph.prefs.lockScreenPanel) return
        if (LockPanelActivity.current != null) return
        Audit.record(Category.OTHER, "Lock screen: Skynet panel opened", trigger, dedupeMs = 0)
        launchPanel(ctx)
    }

    override suspend fun unlock(what: String): Boolean {
        Audit.record(Category.OTHER, "Lock screen: asked you to unlock", what, dedupeMs = 0)
        DebugLog.log("LOCK", "unlock needed for: $what")
        val panel = LockPanelActivity.current ?: run {
            launchPanel(app)
            withTimeoutOrNull(PANEL_WAIT_MS) { LockPanelActivity.created.await() }
        }
        if (panel == null) {
            DebugLog.log("LOCK", "no panel → can't ask for an unlock")
            Audit.record(Category.OTHER, "Lock screen: unlock not possible, cancelled", what, dedupeMs = 0)
            return false
        }
        val ok = withTimeoutOrNull(UNLOCK_WAIT_MS) { withContext(Dispatchers.Main) { panel.requestUnlock() } } ?: false
        Audit.record(Category.OTHER, if (ok) "Lock screen: unlocked, continuing" else "Lock screen: unlock cancelled", what, dedupeMs = 0)
        return ok
    }

    override fun ranLocked(what: String) {
        Audit.record(Category.OTHER, "Lock screen: ran without unlocking", what, dedupeMs = 0)
    }

    private fun launchPanel(ctx: Context) {
        if (LockPanelActivity.created.isCompleted) LockPanelActivity.created = CompletableDeferred()
        val intent = Intent(ctx, LockPanelActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        // Background activity start works while the accessibility service is bound (or with
        // "Display over other apps"); otherwise a full-screen-intent notification opens it.
        runCatching { ctx.startActivity(intent) }.onFailure { DebugLog.log("LOCK", "panel start failed: ${it.message}") }
        JarvisApp.graph.scope.launch {
            delay(900)
            if (LockPanelActivity.current == null && locked()) fullScreenFallback(ctx, intent)
        }
    }

    private fun fullScreenFallback(ctx: Context, intent: Intent) {
        DebugLog.log("LOCK", "panel via full-screen notification")
        val pi = PendingIntent.getActivity(ctx, 77, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(ctx, Notifications.CH_ALERTS)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Skynet")
            .setContentText("Listening…")
            .setCategory(Notification.CATEGORY_STATUS)
            .setFullScreenIntent(pi, true)
            .setTimeoutAfter(LockPanelActivity.MAX_LIFETIME_MS)
            .setAutoCancel(true)
            .build()
        runCatching { ctx.getSystemService(NotificationManager::class.java)?.notify(Notifications.ID_LOCK_LAUNCH, n) }
    }

    private const val PANEL_WAIT_MS = 4_000L
    private const val UNLOCK_WAIT_MS = 60_000L
}
