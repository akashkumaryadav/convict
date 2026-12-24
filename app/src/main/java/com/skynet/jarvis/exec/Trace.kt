/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.core.Redact
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One line of the structured execution trace (FR-22): request id, source, step, risk, expectation,
 * outcome, duration. Written as a JSON line; the free-text fields go through [Redact] unless the
 * caller explicitly asks for private details (Debug → "Show private details", local viewing only).
 */
data class TraceEvent(
    val requestId: String?,
    val source: Source?,
    /** "step", "retry", "reopen", "result", "duplicate", "stop", "superseded", "fast"… */
    val event: String,
    val step: Int? = null,
    val label: String? = null,
    val risk: Risk? = null,
    val expectation: String? = null,
    val outcome: String? = null,
    val ms: Long? = null,
) {
    fun toJson(redact: Boolean = true, names: Collection<String> = emptyList()): String {
        fun free(s: String) = if (redact) Redact.text(s, names) else s
        return buildJsonObject {
            requestId?.let { put("id", it) }
            source?.let { put("source", it.name) }
            put("event", event)
            step?.let { put("step", it) }
            label?.let { put("label", free(it)) }
            risk?.let { put("risk", it.name) }
            expectation?.let { put("expect", free(it)) }
            outcome?.let { put("outcome", free(it)) }
            ms?.let { put("ms", it) }
        }.toString()
    }
}
