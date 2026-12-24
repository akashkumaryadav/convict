/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import java.util.Locale

/** Words for the Receipts list (FR-21). Pure, so the screen only lays them out. */
object ReceiptFormat {
    fun source(s: Source): String = when (s) {
        Source.VOICE -> "Voice"
        Source.TYPED -> "Typed"
        Source.UI -> "App"
        Source.GESTURE -> "Gesture"
        Source.ROUTINE -> "Routine"
        Source.SUGGESTION -> "Suggestion"
        Source.RULE -> "Automation"
    }

    fun status(s: ReceiptStatus): String = when (s) {
        ReceiptStatus.COMPLETED -> "Done"
        ReceiptStatus.FAILED -> "Failed"
        ReceiptStatus.STOPPED -> "Stopped"
        ReceiptStatus.HANDOFF -> "Your turn"
        ReceiptStatus.DECLINED -> "Declined"
        ReceiptStatus.DUPLICATE -> "Skipped (duplicate)"
    }

    /** Glyph paired with every status (colour never carries meaning alone). */
    fun glyph(s: StepStatus): String = when (s) {
        StepStatus.OK -> "✓"
        StepStatus.UNCONFIRMED -> "◐"
        StepStatus.FAILED -> "✕"
        StepStatus.HANDOFF -> "✋"
        StepStatus.SKIPPED -> "–"
    }

    fun glyph(s: ReceiptStatus): String = when (s) {
        ReceiptStatus.COMPLETED -> "✓"
        ReceiptStatus.FAILED -> "✕"
        ReceiptStatus.STOPPED -> "■"
        ReceiptStatus.HANDOFF -> "✋"
        ReceiptStatus.DECLINED -> "–"
        ReceiptStatus.DUPLICATE -> "="
    }

    /** Worth a look: it didn't simply complete (failed, your turn, stopped) or a step went unconfirmed. */
    fun needsLook(r: Receipt): Boolean =
        r.status == ReceiptStatus.FAILED || r.status == ReceiptStatus.HANDOFF || r.status == ReceiptStatus.STOPPED ||
            r.steps.any { it.status == StepStatus.UNCONFIRMED || it.status == StepStatus.FAILED }

    fun duration(ms: Long): String = when {
        ms < 60_000 -> String.format(Locale.US, "%.1f s", ms.coerceAtLeast(0) / 1000.0)
        else -> "${ms / 60_000} min"
    }

    /** "Voice · Done · 1.2 s" (+ " · ×3" for a gesture burst). */
    fun headline(r: Receipt): String =
        "${source(r.source)} · ${status(r.status)} · ${duration(r.endedAt - r.startedAt)}" + if (r.repeats > 1) " · ×${r.repeats}" else ""

    /** "✓  Open YouTube\n    expected: youtube in front · saw: youtube in front". */
    fun step(s: StepReceipt): String =
        "${glyph(s.status)}  ${s.label}\n    expected: ${s.expected} · saw: ${s.observed}" +
            if (s.attempts > 1) " · ${s.attempts} tries" else ""
}
