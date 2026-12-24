/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.util.UUID

/** Who asked. [automatic] = nobody is necessarily looking at the phone. */
enum class Source(val automatic: Boolean = false) {
    VOICE, TYPED, UI, GESTURE, ROUTINE, SUGGESTION, RULE(automatic = true)
}

enum class ReceiptStatus { COMPLETED, FAILED, STOPPED, HANDOFF, DECLINED, DUPLICATE }

enum class StepStatus { OK, UNCONFIRMED, FAILED, HANDOFF, SKIPPED }

/** One step: what was expected and what was actually observed (FR-21). No message bodies or typed text. */
@Serializable
data class StepReceipt(
    val label: String,
    val expected: String,
    val observed: String,
    val status: StepStatus,
    val attempts: Int = 1,
    val millis: Long = 0,
)

/** What a request asked for and what really happened (FR-21). Stored by [ReceiptSink]; listed in Receipts. */
data class Receipt(
    val requestId: String,
    val source: Source,
    val title: String,
    val startedAt: Long,
    val endedAt: Long,
    val steps: List<StepReceipt>,
    val status: ReceiptStatus,
    val handoff: String? = null,
    val reply: String? = null,
    /** A latency-critical gesture action (volume, back…): logged without a card or verification. */
    val fast: Boolean = false,
    /** Identical fast actions in one burst (a volume dial) share one receipt. */
    val repeats: Int = 1,
    /** This receipt's own key (a duplicate request shares [requestId] with the original). */
    val id: String = UUID.randomUUID().toString(),
) {
    /** Same gesture again within [BURST_MS]: fold into this receipt. Null = a new receipt. */
    fun absorb(next: Receipt): Receipt? =
        if (fast && next.fast && title == next.title && source == next.source && next.startedAt - endedAt < BURST_MS)
            copy(endedAt = next.endedAt, repeats = repeats + 1)
        else null

    companion object {
        const val BURST_MS = 3_000L
    }
}

/** Where receipts go. In memory for tests, Room on the phone (data.RoomReceiptSink). */
interface ReceiptSink {
    fun record(r: Receipt)
    /** Newest first. */
    fun recent(): List<Receipt>
    /** [recent], as it changes (the Receipts list). */
    val updates: StateFlow<List<Receipt>>
    /** By [Receipt.id] (FR-18). */
    fun delete(id: String)
    fun clear()
}

/**
 * The last [capacity] receipts (and none older than [maxAgeMs]) in memory: the default sink, and the
 * cache in front of the Room one.
 */
open class InMemoryReceipts(
    private val capacity: Int = 50,
    private val maxAgeMs: Long = Long.MAX_VALUE,
    private val now: () -> Long = System::currentTimeMillis,
) : ReceiptSink {
    private val items = ArrayList<Receipt>() // newest first
    private val flow = MutableStateFlow<List<Receipt>>(emptyList())
    override val updates: StateFlow<List<Receipt>> = flow.asStateFlow()

    override fun record(r: Receipt) { add(r) }

    /** Records [r]; returns what is now stored for it (a fast burst returns the merged receipt). */
    @Synchronized fun add(r: Receipt): Receipt {
        val merged = items.firstOrNull()?.absorb(r)
        val stored = merged ?: r
        if (merged != null) items[0] = merged else items.add(0, r)
        trim()
        return stored
    }

    /** Receipts loaded from storage, merged with anything recorded since start-up. */
    @Synchronized fun preload(older: List<Receipt>) {
        val known = items.map { it.id }.toSet()
        items.addAll(older.filter { it.id !in known })
        items.sortByDescending { it.startedAt }
        trim()
    }

    @Synchronized override fun recent(): List<Receipt> = items.toList()

    @Synchronized override fun delete(id: String) { items.removeAll { it.id == id }; publish() }

    @Synchronized override fun clear() { items.clear(); publish() }

    private fun trim() {
        val cutoff = if (maxAgeMs == Long.MAX_VALUE) Long.MIN_VALUE else now() - maxAgeMs
        items.removeAll { it.startedAt < cutoff }
        while (items.size > capacity) items.removeAt(items.lastIndex)
        publish()
    }

    private fun publish() { flow.value = items.toList() }

    companion object {
        const val BURST_MS = Receipt.BURST_MS
    }
}
