/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.neo

/**
 * FR-44: Skynet's one design-token set. Pure (no Android types), so the contrast and spacing rules are
 * JVM-tested in TokensTest / ContrastTest. [Neo] exposes these to views; screens never use raw numbers.
 *
 * Rules:
 *  - Spacing is the 4-pt grid: 4 / 8 / 12 / 16 / 24 / 32 dp ([Space]). Ad-hoc margins snap to it.
 *  - Corners are sharp (cards, buttons, chips, inputs); only floating surfaces over other apps
 *    (the live task card) are rounded, and only those have elevation ([Radius], [Elevation]).
 *  - Depth comes from the NeoPOP hard shadow: a right + bottom edge offset ([Pop]), never blur.
 *  - Text uses the inks in [Ink] (and status inks only beside a glyph); every pair in [textPairs] is ≥ 4.5:1.
 *    [Ink.FAINT] is decoration (hairlines, pending glyphs, disabled) and never text.
 *  - Every touch target is ≥ [TOUCH_MIN_DP]. Motion is ≤ [Motion.MAX] ms.
 */
object Tokens {
    object Space {
        const val XS = 4
        const val S = 8
        const val M = 12
        const val L = 16
        const val XL = 24
        const val XXL = 32
        val scale = listOf(XS, S, M, L, XL, XXL)
        private val steps = intArrayOf(0, XS, S, M, L, XL, XXL)

        /** The nearest step of the scale (ties go to the roomier one); negatives are 0. Allocation-free. */
        fun snap(dp: Int): Int {
            if (dp <= 0) return 0
            var best = steps[0]
            for (s in steps) if (kotlin.math.abs(s - dp) <= kotlin.math.abs(best - dp)) best = s
            return best
        }
    }

    /** Type scale in sp, largest first. Respects the user's font scale (sp, wrap-content heights). */
    object Type {
        const val DISPLAY = 32f   // a big number (spent this month)
        const val H1 = 30f        // screen title
        const val H2 = 18f        // section title
        const val TITLE = 17f     // card title
        const val LEAD = 15f      // row title, inputs
        const val BODY = 14f
        const val SMALL = 13f     // secondary text
        const val CAPTION = 12f   // mono, sub-lines
        const val LABEL = 11f     // uppercase eyebrows, chips, tabs
        const val MICRO = 10f     // status pill
        val scale = listOf(DISPLAY, H1, H2, TITLE, LEAD, BODY, SMALL, CAPTION, LABEL, MICRO)
        const val LINE = 1.15f
    }

    object Surface {
        const val BG = 0xFF0D0D0D.toInt()
        const val SURFACE = 0xFF161616.toInt()
        const val SURFACE_2 = 0xFF1F1F1F.toInt()
        const val STROKE = 0xFF2B2B2B.toInt()
    }

    object Ink {
        const val TEXT = 0xFFF2F2F2.toInt()
        const val MUTED = 0xFF9A9A9A.toInt()
        /** Hints, footers, unselected tabs: quieter than MUTED but still ≥ 4.5:1. */
        const val SUBTLE = 0xFF8A8A8A.toInt()
        /** Decoration only (hairlines, pending glyphs, disabled). */
        const val FAINT = 0xFF5E5E5E.toInt()
        /** Red that reads as text on the dark surfaces (failure lines, the recording heading). */
        const val CRIT_TEXT = 0xFFF0605F.toInt()
    }

    object Accent {
        const val FACE = 0xFFE5FE40.toInt()
        const val RIGHT = 0xFFB9CF2B.toInt()
        const val BOTTOM = 0xFF869818.toInt()
    }

    /** Validated data blue + reserved status colours (always with a glyph and a label). */
    object Status {
        const val DATA = 0xFF338CED.toInt()
        const val GOOD = 0xFF0AAC23.toInt()
        const val WARN = 0xFFFBB315.toInt()
        const val SERIOUS = 0xFFF18A59.toInt()
        const val CRIT = 0xFFDC3C3D.toInt()
    }

    /** NeoPOP button faces and edges (face, right edge, bottom edge, ink, border or 0). */
    object Button {
        const val SECONDARY_FACE = 0xFF262626.toInt()
        const val SECONDARY_RIGHT = 0xFF3C3C3C.toInt()
        const val SECONDARY_BOTTOM = 0xFF2E2E2E.toInt()
        const val SECONDARY_BORDER = 0xFF4A4A4A.toInt()
        const val LIGHT_FACE = 0xFFF2F2F2.toInt()
        const val LIGHT_RIGHT = 0xFFBDBDBD.toInt()
        const val LIGHT_BOTTOM = 0xFF8E8E8E.toInt()
        /** Darker than [Status.CRIT] so white text on it passes 4.5:1. */
        const val DANGER_FACE = 0xFFC42B2C.toInt()
        const val DANGER_RIGHT = 0xFF9A2223.toInt()
        const val DANGER_BOTTOM = 0xFF6E1819.toInt()
    }

    /** NeoPOP hard-shadow geometry, dp. */
    object Pop {
        const val DEPTH = 5
        const val DEPTH_COMPACT = 3
        const val FACE_HEIGHT = 52
        const val FACE_HEIGHT_COMPACT = 45
        const val PAD_H = 48
        const val PAD_H_COMPACT = 28
        /** The agent cursor's hard shadow (pressed: collapses to 0.5). */
        const val CURSOR_SHADOW = 2f
    }

    object Radius {
        const val CARD = 0
        const val BUTTON = 0
        const val CHIP = 0
        /** Floating surfaces over other apps (the live task card). */
        const val FLOATING = 20
        /** Data-mark ends (meter, bars). */
        const val MARK = 4
    }

    object Elevation {
        const val FLAT = 0
        const val FLOATING = 8
    }

    object Stroke {
        const val HAIRLINE = 1
        const val ACCENT_BAR_W = 28
        const val ACCENT_BAR_H = 3
    }

    object Motion {
        const val PRESS = 70L
        const val SHORT = 160L
        const val MEDIUM = 240L
        const val MAX = 260L
        const val STAGGER = 40L
        const val RISE_DP = 10
    }

    const val TOUCH_MIN_DP = 48

    data class Pair(val name: String, val ink: Int, val background: Int)

    /** Every text-on-background combination the UI uses. ContrastTest holds each to WCAG AA (4.5:1). */
    val textPairs: List<Pair> = buildList {
        val grounds = listOf("BG" to Surface.BG, "SURFACE" to Surface.SURFACE, "SURFACE_2" to Surface.SURFACE_2)
        val inks = listOf(
            "TEXT" to Ink.TEXT, "MUTED" to Ink.MUTED, "SUBTLE" to Ink.SUBTLE, "CRIT_TEXT" to Ink.CRIT_TEXT,
            "ACCENT" to Accent.FACE, "WARN" to Status.WARN, "GOOD" to Status.GOOD, "SERIOUS" to Status.SERIOUS, "DATA" to Status.DATA,
        )
        for ((gn, g) in grounds) for ((n, i) in inks) add(Pair("$n on $gn", i, g))
        add(Pair("primary button", Surface.BG, Accent.FACE))
        add(Pair("secondary button", Ink.TEXT, Button.SECONDARY_FACE))
        add(Pair("light button", Surface.BG, Button.LIGHT_FACE))
        add(Pair("danger button", Ink.TEXT, Button.DANGER_FACE))
        add(Pair("selected chip / ON pill", Surface.BG, Accent.FACE))
        add(Pair("attention pill", Surface.BG, Status.WARN))
        add(Pair("muted on secondary button", Ink.MUTED, Button.SECONDARY_FACE))
    }
}
