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
 * Tags: VOICE, BRAIN, EVENT, RULE, ACTION, GESTURE, NET, ACCESS, EXEC (structured JSON lines).
 * Never persisted, never leaves the phone. Redacted by default (FR-22): logcat only ever gets the
 * redacted text; the private original stays in memory for Debug → "Show private details".
 */
object DebugLog {
    data class Entry(val time: Long, val tag: String, val msg: String, val raw: String = msg) {
        /** What to show: [msg] is redacted, [raw] has the private details. */
        fun text(showPrivate: Boolean): String = if (showPrivate) raw else msg
    }

    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    /** Debug → "Show private details" (local viewing only). Memory only: off again after a restart. */
    @Volatile var showPrivate = false

    /** Contact names you saved (nicknames' targets): hidden like phone numbers. */
    @Volatile var privateNames: Set<String> = emptySet()

    fun log(tag: String, msg: String) = log(tag, Redact.text(msg, privateNames), msg)

    /** For callers that redact structurally themselves (the EXEC trace's JSON fields). */
    fun log(tag: String, redacted: String, raw: String) {
        Log.d("Skynet/$tag", redacted)
        _entries.update { (listOf(Entry(System.currentTimeMillis(), tag, redacted, raw)) + it).take(400) }
    }

    fun clear() = _entries.update { emptyList() }
}
