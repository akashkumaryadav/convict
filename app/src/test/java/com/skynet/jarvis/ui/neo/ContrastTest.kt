/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.neo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContrastTest {
    @Test fun blackOnWhiteIs21() {
        assertEquals(21.0, Contrast.ratio(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 0.01)
        assertEquals(1.0, Contrast.ratio(0xFF777777.toInt(), 0xFF777777.toInt()), 0.0001)
    }

    @Test fun orderDoesNotMatter() {
        val a = Tokens.Ink.TEXT; val b = Tokens.Surface.BG
        assertEquals(Contrast.ratio(a, b), Contrast.ratio(b, a), 1e-9)
    }

    @Test fun knownWcagValue() {
        // #767676 on white is the classic 4.54:1
        assertEquals(4.54, Contrast.ratio(0xFF767676.toInt(), 0xFFFFFFFF.toInt()), 0.01)
    }

    @Test fun everyDeclaredTextPairMeetsAa() {
        assertTrue(Tokens.textPairs.size >= 20)
        for (p in Tokens.textPairs) {
            val r = Contrast.ratio(p.ink, p.background)
            assertTrue("${p.name}: %.2f:1 is below 4.5:1".format(r), r >= Contrast.AA)
        }
    }

    @Test fun decorativeFaintIsNotAText() {
        // FAINT is for hairlines, pending glyphs and disabled states only; it would fail as text.
        assertTrue(Contrast.ratio(Tokens.Ink.FAINT, Tokens.Surface.BG) < Contrast.AA)
        assertTrue(Tokens.textPairs.none { it.ink == Tokens.Ink.FAINT })
    }

    @Test fun statusMarksMeetNonTextContrast() {
        for (c in listOf(Tokens.Status.GOOD, Tokens.Status.WARN, Tokens.Status.CRIT, Tokens.Status.DATA, Tokens.Accent.FACE)) {
            assertTrue(Contrast.ratio(c, Tokens.Surface.SURFACE) >= Contrast.NON_TEXT)
        }
    }
}
