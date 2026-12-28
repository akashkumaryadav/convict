/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.cursor

import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import com.skynet.jarvis.exec.Coordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * os.Screen's [ActionVisualizer] on the phone: first the Coordinator's checkpoint (a takeover pauses
 * here, FR-32; every act counts as progress, FR-33), then — if "Show agent cursor" is on — the
 * cursor glides to the target and the act waits for it to arrive (≤ [Fitts.MAX_MS]; 0 with
 * animations off). Afterwards, the ripple.
 */
class AgentVisualizer(
    private val coordinator: Coordinator,
    private val enabled: () -> Boolean,
) : ActionVisualizer {
    private val main = Handler(Looper.getMainLooper())

    override suspend fun before(bounds: Rect?, label: String, kind: ActKind) {
        coordinator.checkpoint()
        if (!enabled()) return
        val travel = withContext(Dispatchers.Main.immediate) { CursorOverlay.moveTo(bounds, label, kind) }
        if (travel > 0) delay(travel)
        withContext(Dispatchers.Main.immediate) { CursorOverlay.act() }
    }

    override fun after(ok: Boolean) {
        if (enabled()) main.post { CursorOverlay.done(ok) }
    }
}
