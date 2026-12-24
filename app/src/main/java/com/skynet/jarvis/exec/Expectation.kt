/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

/**
 * What a step should visibly change (FR-01, FR-03, FR-15). The [Verifier] observes it; the next step
 * starts only once it holds. [strict] ones must hold even on the last step; the others, on the last
 * step, are reported honestly as "not confirmed" instead of failing the whole command.
 */
sealed interface Expectation {
    val timeoutMs: Long get() = SHORT_MS
    val strict: Boolean get() = true

    /** "YouTube" is in front. */
    data class AppInFront(val app: String) : Expectation {
        override val timeoutMs: Long get() = APP_MS
    }

    /** The search query shows on screen (best effort: intents sometimes hide it). */
    data class QueryVisible(val query: String) : Expectation {
        override val strict: Boolean get() = false
    }

    /** Media volume is at [target] (a step on the phone's scale, or a percentage). */
    data class VolumeIs(val target: Int, val percent: Boolean) : Expectation

    /** Media volume moved up (+1) or down (-1), or already sits at that end. */
    data class VolumeChanged(val direction: Int) : Expectation

    /** The focused field contains the text (password fields hide it, so not strict). */
    data class TextEntered(val text: String) : Expectation {
        override val strict: Boolean get() = false
    }

    /** Something on screen changed and settled. */
    data object ScreenChanged : Expectation {
        override val strict: Boolean get() = false
    }

    /** Nothing observable (a call, a spoken answer); the executor's own result counts. */
    data object Nothing : Expectation

    /** For receipts; never contains typed text. */
    fun describe(): String = when (this) {
        is AppInFront -> "$app in front"
        is QueryVisible -> "results for “$query” on screen"
        is VolumeIs -> if (percent) "volume at $target%" else "volume at $target"
        is VolumeChanged -> if (direction > 0) "volume up" else "volume down"
        is TextEntered -> "text in the field"
        ScreenChanged -> "screen changes"
        Nothing -> "—"
    }

    companion object {
        const val APP_MS = 4_000L
        const val SHORT_MS = 1_500L
    }
}
