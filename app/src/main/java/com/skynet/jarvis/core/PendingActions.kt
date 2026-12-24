/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Actions waiting for a human "go" — e.g. good-morning messages that couldn't be
 * sent because the phone was locked. Run from a notification button or a 👍 gesture.
 * In-memory only: if the process dies, pending items are dropped (by design — stale
 * actions shouldn't fire hours later).
 */
object PendingActions {
    private val ids = AtomicInteger(1000)
    private val items = ConcurrentHashMap<Int, suspend () -> Unit>()
    @Volatile private var latest: Int? = null

    fun add(block: suspend () -> Unit): Int {
        val id = ids.incrementAndGet()
        items[id] = block
        latest = id
        return id
    }

    fun take(id: Int): (suspend () -> Unit)? = items.remove(id).also { if (latest == id) latest = null }

    fun takeLatest(): (suspend () -> Unit)? = latest?.let { take(it) }

    /** Stop everything: nothing queued may run later. */
    fun clear() { items.clear(); latest = null }
}
