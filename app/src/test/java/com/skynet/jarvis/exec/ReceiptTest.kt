/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.agent.TaskTracker
import com.skynet.jarvis.data.ReceiptDao
import com.skynet.jarvis.data.ReceiptEntity
import com.skynet.jarvis.data.RoomReceiptSink
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Rule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Room DAO's contract, in memory (same ordering and pruning rules as the SQL). */
class FakeReceiptDao : ReceiptDao {
    val rows = LinkedHashMap<String, ReceiptEntity>()
    var lastPrune: Pair<Long, Int>? = null

    override suspend fun recent(limit: Int) = rows.values.sortedByDescending { it.startedAt }.take(limit)
    override suspend fun upsert(e: ReceiptEntity) { rows[e.id] = e }
    override suspend fun delete(id: String) { rows.remove(id) }
    override suspend fun clear() = rows.clear()
    override suspend fun prune(before: Long, keep: Int) {
        lastPrune = before to keep
        val newest = rows.values.sortedByDescending { it.startedAt }.take(keep).map { it.id }.toSet()
        rows.values.removeAll { it.startedAt < before || it.id !in newest }
    }
}

class ReceiptTest {
    private val unconfined = CoroutineScope(Dispatchers.Unconfined)
    private val dao = FakeReceiptDao()
    private val probe = FakeProbe()
    private val exec = FakeExecutor(probe)

    private fun coordinator(sink: ReceiptSink) = Coordinator(
        executor = exec, probe = probe, tracker = TaskTracker(), receipts = sink, clock = FakeClock(), scope = unconfined,
    )

    private fun run(c: Coordinator, vararg a: Action, source: Source = Source.VOICE) =
        runBlocking { withTimeout(5_000) { c.run(Request(source, Rule(actions = a.toList()), approval = Approval.Given)) } }

    @Test fun coordinatorRunIsPersistedAndSurvivesARestart() {
        val c = coordinator(RoomReceiptSink(dao, unconfined))
        run(c, Action.OpenApp("youtube"), Action.Volume(1))
        assertEquals(1, dao.rows.size)

        val reopened = RoomReceiptSink(dao, unconfined) // the app started again
        val r = reopened.recent().single()
        assertEquals(Source.VOICE, r.source)
        assertEquals(ReceiptStatus.COMPLETED, r.status)
        assertEquals(2, r.steps.size)
        assertEquals("youtube in front", r.steps[0].expected)
        assertEquals(StepStatus.OK, r.steps[0].status)
        assertEquals("volume up", r.steps[1].expected)
        assertTrue(r.endedAt >= r.startedAt)
    }

    @Test fun failuresAndHandoffsAreRecordedWithTheStep() {
        val c = coordinator(RoomReceiptSink(dao, unconfined))
        probe.a11yOn = false
        run(c, Action.Tap("Library"))
        val r = RoomReceiptSink(dao, unconfined).recent().single()
        assertEquals(ReceiptStatus.HANDOFF, r.status)
        assertEquals(StepStatus.HANDOFF, r.steps.single().status)
        assertTrue(r.handoff!!.contains("Accessibility"))
    }

    @Test fun messageBodiesAndTypedTextAreNeverStored() {
        val c = coordinator(RoomReceiptSink(dao, unconfined))
        run(c, Action.SendMessage(listOf("mom"), "the secret plan"), Action.TypeText("hunter2"))
        val stored = dao.rows.values.single()
        val all = stored.title + stored.steps + stored.reply
        assertFalse(all, all.contains("secret plan"))
        assertFalse(all, all.contains("hunter2"))
    }

    @Test fun keepsTheLast200() {
        var now = 10_000_000_000L
        val sink = RoomReceiptSink(dao, unconfined, now = { now })
        repeat(205) { i -> sink.record(receipt("r$i", at = now + i)) }
        assertEquals(200, sink.recent().size)
        assertEquals(200, dao.rows.size)
        assertEquals("r204", sink.recent().first().requestId)
        assertFalse(dao.rows.values.any { it.requestId == "r0" })
        assertEquals(RoomReceiptSink.MAX_KEEP, dao.lastPrune!!.second)
    }

    @Test fun dropsReceiptsOlderThan30Days() {
        val now = 100L * 24 * 3600_000
        dao.rows["old"] = RoomReceiptSink.encode(receipt("old", at = now - 31L * 24 * 3600_000).copy(id = "old"))
        val sink = RoomReceiptSink(dao, unconfined, now = { now })
        assertTrue("not loaded", sink.recent().isEmpty())
        sink.record(receipt("new", at = now))
        assertEquals(listOf("new"), dao.rows.values.map { it.requestId })
        assertEquals(now - RoomReceiptSink.MAX_AGE_MS, dao.lastPrune!!.first)
    }

    @Test fun deleteOneAndClearAll() {
        val sink = RoomReceiptSink(dao, unconfined)
        sink.record(receipt("a")); sink.record(receipt("b", at = t0 + 1))
        val a = sink.recent().first { it.requestId == "a" }
        sink.delete(a.id)
        assertEquals(listOf("b"), sink.recent().map { it.requestId })
        assertEquals(listOf("b"), dao.rows.values.map { it.requestId })
        sink.clear()
        assertTrue(sink.recent().isEmpty() && dao.rows.isEmpty())
        assertTrue(sink.updates.value.isEmpty())
    }

    @Test fun aFastBurstIsOneRow() {
        val sink = RoomReceiptSink(dao, unconfined)
        sink.record(receipt("a", "Volume up", fast = true, at = t0))
        sink.record(receipt("b", "Volume up", fast = true, at = t0 + 400))
        assertEquals(1, dao.rows.size)
        assertEquals(2, RoomReceiptSink(dao, unconfined).recent().single().repeats)
    }

    // ── FR-22: the coordinator's trace is structured, one event per step plus the result ──

    @Test fun coordinatorTracesEachStepWithRiskExpectationAndTime() {
        val c = coordinator(InMemoryReceipts())
        val events = mutableListOf<TraceEvent>()
        c.trace = { events += it }
        run(c, Action.OpenApp("youtube"), Action.SendMessage(listOf("mom"), "secret"))
        val steps = events.filter { it.event == "step" }
        assertEquals(listOf(0, 1), steps.map { it.step })
        assertEquals(listOf(Risk.SENSITIVE, Risk.OUTBOUND), steps.map { it.risk })
        assertEquals("youtube in front", steps[0].expectation)
        assertTrue(steps.all { it.ms != null && it.source == Source.VOICE && it.requestId == steps[0].requestId })
        assertEquals("result", events.last().event)
        assertFalse("redacted by default", events.joinToString { it.toJson() }.contains("secret"))
    }

    // ── formatting for the Receipts list (pure) ──

    @Test fun formatsHeadlineAndSteps() {
        val r = receipt("x", at = 0).copy(endedAt = 1_250, source = Source.ROUTINE, repeats = 3,
            steps = listOf(StepReceipt("Open YouTube", "youtube in front", "youtube in front", StepStatus.OK)))
        assertEquals("Routine · Done · 1.3 s · ×3", ReceiptFormat.headline(r))
        assertEquals("✓  Open YouTube\n    expected: youtube in front · saw: youtube in front", ReceiptFormat.step(r.steps[0]))
        assertEquals("Your turn", ReceiptFormat.status(ReceiptStatus.HANDOFF))
        assertEquals("Stopped", ReceiptFormat.status(ReceiptStatus.STOPPED))
        assertEquals("Gesture", ReceiptFormat.source(Source.GESTURE))
        assertEquals("2 min", ReceiptFormat.duration(125_000))
        assertEquals("0.4 s", ReceiptFormat.duration(400))
    }

    @Test fun flagsReceiptsWorthALook() {
        val ok = receipt("ok")
        assertFalse(ReceiptFormat.needsLook(ok))
        assertTrue(ReceiptFormat.needsLook(ok.copy(status = ReceiptStatus.HANDOFF)))
        assertTrue(ReceiptFormat.needsLook(ok.copy(steps = listOf(StepReceipt("Search", "results", "not seen", StepStatus.UNCONFIRMED)))))
        assertFalse(ReceiptFormat.needsLook(ok.copy(status = ReceiptStatus.DECLINED)))
    }

    /** Receipts are stamped with the wall clock; older than 30 days would be dropped on sight. */
    private val t0 = System.currentTimeMillis()

    private fun receipt(id: String, title: String = id, fast: Boolean = false, at: Long = t0) =
        Receipt(id, Source.VOICE, title, at, at, emptyList(), ReceiptStatus.COMPLETED, fast = fast)
}
