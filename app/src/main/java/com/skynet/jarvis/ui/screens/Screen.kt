/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.screens

import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.skynet.jarvis.core.Graph
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.ui.MainActivity
import com.skynet.jarvis.ui.neo.Neo
import com.skynet.jarvis.ui.neo.NeoPopButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.lifecycle.repeatOnLifecycle
import com.skynet.jarvis.ui.neo.Tokens
import com.skynet.jarvis.ui.neo.glyphText
import com.skynet.jarvis.ui.neo.statusGlyph

/** One tab. [scope] is cancelled when you leave the tab, so collectors and loops stop. */
abstract class Screen(val host: MainActivity) {
    val g: Graph get() = JarvisApp.graph
    lateinit var scope: CoroutineScope

    abstract fun build(root: LinearLayout)
    open fun onShown() {}
    open fun onHide() {}

    /** Name for frame stats (Debug → Frames). */
    open val frameTag: String get() = javaClass.simpleName.removeSuffix("Screen")

    /**
     * Runs [block] now and then every [periodMs] — only while Skynet is on screen (STARTED). In the background
     * nothing wakes up (FR-43: zero idle cost), and it resumes when you come back.
     */
    fun every(periodMs: Long, block: suspend () -> Unit) = scope.launch {
        host.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (isActive) { block(); delay(periodMs) }
        }
    }
}

/** A settings-style row: status glyph + title + subtitle on the left, compact pop button on the right. */
fun ViewGroup.actionRow(
    ok: Boolean?, title: String, subtitle: String?, button: String?, onClick: (() -> Unit)? = null,
): LinearLayout {
    val ctx = context
    val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    val left = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    row.minimumHeight = Neo.dp(ctx, Tokens.TOUCH_MIN_DP)
    val (glyph, c) = statusGlyph(ok)
    left.addView(TextView(ctx).apply {
        text = glyphText(glyph, c, title)
        setTextColor(Neo.TEXT); textSize = Tokens.Type.LEAD; typeface = Neo.medium
    })
    if (subtitle != null) left.addView(TextView(ctx).apply {
        text = subtitle; setTextColor(Neo.MUTED); textSize = Tokens.Type.CAPTION
        setPadding(Neo.dp(ctx, Tokens.Space.XL), Neo.dp(ctx, 2), 0, 0)
    })
    row.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = Neo.dp(ctx, Tokens.Space.S) })
    if (button != null && onClick != null) {
        row.addView(NeoPopButton(ctx, button, if (ok == true) NeoPopButton.Style.SECONDARY else NeoPopButton.Style.PRIMARY, compact = true)
            .apply { setOnClickListener { onClick() } })
    }
    addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        .apply { bottomMargin = Neo.dp(ctx, Tokens.Space.M) })
    return row
}
