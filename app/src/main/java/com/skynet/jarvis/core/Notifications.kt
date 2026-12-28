/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.skynet.jarvis.events.NotificationActionReceiver
import com.skynet.jarvis.ui.MainActivity
import java.util.concurrent.atomic.AtomicInteger

object Notifications {
    const val CH_STATUS = "status"
    const val CH_ALERTS = "alerts"
    const val CH_SUGGEST = "suggestions"
    const val ID_ONGOING = 1
    const val ID_GESTURE = 2
    /** Live task progress / "your turn" (agent/TaskNotifier). */
    const val ID_TASK = 3
    const val CH_TASK = "task"
    /** Full-screen-intent fallback that opens the lock-screen panel. */
    const val ID_LOCK_LAUNCH = 4
    /** Banking mode: "Skynet paused for BHIM · Turn back on" (safety/BankingMode). One at a time. */
    const val ID_BANKING = 5
    private val nextId = AtomicInteger(100)

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_STATUS, "Skynet status", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERTS, "Skynet alerts", NotificationManager.IMPORTANCE_HIGH)
        )
        // Proactive suggestions: a quiet heads-up (no sound, no vibration). Max 3 a day, see suggest/.
        nm.createNotificationChannel(
            NotificationChannel(CH_SUGGEST, "Skynet suggestions", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Suggestions learned on this phone from what you do. Never more than 3 a day."
                setSound(null, null)
                enableVibration(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_TASK, "Skynet tasks in progress", NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null); enableVibration(false); setShowBadge(false)
            }
        )
    }

    private fun openApp(ctx: Context) = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    fun ongoing(ctx: Context, text: String): Notification =
        Notification.Builder(ctx, CH_STATUS)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Skynet")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openApp(ctx))
            .build()

    fun info(ctx: Context, text: String, title: String = "Skynet"): Int {
        val id = nextId.incrementAndGet()
        ctx.getSystemService(NotificationManager::class.java).notify(
            id,
            Notification.Builder(ctx, CH_ALERTS)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(openApp(ctx))
                .build()
        )
        return id
    }

    /** Notification whose button runs a registered [PendingActions] entry (also confirmable with 👍 gesture). */
    fun actionable(ctx: Context, text: String, buttonLabel: String, pendingId: Int) {
        val id = nextId.incrementAndGet()
        val pi = PendingIntent.getBroadcast(
            ctx, pendingId,
            Intent(ctx, NotificationActionReceiver::class.java)
                .putExtra(NotificationActionReceiver.EXTRA_PENDING_ID, pendingId)
                .putExtra(NotificationActionReceiver.EXTRA_NOTIF_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        ctx.getSystemService(NotificationManager::class.java).notify(
            id,
            Notification.Builder(ctx, CH_ALERTS)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Skynet")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .addAction(Notification.Action.Builder(null, buttonLabel, pi).build())
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
        )
    }

    /**
     * FR-29: Skynet's accessibility is off for a protected app and won't come back by itself. With the adb
     * grant the button turns it back on; without, it opens Accessibility settings. Quiet (status channel).
     */
    fun bankingPaused(ctx: Context, app: String, canReEnable: Boolean) {
        val pi = if (canReEnable) PendingIntent.getBroadcast(
            ctx, ID_BANKING,
            Intent(ctx, NotificationActionReceiver::class.java).putExtra(NotificationActionReceiver.EXTRA_A11Y_RETURN, true)
                .putExtra(NotificationActionReceiver.EXTRA_NOTIF_ID, ID_BANKING),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ) else PendingIntent.getActivity(
            ctx, ID_BANKING,
            Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val text = "Skynet turned its accessibility off so $app runs normally. " +
            if (canReEnable) "Tap to turn it back on." else "When you're done, turn Skynet back on in Accessibility."
        ctx.getSystemService(NotificationManager::class.java).notify(
            ID_BANKING,
            Notification.Builder(ctx, CH_STATUS)
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setContentTitle("Skynet paused for $app")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .addAction(Notification.Action.Builder(null, "Turn back on", pi).build())
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
        )
    }

    fun cancel(ctx: Context, id: Int) = ctx.getSystemService(NotificationManager::class.java).cancel(id)
}
