/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

/**
 * One numbered element the model may act on ([n] is what it answers with: "TAP 3"). [parent] = the mark of
 * the row / card it sits in (rendered on that row's line, which is its context); [fromId] = the label is
 * only its view id (dropped when the row already says what it is).
 */
data class Mark(
    val n: Int, val node: UiNode, val role: String, val label: String,
    val context: String? = null, val parent: Int? = null, val fromId: Boolean = false,
)

/** The pruned, numbered screen (FR-37). [truncated] = elements were left out by the caps. */
data class PrunedScreen(val pkg: String, val marks: List<Mark>, val scrollable: Boolean, val truncated: Boolean) {
    /** The node behind mark [n] (1-based), or null for a number that isn't on screen. */
    fun node(n: Int): UiNode? = marks.getOrNull(n - 1)?.takeIf { it.n == n }?.node

    /**
     * One line per row; the buttons inside a row follow it on the same line. Role only when it isn't a
     * plain tappable (edit / check / list):
     *   app=com.google.android.youtube scrollable
     *   [1] "Search"
     *   [2] edit "Search YouTube" focused
     *   [3] "Lofi hip hop radio · Channel 0" [4] "Go to channel" [5] "Action menu"
     */
    fun render(): String = buildString {
        append(header())
        for (m in marks) append(if (m.parent == null) '\n' else ' ').append(chunk(m))
        if (truncated) append("\n…")
    }

    internal fun header() = header(pkg, scrollable)

    companion object {
        internal fun header(pkg: String, scrollable: Boolean) = "app=$pkg" + if (scrollable) " scrollable" else ""

        internal fun chunk(m: Mark): String = buildString {
            append('[').append(m.n).append(']')
            if (m.role != ROLE_TAP) append(' ').append(m.role)
            if (m.label.isNotEmpty() && !(m.parent != null && m.fromId)) append(" \"").append(m.label).append('"')
            m.context?.let { append(" in \"").append(it).append('"') }
            if (m.node.focused) append(" focused")
            if (m.node.selected) append(" on")
        }

        const val ROLE_TAP = "tap"
    }
}

/**
 * FR-37, after AutoDroid's UI-tree pruning and Set-of-Mark prompting: shrink the accessibility snapshot
 * to what the model can act on, numbered [1]…[n] top to bottom. Pure (snapshot in, marks out).
 *
 * Kept: visible, enabled, interactive elements (clickable / editable / scrollable / checkable) that have
 * a label: their own text / description / hint, a vision description ([described]), the text inside them
 * (a clickable card is named by its title), or their view id. Dropped: off-screen, disabled, decorative
 * (non-interactive) and unlabelled ones; a child with the same label as the row around it.
 * Duplicate labels ("Action menu" on every card) get one ancestor label for context.
 * Capped at [MAX_MARKS] elements and [MAX_CHARS] characters (≈ tokens × 4) — prompt size is latency.
 */
object ScreenPruner {
    const val MAX_MARKS = 40
    const val MAX_CHARS = 1_400
    const val LABEL_CHARS = 28
    /** A "row" that holds other elements on its line is smaller than this share of the screen. */
    private const val ROW_MAX_FRACTION = 0.35
    private const val CONTEXT_CHARS = 24

    fun prune(
        snap: ScreenSnapshot,
        maxMarks: Int = MAX_MARKS,
        maxChars: Int = MAX_CHARS,
        described: Map<Int, String> = emptyMap(),
    ): PrunedScreen {
        val visible = snap.nodes.filter { onScreen(it, snap) }
        val interactive = visible.filter { it.enabled && interactive(it) }
        val inner = innerTexts(visible, interactive)

        // 1. Label and role for each candidate; unlabelled ones go.
        val candidates = interactive.mapNotNull { n ->
            val label = clip(labelOf(n, described, inner[n.i].orEmpty()), LABEL_CHARS)
            val role = roleOf(n)
            if (label.isEmpty() && role != "edit") null else Triple(n, role, label)
        }.filterNot { (n, role, _) -> role == "list" && n.label.isBlank() } // scroll is a verb, not a mark

        // 2. Dedupe: same label nested in each other (a row and its own button) counts once (the outer).
        val kept = candidates.filter { (n, _, label) ->
            label.isEmpty() || candidates.none { (o, _, ol) ->
                o !== n && ol.equals(label, ignoreCase = true) && (o.contains(n) || sameBounds(o, n) && o.i < n.i)
            }
        }

        // 3. Rows: an element inside a smaller-than-screen tappable row / card goes on that row's line.
        val maxRow = snap.width.toLong() * snap.height * ROW_MAX_FRACTION
        val rows = kept.filter { (n, role, _) -> (n.clickable || n.checkable) && role != "edit" && (maxRow <= 0 || n.area <= maxRow) }
        val parentOf = HashMap<Int, UiNode>()
        for ((n, _, _) in kept) {
            rows.filter { (o, _, _) -> o !== n && o.contains(n) }.minByOrNull { it.first.area }?.let { parentOf[n.i] = it.first }
        }
        // Only one level: a row inside another row stays a row of its own.
        val roots = kept.filter { parentOf[it.first.i] == null || parentOf[parentOf.getValue(it.first.i).i] != null }
            .onEach { parentOf.remove(it.first.i) }
        val reading = compareBy<Triple<UiNode, String, String>> { it.first.t / 8 }.thenBy { it.first.l }
        val ordered = roots.sortedWith(reading).flatMap { r -> listOf(r) + kept.filter { parentOf[it.first.i] === r.first }.sortedWith(compareBy({ it.first.l }, { it.first.t })) }

        // 4. Context for repeated labels that aren't already on a row's line; number; cap.
        val counts = kept.groupingBy { it.third.lowercase() }.eachCount()
        val marks = ArrayList<Mark>(minOf(ordered.size, maxMarks))
        val numberOf = HashMap<Int, Int>()
        var chars = PrunedScreen.header(snap.pkg, true).length
        var truncated = false
        for ((n, role, label) in ordered) {
            val row = parentOf[n.i]
            val parent = row?.let { numberOf[it.i] }
            if (row != null && parent == null) continue // its row was cut: so is it
            val ctx = if (parent == null && label.isNotEmpty() && (counts[label.lowercase()] ?: 0) > 1) contextOf(n, label, visible, inner) else null
            val m = Mark(marks.size + 1, n, role, label, ctx, parent, fromId = n.label.isBlank() && described[n.i].isNullOrBlank() && inner[n.i].isNullOrEmpty())
            val len = PrunedScreen.chunk(m).length + 1
            if (marks.size >= maxMarks || chars + len > maxChars) { truncated = true; break }
            marks += m
            numberOf[n.i] = m.n
            chars += len
        }
        return PrunedScreen(snap.pkg, marks, scrollable = visible.any { it.scrollable }, truncated = truncated)
    }

    /** Interactive, visible, enabled elements with no label of any kind: the only ones vision may describe (FR-38). */
    fun unlabeled(snap: ScreenSnapshot): List<UiNode> {
        val visible = snap.nodes.filter { onScreen(it, snap) }
        val interactive = visible.filter { it.enabled && interactive(it) && !it.scrollable }
        val inner = innerTexts(visible, interactive)
        return interactive.filter { it.label.isBlank() && it.viewId.isBlank() && inner[it.i].isNullOrEmpty() && !it.editable }
    }

    private fun interactive(n: UiNode) = n.clickable || n.editable || n.scrollable || n.checkable

    private fun onScreen(n: UiNode, s: ScreenSnapshot): Boolean {
        if (n.r <= n.l || n.b <= n.t) return false
        if (n.r <= 0 || n.b <= 0) return false
        if (s.width > 0 && n.l >= s.width) return false
        if (s.height > 0 && n.t >= s.height) return false
        return true
    }

    private fun sameBounds(a: UiNode, b: UiNode) = a.l == b.l && a.t == b.t && a.r == b.r && a.b == b.b

    /**
     * Each non-interactive text belongs to the smallest interactive element around it (a card's title
     * names the card, not the full-screen container). Returns node index → its texts, in reading order.
     */
    private fun innerTexts(visible: List<UiNode>, interactive: List<UiNode>): Map<Int, List<String>> {
        val out = HashMap<Int, MutableList<String>>()
        val owners = interactive.filter { it.clickable || it.checkable }
        for (t in visible) {
            if (interactive(t) || t.label.isBlank()) continue
            val owner = owners.filter { it.contains(t) }.minByOrNull { it.area } ?: continue
            out.getOrPut(owner.i) { ArrayList() } += t.label
        }
        return out
    }

    private fun labelOf(n: UiNode, described: Map<Int, String>, inner: List<String>): String {
        n.label.takeIf { it.isNotBlank() }?.let { return it }
        described[n.i]?.takeIf { it.isNotBlank() }?.let { return it }
        // A card is named by its title; a short title ("Internet") gets its summary too ("Home-WiFi").
        if (inner.isNotEmpty()) return if (inner[0].length >= 16 || inner.size == 1) inner[0] else inner.take(2).joinToString(" · ")
        return n.viewId.replace('_', ' ').trim()
    }

    /** "edit", "check", "list" or "tap" (a plain tappable: no role word in the prompt). Also names steps for skills. */
    fun roleOf(n: UiNode): String = when {
        n.editable -> "edit"
        n.checkable -> "check"
        n.scrollable && !n.clickable -> "list"
        else -> PrunedScreen.ROLE_TAP
    }

    private fun contextOf(n: UiNode, label: String, visible: List<UiNode>, inner: Map<Int, List<String>>): String? {
        // The smallest labelled element around it…
        visible.filter { it.contains(n) && it.label.isNotBlank() && !it.label.equals(label, true) }
            .minByOrNull { it.area }?.let { return clip(it.label, CONTEXT_CHARS) }
        // …else the nearest text in the same card (siblings: the card's title beside its menu button).
        val card = visible.filter { it.contains(n) && it.clickable }.minByOrNull { it.area }
        val sib = card?.let { inner[it.i]?.firstOrNull() }
            ?: visible.filter { !interactive(it) && it.label.isNotBlank() && kotlin.math.abs(it.t - n.t) < (n.b - n.t).coerceAtLeast(1) }
                .minByOrNull { kotlin.math.abs(it.l - n.l) }?.label
        return sib?.let { clip(it, CONTEXT_CHARS) }
    }

    private fun clip(s: String, max: Int): String {
        val one = s.replace(Regex("\\s+"), " ").trim()
        return if (one.length <= max) one else one.take(max - 1).trimEnd() + "…"
    }
}
