/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.agent.Phase
import com.skynet.jarvis.agent.TaskTracker
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One compact state for the pill, card and notification (FR-20), fed by the task tracker. */
class AssistantStateTest {
    private val t = TaskTracker()
    private val s get() = t.assistant.value

    @Test fun idleListeningWorkingCompleted() {
        assertEquals(AssistantState.IDLE, s)
        t.listening(); assertEquals(AssistantState.LISTENING, s)
        t.idle(); assertEquals(AssistantState.IDLE, s)
        t.begin("open youtube", listOf("Open YouTube"), showCard = true); assertEquals(AssistantState.WORKING, s)
        t.finish("Opening YouTube.", ok = true); assertEquals(AssistantState.COMPLETED, s)
    }

    @Test fun errorAndStopped() {
        t.begin("x", listOf("a"), true); t.finish("nope", ok = false)
        assertEquals(AssistantState.ERROR, s)
        t.begin("y", listOf("a"), true); t.cancel()
        assertEquals(AssistantState.STOPPED, s)
    }

    @Test fun reviewWhileAConfirmationIsOpen() = runBlocking {
        t.begin("call papa", listOf("Call Papa"), true)
        val answer = async { t.confirm("Call Papa?", voice = null) }
        yield()
        assertEquals(AssistantState.REVIEW, s)
        t.resolve(t.current!!.confirmation!!.id, true)
        assertTrue(answer.await())
        assertEquals(AssistantState.WORKING, s)
    }

    @Test fun needsInputWhileWaitingForTheUserThenResumes() {
        t.begin("open whatsapp", listOf("Open WhatsApp"), true)
        t.awaitingUser("Unlock the phone to continue.")
        assertEquals(AssistantState.NEEDS_INPUT, s)
        assertEquals("Unlock the phone to continue.", t.current!!.detail)
        t.resumed()
        assertEquals(AssistantState.WORKING, s)
        assertEquals(null, t.current!!.detail)
    }

    @Test fun handoffEndsTheTaskAsTheUsersTurn() {
        t.begin("tap reply", listOf("Tap “Reply”", "Type"), true)
        t.stepRunning(0)
        t.handoff("I see more than one “Reply”.")
        val task = t.current!!
        assertEquals(Phase.HANDED_OFF, task.phase)
        assertTrue(task.phase.terminal)
        assertEquals("I see more than one “Reply”.", task.reply)
        assertEquals(AssistantState.NEEDS_INPUT, s)
    }
}
