/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

/**
 * Streaming-friendly JSON boundary detection. Lets the LLM be cancelled the moment it has
 * produced one complete top-level `{...}` object, instead of decoding until max tokens or
 * until it decides to stop (small models like to add chatter after the JSON).
 */
object JsonExtract {

    /**
     * Returns the first complete, brace-balanced top-level JSON object in [text], or null if the
     * object isn't finished yet. Braces inside string literals (with escapes) are ignored.
     */
    fun firstCompleteObject(text: String): String? {
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{', '[' -> depth++
                '}', ']' -> {
                    depth--
                    if (depth == 0) return if (c == '}') text.substring(start, i + 1) else null
                    if (depth < 0) return null
                }
            }
        }
        return null
    }

    /** Best effort for a finished generation: the complete object if any, else first '{' to last '}'. */
    fun bestEffort(raw: String): String? {
        firstCompleteObject(raw)?.let { return it }
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        return if (start >= 0 && end > start) raw.substring(start, end + 1) else null
    }
}
