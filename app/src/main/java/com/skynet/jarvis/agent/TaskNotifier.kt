/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.agent

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.core.Notifications
import com.skynet.jarvis.ui.MainActivity

/**
 * The ongoing "Skynet · Working on: <task>" notification with step progress and Cancel, or the
 * "Your turn" variant with Confirm / Cancel (they resolve the same confirmation as voice and the card).
 * Silent, low importance, updated in place only when something visible changed, removed when done.
 */
object TaskNotifier {
    private var lastKey: String? = null

    fun render(ctx: Context, s: AgentState) {
        val t = s.task
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (t == null || !t.showCard || t.phase.terminal || t.phase == Phase.LISTENING) {
            if (lastKey != null) { nm.cancel(Notifications.ID_TASK); lastKey = null }
            return
        }
        val c = t.confirmation?.takeIf { t.phase == Phase.YOUR_TURN }
        val key = "${t.id}|${t.phase}|${t.doneCount}|${t.steps.size}|${t.runningIndex}|${c?.id}|${t.detail}"
        if (key == lastKey) return
        lastKey = key
        runCatching { nm.notify(Notifications.ID_TASK, build(ctx, t, c)) }
            .onFailure { DebugLog.log("CARD", "notification failed: ${it.message}") }
    }

    private fun build(ctx: Context, t: TaskState, c: Confirmation?): Notification {
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(ctx, Notifications.CH_TASK)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(if (c != null) Notification.CATEGORY_REMINDER else Notification.CATEGORY_PROGRESS)
            .setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(
                Notification.Builder(ctx, Notifications.CH_TASK)
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setContentTitle(if (c != null) "Skynet · Your turn" else "Skynet · Working")
                    .build()
            )
        if (c != null) {
            b.setContentTitle("Skynet · Your turn")
                .setContentText(c.question)
                .setStyle(Notification.BigTextStyle().bigText(c.question))
                .addAction(Notification.Action.Builder(null, c.cancelLabel, action(ctx, TaskActionReceiver.DECLINE, t.id, c.id)).build())
                .addAction(Notification.Action.Builder(null, c.confirmLabel, action(ctx, TaskActionReceiver.CONFIRM, t.id, c.id)).build())
        } else {
            val total = t.steps.size
            val running = t.steps.getOrNull(t.runningIndex)?.label
            b.setContentTitle("Skynet · Working on: ${t.title}")
                .setContentText(t.detail ?: running ?: "Working…")
                .addAction(Notification.Action.Builder(null, "Cancel", action(ctx, TaskActionReceiver.CANCEL, t.id, 0)).build())
            if (total > 1) {
                b.setSubText("${t.doneCount}/$total").setProgress(total, t.doneCount, false)
            } else {
                b.setProgress(0, 0, true)
            }
        }
        promote(b)
        return b.build()
    }

    /** Android 16+ "live update" chip, if the platform offers it (compileSdk 35: reflection only). */
    private fun promote(b: Notification.Builder) {
        if (Build.VERSION.SDK_INT < 36) return
        runCatching {
            b.javaClass.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType).invoke(b, true)
        }
    }

    private fun action(ctx: Context, what: String, taskId: Int, confirmId: Int): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, what.hashCode() and 0xffff,
            Intent(ctx, TaskActionReceiver::class.java).setAction(what)
                .putExtra(TaskActionReceiver.EXTRA_TASK, taskId)
                .putExtra(TaskActionReceiver.EXTRA_CONFIRM, confirmId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}

/** Notification buttons: Cancel the running task, or answer its "your turn" question. */
class TaskActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val tracker = TaskTracker.shared
        val task = intent.getIntExtra(EXTRA_TASK, -1)
        val confirm = intent.getIntExtra(EXTRA_CONFIRM, -1)
        val acted = when (intent.action) {
            CONFIRM -> tracker.resolve(confirm, true)
            DECLINE -> tracker.resolve(confirm, false)
            // Cancel on the notification = stop everything (running, queued, open questions).
            CANCEL -> tracker.current?.takeIf { it.id == task && !it.phase.terminal }
                ?.let { JarvisApp.graph.coordinator.stopAll(); true } ?: false
            else -> false
        }
        DebugLog.log("CARD", "notification ${intent.action?.substringAfterLast('.')} → ${if (acted) "done" else "stale"}")
        if (!acted) context.getSystemService(NotificationManager::class.java)?.cancel(Notifications.ID_TASK)
    }

    companion object {
        const val CONFIRM = "com.skynet.jarvis.task.CONFIRM"
        const val DECLINE = "com.skynet.jarvis.task.DECLINE"
        const val CANCEL = "com.skynet.jarvis.task.CANCEL"
        const val EXTRA_TASK = "task"
        const val EXTRA_CONFIRM = "confirm"
    }
}
