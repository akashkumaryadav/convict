/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import android.os.SystemClock

/**
 * Per-turn latency trace. Each voice/typed turn calls [begin]; every stage then calls [mark],
 * which logs `+<since turn start> ms (Δ<since previous mark>) stage` under the "PERF" tag
 * so Debug → Log shows exactly where the time went (wake → speech end → parse → LLM → action).
 */
object Perf {
    @Volatile private var turnStart = 0L
    @Volatile private var last = 0L
    @Volatile private var label = ""

    val active: Boolean get() = turnStart != 0L

    fun now(): Long = SystemClock.elapsedRealtime()

    /** Starts a new turn trace (wake word, Talk button, typed command...). */
    fun begin(what: String) {
        val t = now()
        turnStart = t
        last = t
        label = what
        DebugLog.log("PERF", "▶ $what")
    }

    /** Logs a stage. If no turn is active, the stage is logged with absolute deltas only. */
    fun mark(stage: String, detail: String? = null) {
        val t = now()
        val start = turnStart
        val since = if (start == 0L) 0 else t - start
        val delta = if (last == 0L) 0 else t - last
        last = t
        DebugLog.log("PERF", "+${since}ms (Δ${delta}) $stage${detail?.let { " · $it" } ?: ""}")
    }

    /** Logs a self-timed stage (e.g. LLM prefill) without moving the turn cursor. */
    fun span(stage: String, millis: Long, detail: String? = null) =
        DebugLog.log("PERF", "  $stage ${millis}ms${detail?.let { " · $it" } ?: ""}")

    /** Ends the turn: logs the total. */
    fun end(stage: String = "turn done") {
        mark(stage, "total ${if (turnStart == 0L) 0 else now() - turnStart}ms · $label")
        turnStart = 0L
        last = 0L
    }
}
