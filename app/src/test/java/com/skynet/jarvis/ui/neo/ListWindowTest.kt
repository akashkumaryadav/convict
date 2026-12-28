/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.ui.neo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListWindowTest {
    @Test fun showsOnePageThenGrowsByPages() {
        val w = ListWindow(pageSize = 20)
        assertEquals(0, w.visible(0))
        assertEquals(7, w.visible(7))
        assertEquals(20, w.visible(200))
        w.more()
        assertEquals(40, w.visible(200))
        assertEquals(35, w.visible(35))
    }

    @Test fun moreLabelSaysHowManyAreLeft() {
        val w = ListWindow(pageSize = 20)
        assertNull(w.moreLabel(20))
        assertEquals("Show 20 more · 180 left", w.moreLabel(200))
        assertEquals("Show 5 more", w.moreLabel(25))
    }

    @Test fun resetGoesBackToTheFirstPage() {
        val w = ListWindow(pageSize = 10)
        w.more(); w.more()
        assertEquals(30, w.visible(100))
        w.reset()
        assertEquals(10, w.visible(100))
    }

    @Test fun neverMoreThanTheHardCap() {
        val w = ListWindow(pageSize = 50, maxRows = 120)
        repeat(10) { w.more() }
        assertEquals(120, w.visible(10_000))
        assertNull(w.moreLabel(10_000))
    }
}
