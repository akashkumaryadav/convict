/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import android.animation.LayoutTransition
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.skynet.jarvis.ui.neo.Motion
import com.skynet.jarvis.ui.neo.enter
import com.skynet.jarvis.ui.neo.exit
import com.skynet.jarvis.ui.neo.smoothLayout

/**
 * A list whose rows enter/leave with the shared Motion helpers (enter / exit) while
 * [smoothLayout] slides the neighbours to open or close the gap. The layout transition's own
 * fade for appearing/disappearing rows is switched off so it doesn't fight enter()/exit().
 */
fun ViewGroup.smoothList(): ViewGroup = apply {
    smoothLayout()
    layoutTransition?.apply {
        disableTransitionType(LayoutTransition.APPEARING)
        disableTransitionType(LayoutTransition.DISAPPEARING)
    }
}

/** Fades the row out, then removes it; the list closes the gap smoothly. */
fun ViewGroup.removeAnimated(v: View, then: () -> Unit = {}) {
    v.isEnabled = false
    v.exit { removeView(v); then() }
}

/**
 * Keeps [container]'s rows in step with [items] by key: rows that disappeared leave with exit(),
 * new rows cascade in with enter(), changed rows are rebuilt in place (no flicker for the rest).
 */
class KeyedRows<T>(
    private val container: LinearLayout,
    private val key: (T) -> String,
    private val build: (T) -> View,
) {
    private val rows = LinkedHashMap<String, Pair<T, View>>()

    fun forget(k: String) { rows.remove(k) }

    fun submit(items: List<T>) {
        val keys = items.map(key).toSet()
        for ((k, pair) in rows.entries.toList()) {
            if (k !in keys) { rows.remove(k); container.removeAnimated(pair.second) }
        }
        var appeared = 0
        items.forEachIndexed { i, item ->
            val k = key(item)
            val old = rows[k]
            when {
                old == null -> {
                    val v = build(item)
                    container.addView(v, i.coerceAtMost(container.childCount))
                    v.enter(delayMs = Motion.STAGGER * minOf(appeared++, 6))
                    rows[k] = item to v
                }
                old.first != item -> {
                    val at = container.indexOfChild(old.second).takeIf { it >= 0 } ?: i.coerceAtMost(container.childCount)
                    container.removeView(old.second)
                    val v = build(item)
                    container.addView(v, at)
                    rows[k] = item to v
                }
            }
        }
    }
}

/** Builds a row with the Neo helpers (which add to their parent) and hands it back detached. */
fun detachedRow(ctx: android.content.Context, block: LinearLayout.() -> Unit): View {
    val holder = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    holder.block()
    val v = holder.getChildAt(0)
    holder.removeAllViews()
    return v
}

/** Yes/No dialog as a suspend call (dismissing = no). */
suspend fun Screen.askYesNo(title: String, message: String, yes: String = "Yes"): Boolean =
    kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        var done = false
        fun finish(v: Boolean) { if (!done && cont.isActive) { done = true; cont.resumeWith(Result.success(v)) } }
        val d = android.app.AlertDialog.Builder(host, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title).setMessage(message)
            .setPositiveButton(yes) { _, _ -> finish(true) }
            .setNegativeButton("Cancel") { _, _ -> finish(false) }
            .setOnDismissListener { finish(false) }
            .show()
        cont.invokeOnCancellation { d.dismiss() }
    }

/** One-line text dialog as a suspend call: the entered text, or null when cancelled. */
suspend fun Screen.askText(title: String, initial: String, hint: String, yes: String = "Save"): String? =
    kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        var done = false
        fun finish(v: String?) { if (!done && cont.isActive) { done = true; cont.resumeWith(Result.success(v)) } }
        val field = android.widget.EditText(host).apply {
            setText(initial); this.hint = hint; setSelection(initial.length); isSingleLine = true
            setTextColor(com.skynet.jarvis.ui.neo.Neo.TEXT); setHintTextColor(com.skynet.jarvis.ui.neo.Neo.SUBTLE)
        }
        val box = android.widget.FrameLayout(host).apply {
            val p = com.skynet.jarvis.ui.neo.Neo.dp(host, 22); setPadding(p, com.skynet.jarvis.ui.neo.Neo.dp(host, 8), p, 0)
            addView(field)
        }
        val d = android.app.AlertDialog.Builder(host, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title).setView(box)
            .setPositiveButton(yes) { _, _ -> finish(field.text.toString()) }
            .setNegativeButton("Cancel") { _, _ -> finish(null) }
            .setOnDismissListener { finish(null) }
            .show()
        cont.invokeOnCancellation { d.dismiss() }
    }
