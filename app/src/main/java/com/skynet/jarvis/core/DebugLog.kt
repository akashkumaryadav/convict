/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * In-memory ring buffer of what Skynet is doing, shown live in Debug → Log.
 * Tags: VOICE, BRAIN, EVENT, RULE, ACTION, GESTURE, NET, ACCESS. Never persisted, never leaves the phone.
 */
object DebugLog {
    data class Entry(val time: Long, val tag: String, val msg: String)

    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    fun log(tag: String, msg: String) {
        Log.d("Skynet/$tag", msg)
        _entries.update { (listOf(Entry(System.currentTimeMillis(), tag, msg)) + it).take(400) }
    }

    fun clear() = _entries.update { emptyList() }
}
