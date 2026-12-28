/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import com.skynet.jarvis.os.ScreenSnapshot
import com.skynet.jarvis.os.UiNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Replay finds a recorded element again on a live screen: id and label first, position only to break ties. */
class ElementLocatorTest {
    private fun row(i: Int, title: String) = UiNode(i, text = title, viewId = "title", cls = "TextView", l = 0, t = 300 + i * 300, r = 1000, b = 560 + i * 300, clickable = true)
    private val icon = UiNode(0, desc = "Search", viewId = "menu_item_1", cls = "ImageButton", l = 800, t = 50, r = 900, b = 150, clickable = true)
    private val field = UiNode(10, hint = "Search YouTube", viewId = "search_edit_text", cls = "EditText", editable = true, l = 0, t = 50, r = 800, b = 150)
    private val snap = ScreenSnapshot("yt", 1000, 2000, listOf(icon, field, row(1, "Lofi radio"), row(2, "Lofi beats"), row(3, "Jazz")))

    @Test fun byIdAndLabel() {
        assertEquals(0, ElementLocator.find(snap, ElementRef(role = "ImageButton", label = "Search", viewId = "menu_item_1"))?.i)
        assertEquals("label only, any case and script", 2, ElementLocator.find(snap, ElementRef(label = "lofi beats"))?.i)
        assertEquals("by hint", 10, ElementLocator.find(snap, ElementRef(role = "EditText", hint = "Search YouTube"))?.i)
    }

    @Test fun rowsThatShareAnIdAreToldApartByPosition() {
        val first = ElementRef(role = "TextView", viewId = "title", x = 0.5f, y = 0.365f)
        assertEquals(1, ElementLocator.find(snap, first)?.i)
        val second = ElementRef(role = "TextView", viewId = "title", x = 0.5f, y = 0.515f)
        assertEquals(2, ElementLocator.find(snap, second)?.i)
    }

    @Test fun aChangedIdWithTheSameLabelStillMatches() {
        assertEquals(0, ElementLocator.find(snap, ElementRef(role = "ImageButton", label = "Search", viewId = "search_button_v2"))?.i)
    }

    @Test fun nothingLikeItMeansNoMatch() {
        assertNull(ElementLocator.find(snap, ElementRef(label = "Subscriptions")))
        assertNull(ElementLocator.find(snap, ElementRef(viewId = "fab")))
        assertNull("ambiguous and no position to decide", ElementLocator.find(snap, ElementRef(viewId = "title")))
    }

    @Test fun aSlotInTheLabelIsFilledFirst() {
        assertEquals(2, ElementLocator.find(snap, ElementRef(label = "{q}"), mapOf("q" to "Lofi beats"))?.i)
    }
}
