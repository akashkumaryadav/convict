/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import org.junit.Assert.assertEquals
import org.junit.Test

class ReceiptsTest {
    private fun r(id: String, title: String = id, fast: Boolean = false, at: Long = 0) =
        Receipt(id, Source.VOICE, title, at, at, emptyList(), ReceiptStatus.COMPLETED, fast = fast)

    @Test fun keepsTheLastFifty() {
        val sink = InMemoryReceipts()
        repeat(60) { sink.record(r("r$it")) }
        assertEquals(50, sink.recent().size)
        assertEquals("r59", sink.recent().first().requestId) // newest first
    }

    @Test fun repeatedFastActionsAreCoalesced() {
        val sink = InMemoryReceipts()
        sink.record(r("a", "Volume up", fast = true, at = 0))
        sink.record(r("b", "Volume up", fast = true, at = 500))
        sink.record(r("c", "Volume up", fast = true, at = 900))
        assertEquals(1, sink.recent().size)
        assertEquals(3, sink.recent().single().repeats)
        sink.record(r("d", "Volume up", fast = true, at = 10_000)) // a new burst
        assertEquals(2, sink.recent().size)
    }
}
