/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

/** Who asked. [automatic] = nobody is necessarily looking at the phone. */
enum class Source(val automatic: Boolean = false) {
    VOICE, TYPED, UI, GESTURE, ROUTINE, SUGGESTION, RULE(automatic = true)
}

enum class ReceiptStatus { COMPLETED, FAILED, STOPPED, HANDOFF, DECLINED, DUPLICATE }

enum class StepStatus { OK, UNCONFIRMED, FAILED, HANDOFF, SKIPPED }

/** One step: what was expected and what was actually observed (FR-21). No message bodies or typed text. */
data class StepReceipt(
    val label: String,
    val expected: String,
    val observed: String,
    val status: StepStatus,
    val attempts: Int = 1,
    val millis: Long = 0,
)

/** What a request asked for and what really happened. Persistence and UI come later (Phase D). */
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
)

interface ReceiptSink {
    fun record(r: Receipt)
    /** Newest first. */
    fun recent(): List<Receipt>
}

/** The default sink: the last [capacity] receipts in memory. */
class InMemoryReceipts(private val capacity: Int = 50) : ReceiptSink {
    private val items = ArrayDeque<Receipt>()

    @Synchronized override fun record(r: Receipt) {
        val last = items.lastOrNull()
        if (r.fast && last != null && last.fast && last.title == r.title && last.source == r.source && r.startedAt - last.endedAt < BURST_MS) {
            items[items.lastIndex] = last.copy(endedAt = r.endedAt, repeats = last.repeats + 1)
            return
        }
        items.addLast(r)
        while (items.size > capacity) items.removeFirst()
    }

    @Synchronized override fun recent(): List<Receipt> = items.reversed()

    companion object {
        const val BURST_MS = 3_000L
    }
}
