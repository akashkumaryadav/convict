/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.rules.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryPolicyTest {
    private val policy = RetryPolicy()
    private fun step(a: Action) = Planner().plan(listOf(a)).single()

    @Test fun recoverableIdempotentStepsRetryAtMostTwice() {
        val open = step(Action.OpenApp("youtube"))
        assertTrue(policy.shouldRetry(open, Failure.RECOVERABLE, retries = 0))
        assertTrue(policy.shouldRetry(open, Failure.RECOVERABLE, retries = 1))
        assertFalse(policy.shouldRetry(open, Failure.RECOVERABLE, retries = 2))
    }

    @Test fun permanentAndRefusedFailuresNeverRetry() {
        val open = step(Action.OpenApp("youtube"))
        assertFalse(policy.shouldRetry(open, Failure.PERMANENT, retries = 0))
        assertFalse(policy.shouldRetry(open, Failure.REFUSED, retries = 0))
    }

    @Test fun nonIdempotentStepsNeverRetry() {
        assertFalse(policy.shouldRetry(step(Action.Tap("Like")), Failure.RECOVERABLE, retries = 0))
        assertFalse(policy.shouldRetry(step(Action.Volume(1)), Failure.RECOVERABLE, retries = 0))
    }

    @Test fun outboundStepsNeverRetryEvenIfSomeoneMarksThemIdempotent() {
        listOf(Action.Call("papa"), Action.SendMessage(listOf("mom"), "hi"), Action.Pay("x", 1.0), Action.Reply("ok")).forEach {
            assertFalse(it.toString(), policy.shouldRetry(step(it).copy(idempotent = true), Failure.RECOVERABLE, retries = 0))
        }
    }

    @Test fun backOffGrows() {
        assertEquals(150L, policy.backoffMs(0))
        assertEquals(300L, policy.backoffMs(1))
    }
}
