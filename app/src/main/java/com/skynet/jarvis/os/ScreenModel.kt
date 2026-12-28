/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import com.skynet.jarvis.exec.Risk

/** One interesting element on screen (pure copy of an AccessibilityNodeInfo). */
data class UiNode(
    val i: Int,
    val text: String = "",
    val desc: String = "",
    val hint: String = "",
    val viewId: String = "",      // short id, e.g. "search_button"
    val cls: String = "",         // short class, e.g. "EditText"
    val l: Int = 0, val t: Int = 0, val r: Int = 0, val b: Int = 0,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val focused: Boolean = false,
    val selected: Boolean = false,
    /** Not clickable itself but sits inside a clickable row (text of a list item). */
    val underClickable: Boolean = false,
    /** FR-30: a password / OTP / PIN field ([com.skynet.jarvis.safety.SecretFields]); its text is masked. */
    val secret: Boolean = false,
    // FR-37 (WS3): extra flags for ScreenPruner. FR-30 (WS3): [password] feeds AgentGuard's secret-field
    // check; TODO(WS1 merge): consolidate with safety/SecretFields.
    val checkable: Boolean = false,
    val enabled: Boolean = true,
    val password: Boolean = false,
) {
    val label: String get() = text.ifBlank { desc.ifBlank { hint } }
    val area: Long get() = (r - l).toLong().coerceAtLeast(0) * (b - t).toLong().coerceAtLeast(0)
    val tappable: Boolean get() = clickable || underClickable || editable
    fun contains(o: UiNode) = l <= o.l && t <= o.t && r >= o.r && b >= o.b && this !== o
    /** Everything a user might call this element by. */
    val allText: String get() = listOf(text, desc, hint, viewId.replace('_', ' ')).filter { it.isNotBlank() }.joinToString(" ")
}

data class ScreenSnapshot(val pkg: String, val width: Int, val height: Int, val nodes: List<UiNode>) {
    /** Changes whenever what is on screen changes (exec.Verifier's "screen changed" check; one formula). */
    fun fingerprint(): Int =
        nodes.fold(pkg.hashCode()) { h, n -> 31 * h + (n.text + n.desc).hashCode() * 7 + n.t * 3 + n.l + if (n.selected) 1 else 0 }

    /**
     * Very compact text form for the LLM: one element per line, at most [max] lines.
     *   3 btn "Search"
     *   5 edit "Search YouTube" focused
     */
    fun compact(max: Int = 40): String = buildString {
        append("app=").append(pkg).append('\n')
        var n = 0
        for (x in nodes) {
            if (n >= max) break
            val kind = when {
                x.editable -> "edit"
                x.scrollable && x.label.isBlank() -> "list"
                x.clickable -> "btn"
                x.underClickable -> "item"
                else -> continue
            }
            val label = (x.label.ifBlank { x.viewId.replace('_', ' ') }).replace('\n', ' ').take(40)
            if (label.isBlank() && kind != "edit" && kind != "list") continue
            append(x.i).append(' ').append(kind)
            if (label.isNotBlank()) append(" \"").append(label).append('"')
            if (x.focused) append(" focused")
            if (x.selected) append(" selected")
            append('\n')
            n++
        }
    }
}

/** Result of looking for an app's search box. */
sealed interface SearchBox {
    data class Field(val node: UiNode) : SearchBox
    data class Opener(val node: UiNode) : SearchBox
}

/** Pure decisions over a snapshot: which element did the user mean? */
object ScreenMatcher {
    /** Words that name a search box or search button (shared with skills/). */
    internal val searchWords = Regex("search|find|query|explore|खोज|सर्च|ढूंढ|ढूँढ", RegexOption.IGNORE_CASE)
    private val fillerWords = Regex(
        "\\b(the|a|an|on|button|icon|tab|option|link|wala|waala|vala|par|pe)\\b|(बटन|वाला|वाली|पर|पे)",
        RegexOption.IGNORE_CASE,
    )

    private val ordinals: List<Pair<Regex, Int>> = listOf(
        Regex("\\b(first|1st|top|pehla|pehli|pehle|pahla|pahli|pahle)\\b|पहला|पहली|पहले|सबसे ऊपर", RegexOption.IGNORE_CASE) to 1,
        Regex("\\b(second|2nd|doosra|dusra|doosri|dusri)\\b|दूसरा|दूसरी|दूसरे", RegexOption.IGNORE_CASE) to 2,
        Regex("\\b(third|3rd|teesra|tisra|teesri|tisri)\\b|तीसरा|तीसरी|तीसरे", RegexOption.IGNORE_CASE) to 3,
        Regex("\\b(fourth|4th|chautha|chauthi)\\b|चौथा|चौथी", RegexOption.IGNORE_CASE) to 4,
        Regex("\\b(fifth|5th|paanchva|panchva)\\b|पांचवां|पाँचवाँ", RegexOption.IGNORE_CASE) to 5,
        Regex("\\b(last|aakhri|akhri)\\b|आख़िरी|आखिरी", RegexOption.IGNORE_CASE) to -1,
    )
    private val itemNouns = Regex(
        "\\b(video|videos|result|results|item|items|song|songs|track|post|posts|link|one|option|reel|short|chat|" +
            "message|email|mail|photo|picture|image|product|contact|wala|wali|waala|waali)\\b|वीडियो|गाना|रिज़ल्ट|रिजल्ट|वाला|वाली|फोटो|पोस्ट",
        RegexOption.IGNORE_CASE,
    )

    /** "first video" → 1, "दूसरा गाना" → 2, "last result" → -1, "Subscriptions" → null. */
    fun ordinal(target: String): Int? {
        val t = target.trim()
        val hit = ordinals.firstOrNull { it.first.containsMatchIn(t) } ?: return null
        // Bare "first"/"last" or "<ordinal> <noun>"; don't treat "Top charts" as an ordinal.
        val rest = hit.first.replace(t, " ").let { fillerWords.replace(it, " ") }.trim()
        return if (rest.isEmpty() || itemNouns.matches(rest) || itemNouns.containsMatchIn(rest) && rest.split(' ').size <= 2) hit.second else null
    }

    /** Best tappable element for a spoken target (fuzzy, transliterated), or null. */
    fun find(snap: ScreenSnapshot, target: String, minScore: Int = 55): UiNode? {
        ordinal(target)?.let { return nthItem(snap, it) }
        var best: UiNode? = null
        var bestScore = 0
        for ((n, s) in scored(snap, target)) {
            if (s > bestScore || s == bestScore && best != null && n.area in 1 until best.area) { best = n; bestScore = s }
        }
        return best?.takeIf { bestScore >= minScore }
    }

    /**
     * Every element that matches [target] about as well as the best one (within [COMPARABLE] points),
     * one per overlapping group (a label inside its own clickable row counts once). More than one =
     * ambiguous: the caller hands control to the user instead of guessing (FR-14).
     */
    fun findAll(snap: ScreenSnapshot, target: String, minScore: Int = 55): List<UiNode> {
        ordinal(target)?.let { return listOfNotNull(nthItem(snap, it)) }
        val hits = scored(snap, target).filter { it.second >= minScore }
        val top = hits.maxOfOrNull { it.second } ?: return emptyList()
        val kept = ArrayList<UiNode>()
        hits.filter { it.second >= top - COMPARABLE }
            .sortedWith(compareByDescending<Pair<UiNode, Int>> { it.second }.thenBy { it.first.area })
            .forEach { (n, _) -> if (kept.none { it.contains(n) || n.contains(it) }) kept += n }
        return kept.sortedWith(compareBy<UiNode> { it.t }.thenBy { it.l })
    }

    private const val COMPARABLE = 3

    /** Every element with a non-zero match score for [target]. */
    private fun scored(snap: ScreenSnapshot, target: String): List<Pair<UiNode, Int>> {
        val cleaned = fillerWords.replace(target, " ").trim().ifEmpty { target }
        val q = Fuzzy.key(cleaned)
        val out = ArrayList<Pair<UiNode, Int>>()
        for (n in snap.nodes) {
            if (!n.tappable && n.label.isBlank()) continue
            var s = 0
            for (field in arrayOf(n.text, n.desc, n.hint)) if (field.isNotBlank()) s = maxOf(s, Fuzzy.score(q, Fuzzy.key(field.take(80))))
            if (n.viewId.isNotBlank()) s = maxOf(s, Fuzzy.score(q, Fuzzy.key(n.viewId.replace('_', ' '))) - 8)
            if (s == 0) continue
            if (n.tappable) s += 4
            if (n.t < 0 || n.l < 0 || n.t > snap.height) s -= 20 // off-screen
            out += n to s
        }
        return out
    }

    /**
     * The n-th "content" item (1-based; -1 = last): tappable rows inside the main scrollable list,
     * excluding toolbars/nav bars and nested duplicates, in reading order.
     */
    fun nthItem(snap: ScreenSnapshot, n: Int): UiNode? {
        val items = contentItems(snap)
        if (items.isEmpty()) return null
        return if (n < 0) items.last() else items.getOrNull(n - 1)
    }

    fun contentItems(snap: ScreenSnapshot): List<UiNode> {
        val h = snap.height.coerceAtLeast(1)
        val list = snap.nodes.filter { it.scrollable }.maxByOrNull { it.area }
        val candidates = snap.nodes.filter { x ->
            x.clickable && !x.editable && x.area > 0 &&
                (x.b - x.t) >= h * 0.04 &&                      // not a tiny icon row
                x.t >= h * 0.06 && x.t <= h * 0.92 &&            // below the toolbar, above the nav bar
                (x.r - x.l) >= snap.width * 0.30 &&              // a row or a card, not a small button
                (list == null || list.contains(x) || list == x)
        }
        // Keep outermost rows only (a card containing a title button counts once).
        val outer = candidates.filter { c -> candidates.none { o -> o !== c && o.contains(c) && o != list } }
        return outer.sortedWith(compareBy<UiNode> { it.t / 8 }.thenBy { it.l })
    }

    fun findSearchBox(snap: ScreenSnapshot): SearchBox? {
        val edits = snap.nodes.filter { it.editable }
        edits.firstOrNull { searchWords.containsMatchIn(it.allText) }?.let { return SearchBox.Field(it) }
        edits.firstOrNull { it.focused }?.let { return SearchBox.Field(it) }
        // A search icon/button: description, text or view id says "search".
        snap.nodes.filter { (it.clickable || it.underClickable) && searchWords.containsMatchIn(it.allText) }
            .minByOrNull { it.t * 4 + it.l / 4 } // the one nearest the top
            ?.let { return SearchBox.Opener(it) }
        edits.singleOrNull()?.let { return SearchBox.Field(it) }
        return null
    }

    /** The editable field to type into: focused first, else the top-most one. */
    fun typingTarget(snap: ScreenSnapshot): UiNode? =
        snap.nodes.firstOrNull { it.editable && it.focused } ?: snap.nodes.filter { it.editable }.minByOrNull { it.t }

    /** Main scrollable container (largest by area). */
    fun mainScrollable(snap: ScreenSnapshot): UiNode? = snap.nodes.filter { it.scrollable }.maxByOrNull { it.area }
}

/**
 * The agent must never send, pay, buy, delete… on its own initiative. A risky button may be pressed
 * only when the user's own words asked for that kind of action. The label families and categories
 * live in [com.skynet.jarvis.exec.Risk] (the single policy); this is the screen-side name for it.
 */
object Safety {
    /** Is this label a button that acts in the world (outbound / irreversible)? */
    fun isRisky(label: String): Boolean = Risk.ofLabel(label).needsReview

    /** May the agent press [label] for this [goal]? */
    fun allowed(label: String, goal: String): Boolean = Risk.labelAllowed(label, goal)
}
