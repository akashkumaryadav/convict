/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import com.skynet.jarvis.agent.Phase
import com.skynet.jarvis.agent.StepState
import com.skynet.jarvis.agent.TaskState
import com.skynet.jarvis.exec.Receipt
import com.skynet.jarvis.exec.ReceiptStatus

/**
 * What Home's "convict · …" terminal says: the live task if one runs, else the last receipt, else an
 * example to try. Pure, so the wording is JVM-tested. No message bodies or typed secrets ever reach it:
 * receipts hold titles and step labels only (FR-21).
 */
data class TerminalLine(val status: String, val heard: String, val badge: String?, val outcome: String?) {
    companion object {
        const val EXAMPLE = "Har roz subah 7 baje Rahul aur Priya ko good morning bhejo"
        private const val MAX_STEPS = 4

        fun of(task: TaskState?, last: Receipt?, listening: Boolean): TerminalLine {
            val live = task?.takeIf { !it.phase.terminal }
            if (live != null) {
                val heard = live.transcript?.takeIf { it.isNotBlank() } ?: live.title
                return when (live.phase) {
                    Phase.LISTENING -> TerminalLine("convict · listening", heard, null, null)
                    Phase.YOUR_TURN -> TerminalLine("convict · your turn", heard, "ASK", live.confirmation?.question ?: live.detail ?: "Waiting for you")
                    else -> {
                        val done = live.steps.count { it.state == StepState.DONE }
                        val now = live.steps.firstOrNull { it.state == StepState.RUNNING }?.label
                        val progress = when {
                            live.steps.size > 1 && now != null -> "${done + 1}/${live.steps.size} · $now"
                            now != null -> now
                            else -> live.detail ?: "Working…"
                        }
                        TerminalLine("convict · thinking", heard, "WORKING", progress)
                    }
                }
            }
            if (last != null) {
                val badge = when (last.status) {
                    ReceiptStatus.COMPLETED -> "DONE"
                    ReceiptStatus.FAILED -> "FAILED"
                    ReceiptStatus.STOPPED -> "STOPPED"
                    ReceiptStatus.HANDOFF -> "YOUR TURN"
                    ReceiptStatus.DECLINED -> "DECLINED"
                    ReceiptStatus.DUPLICATE -> "SKIPPED"
                }
                val outcome = last.reply?.takeIf { it.isNotBlank() }?.let(::firstLine)
                    ?: last.steps.takeIf { it.isNotEmpty() }?.let { s ->
                        s.take(MAX_STEPS).joinToString(" → ") { it.label.replaceFirstChar(Char::lowercase) } +
                            if (s.size > MAX_STEPS) " → …" else ""
                    }
                    ?: last.handoff
                return TerminalLine(if (listening) "convict · listening" else "convict · last request", last.title, badge, outcome)
            }
            return TerminalLine(if (listening) "convict · listening" else "convict · off", EXAMPLE, "TRY", "say it after “Convict”, or tap the orb")
        }

        private fun firstLine(s: String): String = s.lineSequence().first().let { if (it.length > 120) it.take(119) + "…" else it }
    }
}
