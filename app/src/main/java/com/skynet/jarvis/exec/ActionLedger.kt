/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Where the ledger survives a restart (SharedPreferences on the phone). */
interface LedgerStore {
    fun load(): String?
    fun save(data: String)
}

class InMemoryLedgerStore : LedgerStore {
    @Volatile var data: String? = null
    override fun load() = data
    override fun save(data: String) { this.data = data }
}

/**
 * Exactly-once bookkeeping (FR-05): request id + step index → started / done, persisted.
 * A repeated request id (double tap, re-posted notification, retried broadcast) is dropped; after an
 * interrupted session, finished steps are skipped and an outbound step that had started is NEVER
 * replayed (the message may already have gone).
 */
class ActionLedger(
    private val store: LedgerStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Serializable
    private data class Entry(
        val id: String,
        val at: Long,
        val finished: Boolean = false,
        val started: Set<Int> = emptySet(),
        val done: Set<Int> = emptySet(),
        val outbound: Set<Int> = emptySet(),
    )

    sealed interface Admission {
        data object New : Admission
        data object Duplicate : Admission
        /** Interrupted earlier: skip [done]; [interruptedOutbound] (if any) must not run again. */
        data class Resume(val done: Set<Int>, val interruptedOutbound: Int?) : Admission
    }

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()
    /** Running in this process (anything else unfinished was interrupted). */
    private val inFlight = HashSet<String>()

    init {
        runCatching { store.load()?.let { json.decodeFromString(serializer, it) } }.getOrNull()
            ?.forEach { entries[it.id] = it }
    }

    fun admit(id: String): Admission = synchronized(lock) {
        prune()
        val e = entries[id]
        when {
            id in inFlight || e?.finished == true -> Admission.Duplicate
            e != null -> {
                inFlight += id
                Admission.Resume(e.done, (e.started - e.done).filter { it in e.outbound }.minOrNull())
            }
            else -> {
                inFlight += id
                entries[id] = Entry(id, clock())
                persist()
                Admission.New
            }
        }
    }

    fun started(id: String, step: Int, outbound: Boolean) = change(id) {
        it.copy(started = it.started + step, outbound = if (outbound) it.outbound + step else it.outbound)
    }

    fun done(id: String, step: Int) = change(id) { it.copy(done = it.done + step) }

    /** Completed, failed, declined or stopped: either way, never run again. */
    fun finish(id: String) {
        change(id) { it.copy(finished = true) }
        synchronized(lock) { inFlight -= id }
    }

    /** Requests a previous session left half-done. */
    fun interrupted(): List<String> = synchronized(lock) { entries.values.filter { !it.finished && it.id !in inFlight }.map { it.id } }

    private fun change(id: String, f: (Entry) -> Entry) = synchronized(lock) {
        val e = entries[id] ?: return@synchronized
        entries[id] = f(e)
        persist()
    }

    private fun prune() {
        val cutoff = clock() - TTL_MS
        entries.values.removeAll { it.at < cutoff && it.id !in inFlight }
        while (entries.size >= MAX_ENTRIES) entries.remove(entries.keys.first())
    }

    private fun persist() = store.save(json.encodeToString(serializer, entries.values.toList()))

    companion object {
        const val TTL_MS = 24 * 3600_000L
        const val MAX_ENTRIES = 200
        private val json = Json { ignoreUnknownKeys = true }
        private val serializer = ListSerializer(Entry.serializer())
    }
}
