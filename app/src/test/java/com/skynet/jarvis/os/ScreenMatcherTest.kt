/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenMatcherTest {
    // A YouTube-like results screen, 1080x2400.
    private val snap = ScreenSnapshot(
        "com.google.android.youtube", 1080, 2400,
        listOf(
            UiNode(0, l = 0, t = 0, r = 1080, b = 2400),
            UiNode(1, desc = "Search", viewId = "menu_item_1", clickable = true, l = 900, t = 80, r = 1000, b = 180),
            UiNode(2, desc = "Navigate up", clickable = true, l = 0, t = 80, r = 100, b = 180),
            UiNode(3, scrollable = true, cls = "RecyclerView", l = 0, t = 200, r = 1080, b = 2200),
            UiNode(4, desc = "lofi hip hop radio - beats to relax", clickable = true, l = 0, t = 220, r = 1080, b = 900),
            UiNode(5, text = "lofi hip hop radio", underClickable = true, l = 30, t = 700, r = 900, b = 760),
            UiNode(6, desc = "Chill lofi mix 2026", clickable = true, l = 0, t = 920, r = 1080, b = 1600),
            UiNode(7, desc = "Action menu", clickable = true, l = 980, t = 1500, r = 1060, b = 1580),
            UiNode(8, text = "Subscriptions", clickable = true, l = 600, t = 2250, r = 800, b = 2400),
            UiNode(9, text = "Subscribe", clickable = true, l = 800, t = 1000, r = 1000, b = 1060),
        ),
    )

    @Test fun ordinals() {
        assertEquals(1, ScreenMatcher.ordinal("first video"))
        assertEquals(1, ScreenMatcher.ordinal("the first result"))
        assertEquals(2, ScreenMatcher.ordinal("दूसरा वीडियो"))
        assertEquals(1, ScreenMatcher.ordinal("pehla wala"))
        assertEquals(-1, ScreenMatcher.ordinal("last"))
        assertNull(ScreenMatcher.ordinal("Top charts"))
        assertNull(ScreenMatcher.ordinal("Subscriptions"))
    }

    @Test fun nthItemSkipsToolbarAndNestedButtons() {
        assertEquals(4, ScreenMatcher.find(snap, "first video")?.i)
        assertEquals(6, ScreenMatcher.find(snap, "second video")?.i)
        assertEquals(6, ScreenMatcher.nthItem(snap, -1)?.i)
    }

    @Test fun byTextFuzzyAndHindi() {
        assertEquals(8, ScreenMatcher.find(snap, "subscriptions")?.i)
        assertEquals(8, ScreenMatcher.find(snap, "subscription tab")?.i)
        assertEquals(1, ScreenMatcher.find(snap, "search")?.i)
        assertEquals(1, ScreenMatcher.find(snap, "सर्च")?.i)
        assertEquals(6, ScreenMatcher.find(snap, "chill lofi mix")?.i)
        assertNull(ScreenMatcher.find(snap, "settings"))
    }

    @Test fun searchBox() {
        val box = ScreenMatcher.findSearchBox(snap)
        assertTrue(box is SearchBox.Opener && box.node.i == 1)
        val withField = snap.copy(nodes = snap.nodes + UiNode(10, hint = "Search YouTube", editable = true, focused = false, l = 100, t = 80, r = 880, b = 180))
        val f = ScreenMatcher.findSearchBox(withField)
        assertTrue(f is SearchBox.Field && f.node.i == 10)
    }

    @Test fun compactIsSmall() {
        val c = snap.compact()
        assertTrue(c.contains("1 btn \"Search\""))
        assertTrue(c.lines().size <= 41)
        assertFalse(c.contains("RecyclerView"))
    }

    @Test fun safety() {
        assertTrue(Safety.isRisky("Send"))
        assertTrue(Safety.isRisky("Pay ₹250"))
        assertTrue(Safety.isRisky("Place order"))
        assertFalse(Safety.isRisky("Subscriptions"))
        assertFalse(Safety.allowed("Send", "in WhatsApp open the chat with mom"))
        assertTrue(Safety.allowed("Send", "send hi to mom on whatsapp"))
        assertFalse(Safety.allowed("Buy now", "search headphones on amazon and open the first result"))
        assertTrue(Safety.allowed("Buy now", "buy the first headphones on amazon"))
        assertFalse(Safety.allowed("Confirm", "play lofi on youtube"))
        assertFalse(Safety.allowed("Pay", "यूट्यूब पे गाना चलाओ")) // "पे" here means "on"
        assertTrue(Safety.allowed("Subscriptions", "anything"))
    }

    /** FR-14: more than one comparable match is ambiguous: hand off, don't guess. */
    @Test fun ambiguous() {
        val chats = ScreenSnapshot("com.whatsapp", 1080, 2400, listOf(
            UiNode(0, text = "Mom: are you coming?", l = 0, t = 300, r = 800, b = 360),
            UiNode(1, desc = "Reply", clickable = true, l = 900, t = 300, r = 1060, b = 380),
            UiNode(2, text = "Papa: call me", l = 0, t = 500, r = 800, b = 560),
            UiNode(3, desc = "Reply", clickable = true, l = 900, t = 500, r = 1060, b = 580),
            UiNode(4, text = "Archive", clickable = true, l = 0, t = 2250, r = 300, b = 2400),
        ))
        assertEquals(2, ScreenMatcher.findAll(chats, "reply").size)
        assertEquals(1, ScreenMatcher.findAll(chats, "archive").size)
        assertEquals(0, ScreenMatcher.findAll(chats, "settings").size)
        // A label inside its own clickable row counts once; ordinals pick exactly one item.
        assertEquals(1, ScreenMatcher.findAll(snap, "Subscriptions").size)
        assertEquals(1, ScreenMatcher.findAll(snap, "first video").size)
        // A much better match is not ambiguous with a weak one.
        assertEquals(listOf(9), ScreenMatcher.findAll(snap, "Subscribe").map { it.i })
    }
}
