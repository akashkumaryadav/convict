/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import com.skynet.jarvis.os.Fuzzy
import com.skynet.jarvis.os.ScreenSnapshot
import com.skynet.jarvis.os.Translit
import com.skynet.jarvis.os.UiNode
import kotlin.math.hypot

/**
 * Finds a recorded [ElementRef] on the live screen (FR-39 replay). Pure, JVM-tested.
 * View id and label are the evidence; role and hint add to it; the recorded position only breaks ties
 * between look-alikes (rows sharing an id). Two equally good candidates and no position = no match:
 * the replay stops there and the AI takes over instead of guessing (FR-14).
 */
object ElementLocator {
    fun find(snap: ScreenSnapshot, ref: ElementRef, values: Map<String, String> = emptyMap(), typing: Boolean = false): UiNode? {
        val label = fill(ref.label, values)
        val hint = fill(ref.hint, values)
        if (label.isBlank() && ref.viewId.isBlank() && hint.isBlank()) return byPosition(snap, ref, typing)
        val qLabel = label.takeIf { it.isNotBlank() }?.let(Fuzzy::key)
        val scored = ArrayList<Pair<UiNode, Int>>()
        for (n in snap.nodes) {
            if (typing && !n.editable) continue
            if (!typing && !n.tappable && !n.scrollable && n.label.isBlank()) continue
            var evidence = 0
            var s = 0
            if (ref.viewId.isNotBlank() && n.viewId.isNotBlank()) {
                if (n.viewId == ref.viewId) { s += 50; evidence++ } else s -= 15
            }
            if (qLabel != null) {
                val own = if (n.editable) n.desc else n.text.ifBlank { n.desc }
                val best = maxOf(
                    if (own.isNotBlank()) Fuzzy.score(qLabel, Fuzzy.key(own.take(80))) else 0,
                    if (n.desc.isNotBlank() && n.desc != own) Fuzzy.score(qLabel, Fuzzy.key(n.desc.take(80))) else 0,
                )
                when {
                    best >= 100 -> { s += 45; evidence++ }
                    best >= 80 -> { s += 30; evidence++ }
                    ref.viewId.isBlank() -> continue // a label was all we had, and it isn't here
                }
            }
            if (hint.isNotBlank() && n.hint.isNotBlank()) {
                if (Translit.norm(n.hint) == Translit.norm(hint)) { s += 25; evidence++ } else if (Fuzzy.score(hint, n.hint) >= 80) s += 10
            }
            if (ref.role.isNotBlank() && n.cls == ref.role) s += 10
            if (evidence == 0) continue
            if (n.t < 0 || n.l < 0 || n.t > snap.height) s -= 30 // off-screen
            ref.pos()?.let { (x, y) -> s -= (distance(snap, n, x, y) * 60).toInt() }
            scored += n to s
        }
        val ranked = scored.sortedWith(compareByDescending<Pair<UiNode, Int>> { it.second }.thenBy { it.first.area })
        val top = ranked.firstOrNull() ?: return null
        if (top.second < MIN_SCORE) return null
        val rival = ranked.drop(1).firstOrNull { (n, sc) -> sc >= top.second - TIE && !n.contains(top.first) && !top.first.contains(n) }
        return if (rival != null && ref.pos() == null) null else top.first
    }

    /** No identity at all: the nearest element of the same role, if it is close. */
    private fun byPosition(snap: ScreenSnapshot, ref: ElementRef, typing: Boolean): UiNode? {
        val (x, y) = ref.pos() ?: return null
        return snap.nodes.asSequence()
            .filter { (if (typing) it.editable else it.tappable) && (ref.role.isBlank() || it.cls == ref.role) && it.area > 0 }
            .map { it to distance(snap, it, x, y) }
            .filter { it.second <= NEAR }
            .minByOrNull { it.second }?.first
    }

    private fun ElementRef.pos(): Pair<Float, Float>? = if (x != null && y != null) x to y else null

    private fun distance(snap: ScreenSnapshot, n: UiNode, x: Float, y: Float): Double {
        val cx = (n.l + n.r) / 2.0 / snap.width.coerceAtLeast(1)
        val cy = (n.t + n.b) / 2.0 / snap.height.coerceAtLeast(1)
        return hypot(cx - x, cy - y)
    }

    /** "{q} live" with q = lofi → "lofi live". */
    fun fill(s: String, values: Map<String, String>): String =
        if ('{' !in s) s else Regex("\\{(\\w+)\\}").replace(s) { m -> values[m.groupValues[1]] ?: m.value }

    private const val MIN_SCORE = 30
    private const val TIE = 3
    private const val NEAR = 0.08
}
