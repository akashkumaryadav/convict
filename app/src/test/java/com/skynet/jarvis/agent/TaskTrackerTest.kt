/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskTrackerTest {
    private val t = TaskTracker()
    private val task get() = t.current!!

    @Test fun voiceTurnBecomesTheTask() {
        t.sessionStarted()
        val id = t.listening()
        assertEquals(Phase.LISTENING, task.phase)
        assertFalse(task.showCard)
        t.heard("open youtube and search mkbhd")
        assertEquals("Open youtube and search mkbhd", task.title)
        val same = t.begin("open youtube and search mkbhd", listOf("Open YouTube", "Search “mkbhd”"), showCard = true)
        assertEquals(id, same)
        assertEquals(Phase.WORKING, task.phase)
        assertEquals("open youtube and search mkbhd", task.transcript)
        assertEquals(listOf(StepState.PENDING, StepState.PENDING), task.steps.map { it.state })
    }

    @Test fun stepsRunDoneAndFinish() {
        t.begin("chain", listOf("a", "b", "c"), showCard = true)
        t.stepRunning(0)
        assertEquals(0, task.runningIndex)
        t.stepDone(0); t.stepRunning(1)
        assertEquals(1, task.doneCount)
        t.stepDone(1); t.stepRunning(2); t.stepDone(2)
        t.finish("Done.", ok = true)
        assertEquals(Phase.DONE, task.phase)
        assertEquals(3, task.doneCount)
        assertEquals("Done.", task.reply)
    }

    @Test fun failedStepSkipsTheRest() {
        t.begin("chain", listOf("a", "b", "c"), showCard = true)
        t.stepRunning(0); t.stepDone(0); t.stepRunning(1)
        t.stepFailed(1, "I couldn't find Papa in your contacts.")
        assertEquals(listOf(StepState.DONE, StepState.FAILED, StepState.SKIPPED), task.steps.map { it.state })
        assertEquals("I couldn't find Papa in your contacts.", task.steps[1].reason)
        t.finish("Step 2 didn't work.", ok = false)
        assertEquals(Phase.FAILED, task.phase)
    }

    @Test fun terminalTasksAreFrozen() {
        t.begin("x", listOf("a", "b"), showCard = true)
        t.finish("ok", ok = true)
        t.stepFailed(0, "late")
        t.detail("late")
        assertEquals(Phase.DONE, task.phase)
        assertEquals(listOf(StepState.DONE, StepState.DONE), task.steps.map { it.state })
        assertNull(task.detail)
    }

    @Test fun finishWithoutOkSkipsPending() {
        t.begin("x", listOf("a", "b"), showCard = true)
        t.stepRunning(0)
        t.finish("nope", ok = false)
        assertEquals(listOf(StepState.FAILED, StepState.SKIPPED), task.steps.map { it.state })
    }

    @Test fun cancelStopsTheJobAndStaleIdsAreIgnored() {
        val id = t.begin("x", listOf("a", "b"), showCard = true)
        var stopped = false
        t.setCanceller { stopped = true }
        t.stepRunning(0)
        assertFalse(t.cancel(id + 1))
        assertTrue(t.cancel(id))
        assertTrue(stopped)
        assertEquals(Phase.CANCELLED, task.phase)
        assertEquals(listOf(StepState.SKIPPED, StepState.SKIPPED), task.steps.map { it.state })
        // A cancelled task stays cancelled when the router finishes afterwards.
        t.finish("Okay, cancelled.", ok = true)
        assertEquals(Phase.CANCELLED, task.phase)
        assertFalse(t.cancel(id))
    }

    @Test fun sessionEndDropsAnUnusedListeningTask() {
        t.sessionStarted(); t.listening()
        t.sessionEnded()
        assertNull(t.current)
        assertFalse(t.state.value.sessionActive)
        // A finished task stays (the card collapses on its own timer).
        t.sessionStarted(); t.begin("x", listOf("a"), true); t.finish("ok", true); t.sessionEnded()
        assertEquals(Phase.DONE, task.phase)
    }

    @Test fun silentFollowUpBringsBackTheLastResult() {
        t.sessionStarted()
        t.listening(); t.heard("torch on")
        val id = t.begin("torch on", listOf("Turn the torch on"), showCard = false)
        t.finish("Okay.", ok = true)
        t.listening() // follow-up window
        assertEquals(Phase.LISTENING, task.phase)
        t.sessionEnded() // nobody spoke
        assertEquals(id, task.id)
        assertEquals("Okay.", task.reply)
        // A new conversation never brings back the previous one's result.
        t.sessionStarted(); t.listening(); t.sessionEnded()
        assertNull(t.current)
    }

    @Test fun screenPlanReplacesASingleStep() {
        t.begin("in youtube search lofi", listOf("In youtube search lofi"), showCard = true)
        t.stepRunning(0)
        t.plan("in youtube search lofi", listOf("Open Youtube", "Search “lofi”"))
        assertEquals(listOf("Open Youtube", "Search “lofi”"), task.steps.map { it.label })
        t.planStep(0, StepState.RUNNING); t.planStep(0, StepState.DONE)
        t.planStep(1, StepState.RUNNING); t.planStep(1, StepState.FAILED, "not found")
        assertEquals(listOf(StepState.DONE, StepState.FAILED), task.steps.map { it.state })
        assertEquals("not found", task.steps[1].reason)
    }

    @Test fun singleActionFailureKeepsThePlannedStepsReason() {
        t.begin("open clock and tap send", listOf("Open clock and tap send"), showCard = true)
        t.stepRunning(0)
        t.plan("open clock and tap send", listOf("Open Clock", "Tap “send”"))
        t.planStep(0, StepState.DONE); t.planStep(1, StepState.RUNNING)
        t.planStep(1, StepState.FAILED, "I can't see send on the screen.")
        t.failCurrent("I can't see send on the screen.")
        assertEquals(listOf(StepState.DONE, StepState.FAILED), task.steps.map { it.state })
        // Without a planned failure, the running step takes the reason.
        t.begin("call papa", listOf("Call Papa"), showCard = true)
        t.stepRunning(0)
        t.failCurrent("I couldn't find papa in your contacts.")
        assertEquals(StepState.FAILED, task.steps[0].state)
        assertEquals("I couldn't find papa in your contacts.", task.steps[0].reason)
    }

    @Test fun screenPlanInsideAChainUsesTheDetailLine() {
        t.begin("chain", listOf("Torch on", "On screen: x"), showCard = true)
        t.stepDone(0); t.stepRunning(1)
        t.plan("x", listOf("Tap “A”", "Tap “B”"))
        t.planStep(1, StepState.RUNNING)
        assertEquals(2, task.steps.size)
        assertEquals("On screen: Tap “B” (2/2)", task.detail)
    }

    @Test fun screenPlanWithoutATaskStartsOne() {
        t.plan("goal", listOf("a", "b"))
        assertEquals(Phase.WORKING, task.phase)
        assertTrue(task.showCard)
        assertEquals(2, task.steps.size)
        assertEquals(2, t.addStep("c") + 0)
        assertEquals(StepState.RUNNING, task.steps[2].state)
    }

    // ── confirmation: card vs voice ──

    @Test fun cardAnswersFirstAndVoiceIsCancelled() = runBlocking {
        t.begin("message mom hi", listOf("Message Mom"), showCard = true)
        val voiceCancelled = CompletableDeferred<Boolean>()
        val answer = async {
            t.confirm("Send hi to Mom. Shall I?", "Send", "Cancel") {
                try { awaitCancellation() } catch (e: CancellationException) { voiceCancelled.complete(true); throw e }
            }
        }
        while (t.current?.confirmation == null) yield()
        val c = task.confirmation!!
        assertEquals(Phase.YOUR_TURN, task.phase)
        assertEquals("Send", c.confirmLabel)
        assertTrue(t.resolve(c.id, true))
        assertTrue(answer.await())
        assertTrue(voiceCancelled.await())
        assertEquals(Phase.WORKING, task.phase)
        assertNull(task.confirmation)
        assertFalse("second answer loses", t.resolve(c.id, false))
    }

    @Test fun voiceAnswersFirstAndTheCardLoses() = runBlocking {
        t.begin("x", listOf("a"), showCard = true)
        val gate = CompletableDeferred<String>()
        val answer = async { t.confirm("Shall I?", voice = { gate.await() }) }
        while (t.current?.confirmation == null) yield()
        val id = task.confirmation!!.id
        gate.complete("nahi")
        assertFalse(answer.await())
        assertFalse(t.resolve(id, true))
        assertEquals(Phase.CANCELLED, task.phase)
        assertEquals(StepState.SKIPPED, task.steps[0].state)
    }

    @Test fun silentVoiceLeavesTheButtonsUpForTheGracePeriod() = runBlocking {
        t.begin("x", listOf("a"), showCard = true)
        val answer = async { t.confirm("Shall I?", graceMs = 5_000, voice = { null }) }
        while (t.current?.confirmation == null) yield()
        delay(50) // voice already returned silence
        assertTrue(t.resolve(task.confirmation!!.id, true))
        assertTrue(answer.await())
    }

    @Test fun silentVoiceWithoutGraceIsNo() = runBlocking {
        t.begin("x", listOf("a"), showCard = true)
        assertFalse(t.confirm("Shall I?", voice = { "" }))
    }

    @Test fun cancelButtonDuringConfirmationIsNo() = runBlocking {
        val id = t.begin("x", listOf("a"), showCard = true)
        val answer = async { t.confirm("Shall I?", voice = { awaitCancellation() }) }
        while (t.current?.confirmation == null) yield()
        assertTrue(t.cancel(id))
        assertFalse(answer.await())
        assertEquals(Phase.CANCELLED, task.phase)
    }

    @Test fun confirmationWithoutATaskShowsACard() = runBlocking {
        val answer = async { t.confirm("Remind you at 7. Shall I?", "Save", "Cancel", voice = null) }
        while (t.current?.confirmation == null) yield()
        assertTrue(task.showCard)
        assertTrue(t.resolve(task.confirmation!!.id, true))
        assertTrue(answer.await())
    }
}
