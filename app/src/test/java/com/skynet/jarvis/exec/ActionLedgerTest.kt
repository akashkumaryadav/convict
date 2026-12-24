/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionLedgerTest {
    private val store = InMemoryLedgerStore()
    private var now = 1_000_000L
    private fun ledger() = ActionLedger(store, clock = { now })

    @Test fun newRequestIsAdmittedOnce() {
        val l = ledger()
        assertEquals(ActionLedger.Admission.New, l.admit("r1"))
        assertEquals(ActionLedger.Admission.Duplicate, l.admit("r1")) // still running
        l.finish("r1")
        assertEquals(ActionLedger.Admission.Duplicate, l.admit("r1")) // already done
    }

    @Test fun duplicateIsDroppedEvenAfterARestart() {
        ledger().apply { admit("r1"); finish("r1") }
        assertEquals(ActionLedger.Admission.Duplicate, ledger().admit("r1"))
    }

    @Test fun doneStepsAreSkippedOnResume() {
        ledger().apply { admit("r1"); started("r1", 0, outbound = false); done("r1", 0); started("r1", 1, outbound = false) }
        // The process died here. Same request again:
        val a = ledger().admit("r1")
        assertEquals(ActionLedger.Admission.Resume(done = setOf(0), interruptedOutbound = null), a)
    }

    @Test fun anInterruptedOutboundStepIsNeverReplayed() {
        ledger().apply { admit("r2"); started("r2", 0, outbound = false); done("r2", 0); started("r2", 1, outbound = true) }
        val a = ledger().admit("r2") as ActionLedger.Admission.Resume
        assertEquals(1, a.interruptedOutbound)
        assertEquals(listOf("r2"), ledger().interrupted())
    }

    @Test fun oldEntriesExpire() {
        ledger().apply { admit("r1"); finish("r1") }
        now += ActionLedger.TTL_MS + 1
        assertEquals(ActionLedger.Admission.New, ledger().admit("r1"))
    }

    @Test fun boundedSize() {
        val l = ledger()
        repeat(ActionLedger.MAX_ENTRIES + 50) { l.admit("r$it"); l.finish("r$it") }
        assertTrue(store.data!!.length < 40_000)
        assertEquals(ActionLedger.Admission.New, ledger().admit("r0")) // oldest dropped
    }

    @Test fun corruptStoreStartsEmpty() {
        store.save("not json")
        assertEquals(ActionLedger.Admission.New, ledger().admit("x"))
    }
}
