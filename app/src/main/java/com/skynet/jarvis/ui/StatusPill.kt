/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui

import com.skynet.jarvis.brain.ModelStatus
import com.skynet.jarvis.exec.AssistantState

enum class PillTone { OFF, ON, BUSY, ATTENTION, ERROR }

data class Pill(val text: String, val tone: PillTone)

/**
 * The header pill (FR-20, FR-12): what Skynet is doing right now in one or two words, with a glyph so
 * colour never carries meaning alone. Idle, it shows whether listening / gestures are on (ON / OFF).
 * A model that is loading shows while idle; a missing or failed model shows briefly. Pure.
 */
object StatusPill {
    /** How long a missing / failed model is announced. */
    const val MODEL_NOTICE_MS = 4_800L
    /** …but not for the moment at start-up before the model check has run. */
    const val MODEL_SETTLE_MS = 800L
    /** A finished task's result (DONE / STOPPED / ERROR) shows this long, then ON / OFF again. */
    const val RESULT_MS = 4_000L

    fun label(s: AssistantState): String = when (s) {
        AssistantState.IDLE -> "IDLE"
        AssistantState.LISTENING -> "LISTENING"
        AssistantState.WORKING -> "WORKING"
        AssistantState.NEEDS_INPUT -> "YOUR TURN"
        AssistantState.REVIEW -> "REVIEW"
        AssistantState.COMPLETED -> "DONE"
        AssistantState.STOPPED -> "STOPPED"
        AssistantState.ERROR -> "ERROR"
    }

    private fun glyph(s: AssistantState): String = when (s) {
        AssistantState.IDLE, AssistantState.LISTENING -> "●"
        AssistantState.WORKING -> "◐"
        AssistantState.NEEDS_INPUT, AssistantState.REVIEW -> "◆"
        AssistantState.COMPLETED -> "✓"
        AssistantState.STOPPED -> "■"
        AssistantState.ERROR -> "✕"
    }

    private fun tone(s: AssistantState): PillTone = when (s) {
        AssistantState.IDLE, AssistantState.COMPLETED -> PillTone.ON
        AssistantState.LISTENING, AssistantState.WORKING -> PillTone.BUSY
        AssistantState.NEEDS_INPUT, AssistantState.REVIEW -> PillTone.ATTENTION
        AssistantState.STOPPED -> PillTone.OFF
        AssistantState.ERROR -> PillTone.ERROR
    }

    /**
     * @param listening the wake-word service is on; @param gestures gesture control is on;
     * @param modelForMs how long the model has been in [model]; @param stateForMs how long Skynet has been in [state].
     */
    fun of(
        state: AssistantState, listening: Boolean, gestures: Boolean, model: ModelStatus.Kind, modelForMs: Long, stateForMs: Long = 0,
    ): Pill {
        val hand = if (gestures) " · ✋" else ""
        val result = state == AssistantState.COMPLETED || state == AssistantState.STOPPED || state == AssistantState.ERROR
        if (result && stateForMs > RESULT_MS) return of(AssistantState.IDLE, listening, gestures, model, modelForMs)
        val quiet = state == AssistantState.IDLE || state == AssistantState.COMPLETED || state == AssistantState.STOPPED
        if (quiet) modelNotice(model, modelForMs)?.let { return it }
        if (state != AssistantState.IDLE) return Pill("${glyph(state)}  ${label(state)}$hand", tone(state))
        return when {
            listening -> Pill("●  ON$hand", PillTone.ON)
            gestures -> Pill("✋  GESTURES", PillTone.ON)
            else -> Pill("○  OFF", PillTone.OFF)
        }
    }

    private fun modelNotice(model: ModelStatus.Kind, forMs: Long): Pill? {
        val brief = forMs in MODEL_SETTLE_MS until MODEL_NOTICE_MS
        return when {
            model == ModelStatus.Kind.LOADING -> Pill("◌  MODEL LOADING", PillTone.BUSY)
            model == ModelStatus.Kind.MISSING && brief -> Pill("!  NO MODEL", PillTone.ATTENTION)
            model == ModelStatus.Kind.FAILED && brief -> Pill("✕  MODEL FAILED", PillTone.ERROR)
            else -> null
        }
    }
}
