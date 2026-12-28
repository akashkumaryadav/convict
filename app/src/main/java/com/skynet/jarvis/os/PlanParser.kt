/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import com.skynet.jarvis.exec.Untrusted

/**
 * FR-36: reads the model's up-front plan ("1. Open search\n2. Type lofi…", a bullet list, or a JSON
 * array). Robust to chatter, fences and junk; anything unusable is an empty plan (the agent then runs
 * without one, exactly as before). Pure.
 */
object PlanParser {
    const val MAX_STEPS = 5
    const val MAX_STEP_CHARS = 60

    private val item = Regex("^\\s*(?:(?:step\\s*)?\\d{1,2}\\s*[.):\\-]|[-*•])\\s*(.*)$", RegexOption.IGNORE_CASE)
    /** An agent op is an action, not a subgoal (upper-case protocol words only: "Tap Wi-Fi" is a fine step). */
    private val op = Regex("^(?:TAP|CLICK|TYPE_SUBMIT|TYPE|SCROLL|BACK|OPEN|ENTER|WAIT|NEXT|DONE|FAIL)\\b")
    private val quoted = Regex("\"((?:[^\"\\\\]|\\\\.){2,200})\"")

    fun parse(reply: String?): List<String> {
        val text = reply?.let(::clean) ?: return emptyList()
        if (text.isBlank()) return emptyList()
        val fromJson = if (text.trimStart().startsWith("[") || text.trimStart().startsWith("{")) quoted.findAll(text)
            .map { it.groupValues[1] }.filterNot { it.equals("steps", true) || it.equals("plan", true) }.toList() else emptyList()
        val raw = fromJson.ifEmpty { text.lineSequence().mapNotNull { item.matchEntire(it)?.groupValues?.get(1) }.toList() }
        return raw.asSequence().mapNotNull(::step).distinctBy { it.lowercase() }.take(MAX_STEPS).toList()
    }

    /** One replacement subgoal (a replan): the first numbered line, else the first plain line of 2+ words. */
    fun line(reply: String?): String? {
        val text = reply?.let(::clean) ?: return null
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val numbered = lines.firstNotNullOfOrNull { item.matchEntire(it)?.groupValues?.get(1)?.let(::step) }
        return numbered ?: lines.firstOrNull { it.split(' ').size >= 2 }?.let(::step)
    }

    private fun clean(s: String) = s.replace("```json", "").replace("```", "").filter { it == '\n' || !it.isISOControl() }

    private fun step(s: String): String? {
        val t = s.trim().trim('"', '\'', '`', ',', ' ').trim()
        if (t.length < 3 || op.containsMatchIn(t) || !t.any(Char::isLetter)) return null
        if (t.endsWith(':')) return null // "Here's the plan:"
        return Untrusted.inline(t, MAX_STEP_CHARS).takeIf { it.isNotBlank() }
    }
}
