/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.skynet.jarvis.core.Redact
import com.skynet.jarvis.exec.InMemoryReceipts
import com.skynet.jarvis.exec.Receipt
import com.skynet.jarvis.exec.ReceiptSink
import com.skynet.jarvis.exec.ReceiptStatus
import com.skynet.jarvis.exec.Source
import com.skynet.jarvis.exec.StepReceipt
import com.skynet.jarvis.rules.RuleJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer

/** One stored receipt (FR-21). [steps] = JSON list of [StepReceipt]. */
@Entity(tableName = "receipts", indices = [Index("startedAt")])
data class ReceiptEntity(
    @PrimaryKey val id: String,
    val requestId: String,
    val source: String,
    val title: String,
    val startedAt: Long,
    val endedAt: Long,
    val status: String,
    val handoff: String?,
    val reply: String?,
    val fast: Boolean,
    val repeats: Int,
    val steps: String,
)

@Dao
interface ReceiptDao {
    @Query("SELECT * FROM receipts ORDER BY startedAt DESC LIMIT :limit") suspend fun recent(limit: Int): List<ReceiptEntity>
    @Upsert suspend fun upsert(e: ReceiptEntity)
    @Query("DELETE FROM receipts WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM receipts") suspend fun clear()
    /** Retention: nothing older than [before], and only the newest [keep]. */
    @Query("DELETE FROM receipts WHERE startedAt < :before OR id NOT IN (SELECT id FROM receipts ORDER BY startedAt DESC LIMIT :keep)")
    suspend fun prune(before: Long, keep: Int)
}

/**
 * Receipts that survive a restart: an in-memory cache (what the UI reads, synchronously) in front of
 * Room. Writes go through [scope] (a single-threaded one on the phone, so they stay in order).
 * Message bodies and typed text are scrubbed before anything is stored ([Redact.content]).
 * Retention: the last [MAX_KEEP], none older than [MAX_AGE_MS].
 */
class RoomReceiptSink(
    private val dao: ReceiptDao,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) : ReceiptSink {
    private val cache = InMemoryReceipts(MAX_KEEP, MAX_AGE_MS, now)
    override val updates: StateFlow<List<Receipt>> get() = cache.updates

    init {
        scope.launch {
            runCatching { dao.recent(MAX_KEEP).mapNotNull(::decode) }.onSuccess(cache::preload)
        }
    }

    override fun record(r: Receipt) {
        val stored = cache.add(scrub(r))
        write { dao.upsert(encode(stored)); dao.prune(now() - MAX_AGE_MS, MAX_KEEP) }
    }

    override fun recent(): List<Receipt> = cache.recent()

    override fun delete(id: String) {
        cache.delete(id)
        write { dao.delete(id) }
    }

    override fun clear() {
        cache.clear()
        write { dao.clear() }
    }

    private fun write(block: suspend () -> Unit) {
        scope.launch { runCatching { block() } }
    }

    companion object {
        const val MAX_KEEP = 200
        const val MAX_AGE_MS = 30L * 24 * 3600_000

        private val stepsSer = ListSerializer(StepReceipt.serializer())

        private fun scrub(r: Receipt) = r.copy(
            title = Redact.content(r.title),
            reply = r.reply?.let(Redact::content),
            handoff = r.handoff?.let(Redact::content),
            steps = r.steps.map { it.copy(label = Redact.content(it.label), expected = Redact.content(it.expected), observed = Redact.content(it.observed)) },
        )

        fun encode(r: Receipt) = ReceiptEntity(
            id = r.id, requestId = r.requestId, source = r.source.name, title = r.title,
            startedAt = r.startedAt, endedAt = r.endedAt, status = r.status.name, handoff = r.handoff, reply = r.reply,
            fast = r.fast, repeats = r.repeats, steps = RuleJson.encodeToString(stepsSer, r.steps),
        )

        /** Null for a row this version can't read (a future status, corrupt JSON). */
        fun decode(e: ReceiptEntity): Receipt? = runCatching {
            Receipt(
                requestId = e.requestId, source = Source.valueOf(e.source), title = e.title,
                startedAt = e.startedAt, endedAt = e.endedAt, steps = RuleJson.decodeFromString(stepsSer, e.steps),
                status = ReceiptStatus.valueOf(e.status), handoff = e.handoff, reply = e.reply,
                fast = e.fast, repeats = e.repeats, id = e.id,
            )
        }.getOrNull()
    }
}
