/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentProtocolTest {
    @Test fun parsesOps() {
        assertEquals(AgentOp.Tap(4, null), AgentProtocol.parse("TAP 4"))
        assertEquals(AgentOp.Tap(4, null), AgentProtocol.parse("Sure!\nTAP #4"))
        assertEquals(AgentOp.Tap(null, "Subscriptions"), AgentProtocol.parse("tap \"Subscriptions\""))
        assertEquals(AgentOp.Type("lofi beats", true), AgentProtocol.parse("TYPE_SUBMIT lofi beats"))
        assertEquals(AgentOp.Scroll("up"), AgentProtocol.parse("SCROLL up"))
        assertEquals(AgentOp.Done, AgentProtocol.parse("`DONE`"))
        assertEquals(AgentOp.Fail("login needed"), AgentProtocol.parse("FAIL: login needed"))
        assertNull(AgentProtocol.parse("I think we should look around"))
        assertNull(AgentProtocol.parse(null))
    }

    @Test fun promptIsCompact() {
        val snap = ScreenSnapshot("com.x", 1080, 2400, listOf(UiNode(0, text = "Home", clickable = true)))
        val p = AgentProtocol.prompt("open home", emptyList(), snap)
        assertTrue(p.contains("0 btn \"Home\""))
        assertTrue(p.length < 1200)
    }
}
