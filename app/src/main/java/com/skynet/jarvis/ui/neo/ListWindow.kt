/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.neo

/**
 * FR-42: a list that can grow (receipts, access log, skills, debug log) never inflates every row at once:
 * it shows one page and a "Show more" row. Pure; JVM-tested in ListWindowTest.
 */
class ListWindow(val pageSize: Int = 20, val maxRows: Int = 400) {
    private var pages = 1

    /** How many of [total] rows to build now. */
    fun visible(total: Int): Int = minOf(total, pages * pageSize, maxRows)

    fun more() { pages++ }

    fun reset() { pages = 1 }

    /** "Show 20 more · 180 left", or null when everything (or the cap) is shown. */
    fun moreLabel(total: Int): String? {
        val shown = visible(total)
        val left = minOf(total, maxRows) - shown
        if (left <= 0) return null
        val next = minOf(pageSize, left)
        val remaining = total - shown
        return if (remaining > next) "Show $next more · $remaining left" else "Show $next more"
    }
}
