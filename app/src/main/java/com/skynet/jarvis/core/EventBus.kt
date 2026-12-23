/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import android.content.BroadcastReceiver
import android.util.Log
import com.skynet.jarvis.data.TxnEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList

/** Everything that can happen in the world that a rule might react to. */
sealed interface Event {
    data class NotificationPosted(
        val pkg: String,
        val title: String,
        val text: String,
        val key: String,
    ) : Event

    data object CallStarted : Event
    data object CallEnded : Event
    data class SmsReceived(val from: String, val body: String) : Event
    data class TimeFired(val ruleId: String) : Event
    data class PlaceEntered(val place: String) : Event
    data class TransactionRecorded(val txn: TxnEntity) : Event
}

/**
 * Direct-dispatch event bus. Listeners are registered at startup (in [Graph]),
 * so there's no race where an event from a cold-started BroadcastReceiver is
 * dropped before a Flow collector subscribes.
 */
class EventBus(private val scope: CoroutineScope) {
    private val listeners = CopyOnWriteArrayList<suspend (Event) -> Unit>()

    fun subscribe(listener: suspend (Event) -> Unit) {
        listeners += listener
    }

    suspend fun dispatch(event: Event) {
        DebugLog.log("EVENT", event.toString())
        for (l in listeners) {
            runCatching { l(event) }.onFailure { Log.e("Skynet", "listener failed for $event", it) }
        }
    }

    fun emit(event: Event) {
        scope.launch { dispatch(event) }
    }
}

/** Keeps a BroadcastReceiver alive until all listeners have handled the event. */
fun BroadcastReceiver.dispatchAsync(block: suspend Graph.() -> Unit) {
    val pending = goAsync()
    val graph = JarvisApp.graph
    graph.scope.launch {
        try {
            graph.block()
        } finally {
            pending.finish()
        }
    }
}
