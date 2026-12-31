/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.neo

/**
 * FR-44: Skynet's one design-token set. Pure (no Android types), so the contrast and spacing rules are
 * JVM-tested in TokensTest / ContrastTest. [Neo] exposes these to views; screens never use raw numbers.
 *
 * v0.10 "Ember": the language of the Convict section of the author's portfolio — a warm near-black
 * ground lit by a copper glow, editorial serif headings, Inter body text, a monospace terminal, and one
 * peach accent. Calm and soft where v0.9 was loud and hard-edged.
 *
 * Rules:
 *  - Spacing is the 4-pt grid: 4 / 8 / 12 / 16 / 24 / 32 dp ([Space]). Ad-hoc margins snap to it.
 *  - Corners are soft: cards 14, buttons and inputs 10, chips and pills fully round, the hero 22 ([Radius]).
 *  - Depth comes from light, not shadow: a radial copper glow and a faint dot grid behind the hero, and
 *    hairline borders elsewhere. Only floating surfaces over other apps have elevation ([Elevation]).
 *  - Text uses the inks in [Ink] (and status inks only beside a glyph); every pair in [textPairs] is ≥ 4.5:1.
 *    [Ink.FAINT] is decoration (hairlines, pending glyphs, disabled) and never text.
 *  - Headings are serif and sentence case; eyebrows are small, uppercase, widely tracked and copper.
 *  - Every touch target is ≥ [TOUCH_MIN_DP]. Motion is ≤ [Motion.MAX] ms (the orb's slow morph excepted).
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
        const val HERO = 36f      // Home's serif headline
        const val DISPLAY = 32f   // a big number (spent this month)
        const val H1 = 28f        // screen title (serif)
        const val H2 = 20f        // section title (serif)
        const val TITLE = 17f     // card title
        const val LEAD = 15f      // row title, inputs
        const val BODY = 14f
        const val SMALL = 13f     // secondary text
        const val CAPTION = 12f   // mono, sub-lines
        const val LABEL = 11f     // uppercase eyebrows
        const val MICRO = 10f     // status pill
        val scale = listOf(HERO, DISPLAY, H1, H2, TITLE, LEAD, BODY, SMALL, CAPTION, LABEL, MICRO)
        /** Body line height (Inter reads best a little open). */
        const val LINE = 1.3f
        /** Serif headings sit tight. */
        const val LINE_TIGHT = 1.08f
        /** Tracking, in em: serif headings pull in; eyebrows spread like the portfolio's kicker. */
        const val TRACK_HEADING = -0.02f
        const val TRACK_EYEBROW = 0.24f
    }

    object Surface {
        /** The portfolio's #171615: warm near-black. */
        const val BG = 0xFF171615.toInt()
        const val SURFACE = 0xFF1E1C1A.toInt()
        const val SURFACE_2 = 0xFF282522.toInt()
        const val STROKE = 0xFF34302C.toInt()
        /** The hero's copper glow (radial, behind the orb) and its cool counter-glow in the far corner. */
        const val GLOW_WARM = 0xFF3A2116.toInt()
        const val GLOW_COOL = 0xFF23262F.toInt()
        /** The terminal card: darker than the ground (rgba(0,0,0,.35) on BG). */
        const val TERMINAL = 0xFF100F0E.toInt()
    }

    object Ink {
        const val TEXT = 0xFFF4EDE4.toInt()
        const val MUTED = 0xFFB6ADA2.toInt()
        /** Hints, footers, unselected tabs: quieter than MUTED but still ≥ 4.5:1. */
        const val SUBTLE = 0xFF9C9389.toInt()
        /** Decoration only (hairlines, pending glyphs, disabled). */
        const val FAINT = 0xFF5A534C.toInt()
        /** Red that reads as text on the dark surfaces (failure lines, the recording heading). */
        const val CRIT_TEXT = 0xFFF0756A.toInt()
        /** The terminal's "RULE" line. */
        const val RULE = 0xFFA9D39A.toInt()
    }

    /** The one accent: peach for fills and selection, a brighter peach for emphasis in text, copper for rules. */
    object Accent {
        const val FACE = 0xFFF2A47B.toInt()
        const val EMPH = 0xFFFFB48A.toInt()
        /** The caret and the mic glyph. */
        const val HOT = 0xFFFF8D55.toInt()
        /** Quote rules, the tab underline, the toggle track when on. */
        const val DEEP = 0xFFB5532B.toInt()
        /** A selected row / pressed tint on dark. */
        const val TINT = 0xFF3A2116.toInt()
        /** Orb particle colours (scenes.js colorA → colorB). */
        const val ORB_A = 0xFFFF7A3D.toInt()
        const val ORB_B = 0xFFFFE2C4.toInt()
    }

    /** Data blue + reserved status colours (always with a glyph and a label), stepped light for the warm ground. */
    object Status {
        const val DATA = 0xFF4A9AF0.toInt()
        const val GOOD = 0xFF3DBE52.toInt()
        const val WARN = 0xFFFBB315.toInt()
        const val SERIOUS = 0xFFF18A59.toInt()
        const val CRIT = 0xFFDC3C3D.toInt()
    }

    /** Button faces (fill, ink, border or 0 for none). */
    object Button {
        /** Outlined, like the portfolio's "View on GitHub". */
        const val SECONDARY_FACE = 0xFF1E1C1A.toInt()
        const val SECONDARY_BORDER = 0xFF5C554E.toInt()
        const val SECONDARY_PRESSED = 0xFF2A2725.toInt()
        const val LIGHT_FACE = 0xFFF4EDE4.toInt()
        /** Darker than [Status.CRIT] so light text on it passes 4.5:1. */
        const val DANGER_FACE = 0xFFC42B2C.toInt()
        const val HEIGHT = 52
        const val HEIGHT_COMPACT = 48
        const val PAD_H = 28
        const val PAD_H_COMPACT = 18
    }

    object Radius {
        const val CARD = 14
        const val BUTTON = 10
        const val INPUT = 10
        /** Chips, pills, the mode switcher: fully round (clamped to half the height). */
        const val PILL = 999
        /** The hero panel on Home (the portfolio's 22 px). */
        const val HERO = 22
        const val TERMINAL = 10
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
        const val ACCENT_BAR_H = 2
        /** The copper rule left of a quote. */
        const val QUOTE_RULE = 2
    }

    object Motion {
        const val PRESS = 70L
        const val SHORT = 160L
        const val MEDIUM = 240L
        const val MAX = 260L
        const val STAGGER = 40L
        const val RISE_DP = 10
        /** The orb's idle spin stops after this long without a touch or a state change (battery). */
        const val ORB_IDLE_SLEEP_MS = 20_000L
    }

    /** Dot grid behind the hero (portfolio: 1 px dots every 18 px at 6 % white). */
    object Grid {
        const val STEP = 18
        const val DOT = 0x0FFFFFFF
    }

    /** Typeface roles; [Neo] maps them to the bundled fonts (res/font, SIL OFL — assets/licenses). */
    enum class Face { SERIF, SERIF_ITALIC, SANS, SANS_MEDIUM, SANS_SEMIBOLD, MONO, HAND }

    const val TOUCH_MIN_DP = 48

    data class Pair(val name: String, val ink: Int, val background: Int)

    /** Every text-on-background combination the UI uses. ContrastTest holds each to WCAG AA (4.5:1). */
    val textPairs: List<Pair> = buildList {
        val grounds = listOf("BG" to Surface.BG, "SURFACE" to Surface.SURFACE, "SURFACE_2" to Surface.SURFACE_2, "TERMINAL" to Surface.TERMINAL)
        val inks = listOf(
            "TEXT" to Ink.TEXT, "MUTED" to Ink.MUTED, "SUBTLE" to Ink.SUBTLE, "CRIT_TEXT" to Ink.CRIT_TEXT, "RULE" to Ink.RULE,
            "ACCENT" to Accent.FACE, "EMPH" to Accent.EMPH, "WARN" to Status.WARN, "GOOD" to Status.GOOD, "SERIOUS" to Status.SERIOUS, "DATA" to Status.DATA,
        )
        for ((gn, g) in grounds) for ((n, i) in inks) add(Pair("$n on $gn", i, g))
        // The hero's glow is the lightest ground text sits on.
        add(Pair("TEXT on glow", Ink.TEXT, Surface.GLOW_WARM))
        add(Pair("MUTED on glow", Ink.MUTED, Surface.GLOW_WARM))
        add(Pair("ACCENT on glow", Accent.FACE, Surface.GLOW_WARM))
        add(Pair("TEXT on accent tint", Ink.TEXT, Accent.TINT))
        add(Pair("primary button", Surface.BG, Accent.FACE))
        add(Pair("secondary button", Ink.TEXT, Button.SECONDARY_FACE))
        add(Pair("secondary button pressed", Ink.TEXT, Button.SECONDARY_PRESSED))
        add(Pair("light button", Surface.BG, Button.LIGHT_FACE))
        add(Pair("danger button", Ink.TEXT, Button.DANGER_FACE))
        add(Pair("selected chip / ON pill", Surface.BG, Accent.FACE))
        add(Pair("attention pill", Surface.BG, Status.WARN))
        add(Pair("muted on secondary button", Ink.MUTED, Button.SECONDARY_FACE))
    }
}
