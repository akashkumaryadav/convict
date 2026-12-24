/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.agent

import android.content.Context
import com.skynet.jarvis.core.JarvisApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Wires the [TaskTracker] to its views: the floating card and the ongoing notification. One idle
 * StateFlow collector (no polling, no work while nothing happens); windows exist only on demand.
 */
object TaskUi {
    private var job: Job? = null

    fun install(ctx: Context) {
        if (job != null) return
        val g = JarvisApp.graph
        g.coordinator.unlockGate = LockScreen
        val app = ctx.applicationContext
        job = g.scope.launch(Dispatchers.Main) {
            TaskTracker.shared.state.collect { s ->
                runCatching { TaskOverlay.render(s) }
                runCatching { TaskNotifier.render(app, s) }
            }
        }
    }

    /** Kill switch: drop everything on screen now. */
    fun shutdown() {
        TaskTracker.shared.clear()
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            TaskOverlay.removeNow()
            LockPanelActivity.current?.finish()
        }
    }
}
