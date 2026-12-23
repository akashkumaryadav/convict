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

/** One tab. [scope] is cancelled when you leave the tab, so collectors and loops stop. */
abstract class Screen(val host: MainActivity) {
    val g: Graph get() = JarvisApp.graph
    lateinit var scope: CoroutineScope

    abstract fun build(root: LinearLayout)
    open fun onShown() {}
    open fun onHide() {}
}

/** A settings-style row: status glyph + title + subtitle on the left, compact pop button on the right. */
fun ViewGroup.actionRow(
    ok: Boolean?, title: String, subtitle: String?, button: String?, onClick: (() -> Unit)? = null,
): LinearLayout {
    val ctx = context
    val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    val left = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    val (glyph, c) = when (ok) { true -> "●" to Neo.GOOD; false -> "○" to Neo.CRIT; null -> "◐" to Neo.WARN }
    left.addView(TextView(ctx).apply {
        text = android.text.SpannableString("$glyph  $title").apply {
            setSpan(android.text.style.ForegroundColorSpan(c), 0, glyph.length, 0)
        }
        setTextColor(Neo.TEXT); textSize = 15f; typeface = Neo.medium
    })
    if (subtitle != null) left.addView(TextView(ctx).apply {
        text = subtitle; setTextColor(Neo.MUTED); textSize = 12f
        setPadding(Neo.dp(ctx, 22), Neo.dp(ctx, 2), 0, 0)
    })
    row.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    if (button != null && onClick != null) {
        row.addView(NeoPopButton(ctx, button, if (ok == true) NeoPopButton.Style.SECONDARY else NeoPopButton.Style.PRIMARY, compact = true)
            .apply { setOnClickListener { onClick() } })
    }
    addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        .apply { bottomMargin = Neo.dp(ctx, 14) })
    return row
}
