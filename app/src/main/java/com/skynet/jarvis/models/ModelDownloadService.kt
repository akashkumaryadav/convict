/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.models

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.core.Notifications
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Keeps multi-GB downloads alive when you leave the app; shows progress in the notification shade. */
class ModelDownloadService : LifecycleService() {
    private val jobs = mutableMapOf<String, Job>()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        startForeground(ID, notification("Preparing download…", -1), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

        if (intent?.action == ACTION_CANCEL) {
            jobs.values.forEach { it.cancel() }
            return START_NOT_STICKY
        }
        val opt = intent?.getStringExtra(EXTRA_URL)?.let { ModelCatalog.custom(it) }
            ?: intent?.getStringExtra(EXTRA_ID)?.let { ModelCatalog.byId(it) }
            ?: run { stopIfIdle(); return START_NOT_STICKY }
        if (jobs[opt.id]?.isActive == true) return START_NOT_STICKY

        val models = JarvisApp.graph.models
        jobs[opt.id] = lifecycleScope.launch {
            val watcher = launch {
                models.state.collect { states ->
                    val d = states.values.filterIsInstance<ModelState.Downloading>().firstOrNull() ?: return@collect
                    val pct = if (d.total > 0) (100 * d.done / d.total).toInt() else -1
                    update("${d.label}: ${d.done / 1_000_000} / ${d.total / 1_000_000} MB", pct)
                }
            }
            try {
                models.download(opt)
            } finally {
                watcher.cancel()
                jobs.remove(opt.id)
                val result = models.state.value[opt.kind]
                Notifications.info(this@ModelDownloadService, when (result) {
                    is ModelState.Installed -> "✅ ${opt.label} installed"
                    is ModelState.Failed -> "❌ ${opt.label}: ${result.message}"
                    else -> "${opt.label}: download paused — tap Download again to resume"
                })
                stopIfIdle()
            }
        }
        return START_NOT_STICKY
    }

    private fun stopIfIdle() {
        if (jobs.values.none { it.isActive }) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun notification(text: String, pct: Int): Notification =
        Notification.Builder(this, Notifications.CH_STATUS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Skynet · downloading model")
            .setContentText(text)
            .setOngoing(true)
            .setProgress(100, pct.coerceAtLeast(0), pct < 0)
            .build()

    private fun update(text: String, pct: Int) =
        getSystemService(NotificationManager::class.java).notify(ID, notification(text, pct))

    companion object {
        private const val ID = 3
        private const val EXTRA_ID = "model_id"
        private const val EXTRA_URL = "custom_url"
        private const val ACTION_CANCEL = "com.skynet.jarvis.CANCEL_DOWNLOADS"

        fun start(ctx: Context, opt: ModelOption) = ctx.startForegroundService(
            Intent(ctx, ModelDownloadService::class.java).apply {
                if (opt.id == "custom") putExtra(EXTRA_URL, opt.url) else putExtra(EXTRA_ID, opt.id)
            }
        )

        fun cancelAll(ctx: Context) = ctx.startForegroundService(
            Intent(ctx, ModelDownloadService::class.java).setAction(ACTION_CANCEL)
        )
    }
}
