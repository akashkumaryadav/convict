/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.cursor

import android.graphics.Rect

/**
 * Called by os.Screen right before and after every screen act (tap, type, submit, scroll) — the
 * agent cursor (FR-31) and the takeover checkpoint (FR-32) hang off it. [before] may suspend for
 * at most the cursor's travel time (≤ [Fitts.MAX_MS]); built-in fast actions never call it.
 */
interface ActionVisualizer {
    /** [bounds] = the target on screen (null = the whole screen, e.g. a swipe). */
    suspend fun before(bounds: Rect?, label: String, kind: ActKind)
    fun after(ok: Boolean)

    object None : ActionVisualizer {
        override suspend fun before(bounds: Rect?, label: String, kind: ActKind) = Unit
        override fun after(ok: Boolean) = Unit
    }
}
