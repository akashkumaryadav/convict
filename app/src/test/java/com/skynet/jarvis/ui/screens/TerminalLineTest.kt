/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import com.skynet.jarvis.agent.Phase
import com.skynet.jarvis.agent.StepState
import com.skynet.jarvis.agent.TaskState
import com.skynet.jarvis.agent.TaskStep
import com.skynet.jarvis.exec.Receipt
import com.skynet.jarvis.exec.ReceiptStatus
import com.skynet.jarvis.exec.Source
import com.skynet.jarvis.exec.StepReceipt
import com.skynet.jarvis.exec.StepStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TerminalLineTest {
    private fun receipt(status: ReceiptStatus, steps: List<String>, reply: String? = null) = Receipt(
        requestId = "r", source = Source.VOICE, title = "Papa ko call karna jab meri call khatam ho",
        startedAt = 0, endedAt = 1, status = status, reply = reply,
        steps = steps.map { StepReceipt(it, "", "", StepStatus.OK) },
    )

    @Test fun nothingYetOffersAnExample() {
        val t = TerminalLine.of(null, null, listening = true)
        assertEquals("convict · listening", t.status)
        assertEquals(TerminalLine.EXAMPLE, t.heard)
        assertEquals("TRY", t.badge)
        assertEquals("convict · off", TerminalLine.of(null, null, listening = false).status)
    }

    @Test fun lastReceiptShowsWhatWasHeardAndTheSteps() {
        val t = TerminalLine.of(null, receipt(ReceiptStatus.COMPLETED, listOf("Call ends", "Wait 2.5 s", "Call Papa")), listening = true)
        assertEquals("Papa ko call karna jab meri call khatam ho", t.heard)
        assertEquals("DONE", t.badge)
        assertEquals("call ends → wait 2.5 s → call Papa", t.outcome)
    }

    @Test fun aReplyWinsOverStepsAndLongStepListsAreCut() {
        assertEquals("Volume is 5 of 15", TerminalLine.of(null, receipt(ReceiptStatus.COMPLETED, listOf("a"), "Volume is 5 of 15\nmore"), true).outcome)
        val long = TerminalLine.of(null, receipt(ReceiptStatus.FAILED, listOf("A", "B", "C", "D", "E")), true)
        assertEquals("a → b → c → d → …", long.outcome)
        assertEquals("FAILED", long.badge)
    }

    @Test fun aLiveTaskShowsProgress() {
        val task = TaskState(1, "Open settings and tap network", Phase.WORKING,
            steps = listOf(TaskStep("Open Settings", StepState.DONE), TaskStep("Tap Network", StepState.RUNNING)),
            transcript = "open settings and then tap network")
        val t = TerminalLine.of(task, receipt(ReceiptStatus.COMPLETED, listOf("x")), listening = true)
        assertEquals("convict · thinking", t.status)
        assertEquals("open settings and then tap network", t.heard)
        assertEquals("WORKING", t.badge)
        assertEquals("2/2 · Tap Network", t.outcome)
    }

    @Test fun aFinishedTaskFallsBackToTheReceipt() {
        val task = TaskState(1, "x", Phase.DONE)
        assertEquals("DONE", TerminalLine.of(task, receipt(ReceiptStatus.COMPLETED, listOf("y")), true).badge)
    }

    @Test fun listeningHasNoResultLineYet() {
        val t = TerminalLine.of(TaskState(2, "…", Phase.LISTENING, transcript = "Har roz subah"), null, true)
        assertEquals("Har roz subah", t.heard)
        assertNull(t.badge); assertNull(t.outcome)
    }
}
