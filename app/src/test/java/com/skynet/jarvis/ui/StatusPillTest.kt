/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui

import com.skynet.jarvis.brain.ModelStatus.Kind
import com.skynet.jarvis.exec.AssistantState
import org.junit.Assert.assertEquals
import org.junit.Test

/** FR-20 / FR-12: the header pill. */
class StatusPillTest {
    private fun pill(
        state: AssistantState = AssistantState.IDLE, listening: Boolean = false, gestures: Boolean = false,
        model: Kind = Kind.READY, modelForMs: Long = 60_000, stateForMs: Long = 0,
    ) = StatusPill.of(state, listening, gestures, model, modelForMs, stateForMs)

    @Test fun idleKeepsOnOffVisible() {
        assertEquals(Pill("○  OFF", PillTone.OFF), pill())
        assertEquals(Pill("●  ON", PillTone.ON), pill(listening = true))
        assertEquals(Pill("●  ON · ✋", PillTone.ON), pill(listening = true, gestures = true))
        assertEquals(Pill("✋  GESTURES", PillTone.ON), pill(gestures = true))
    }

    @Test fun everyStateHasAShortLabel() {
        val expected = mapOf(
            AssistantState.LISTENING to "LISTENING", AssistantState.WORKING to "WORKING",
            AssistantState.NEEDS_INPUT to "YOUR TURN", AssistantState.REVIEW to "REVIEW",
            AssistantState.COMPLETED to "DONE", AssistantState.STOPPED to "STOPPED", AssistantState.ERROR to "ERROR",
        )
        expected.forEach { (s, label) -> assertEquals(label, StatusPill.label(s)) }
        assertEquals(Pill("◐  WORKING", PillTone.BUSY), pill(AssistantState.WORKING, listening = true))
        assertEquals(Pill("◆  REVIEW", PillTone.ATTENTION), pill(AssistantState.REVIEW))
        assertEquals(Pill("◆  YOUR TURN · ✋", PillTone.ATTENTION), pill(AssistantState.NEEDS_INPUT, gestures = true))
        assertEquals(Pill("✕  ERROR", PillTone.ERROR), pill(AssistantState.ERROR))
        assertEquals(Pill("■  STOPPED", PillTone.OFF), pill(AssistantState.STOPPED))
    }

    @Test fun aFinishedTaskShowsBrieflyThenOnOffAgain() {
        // the tracker keeps the last result (for the card); the pill only flashes it
        assertEquals("✓  DONE", pill(AssistantState.COMPLETED, listening = true, stateForMs = 1_000).text)
        assertEquals("●  ON", pill(AssistantState.COMPLETED, listening = true, stateForMs = StatusPill.RESULT_MS + 1).text)
        assertEquals("○  OFF", pill(AssistantState.ERROR, stateForMs = StatusPill.RESULT_MS + 1).text)
        assertEquals("○  OFF", pill(AssistantState.STOPPED, stateForMs = StatusPill.RESULT_MS + 1).text)
        // states that need you never time out
        assertEquals("◆  REVIEW", pill(AssistantState.REVIEW, stateForMs = 600_000).text)
    }

    @Test fun modelLoadingShowsWhileIdle() {
        assertEquals(Pill("◌  MODEL LOADING", PillTone.BUSY), pill(listening = true, model = Kind.LOADING))
        // a task in progress wins over the model notice
        assertEquals("◐  WORKING", pill(AssistantState.WORKING, model = Kind.LOADING).text)
    }

    @Test fun missingOrFailedModelShowsBriefly() {
        assertEquals(Pill("!  NO MODEL", PillTone.ATTENTION), pill(model = Kind.MISSING, modelForMs = 1_000))
        assertEquals(Pill("✕  MODEL FAILED", PillTone.ERROR), pill(model = Kind.FAILED, modelForMs = 2_000))
        // …then the pill goes back to ON/OFF
        assertEquals("○  OFF", pill(model = Kind.MISSING, modelForMs = StatusPill.MODEL_NOTICE_MS + 1).text)
        // not for a split second at start-up while the model check runs
        assertEquals("○  OFF", pill(model = Kind.MISSING, modelForMs = 100).text)
    }
}
