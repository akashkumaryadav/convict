/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

/** Why an agent session ended by itself (FR-33). */
enum class SessionEnd(val en: String, val hi: String) {
    NO_PROGRESS("I stopped: nothing happened for 5 minutes.", "मैं रुक गया: 5 मिनट तक कुछ आगे नहीं बढ़ा।"),
    SCREEN_OFF("I stopped because the screen turned off.", "स्क्रीन बंद हो गई, इसलिए मैं रुक गया।"),
}

/**
 * An agent session = a request that drives the screen (FR-32, FR-33). The Android side arms the
 * touch watcher and the screen-off receiver in [started] and drops both in [ended], so neither
 * costs anything while no session runs.
 */
interface SessionHooks {
    fun started()
    fun ended()

    object None : SessionHooks {
        override fun started() = Unit
        override fun ended() = Unit
    }
}

/**
 * Tells the user's touches from the ones Skynet dispatched itself (synthetic taps and swipes reach
 * the touch watcher too). Every dispatch opens a window of its duration + [MARGIN_MS]; a touch
 * inside any open window is ours. Thread-safe.
 */
class SelfTouches(private val now: () -> Long) {
    @Volatile private var until = Long.MIN_VALUE

    @Synchronized fun dispatched(durationMs: Long) {
        until = maxOf(until, now() + durationMs + MARGIN_MS)
    }

    fun isUser(): Boolean = now() > until

    companion object {
        /** Dispatch latency + the touch watcher's own event delay. */
        const val MARGIN_MS = 250L
    }
}
