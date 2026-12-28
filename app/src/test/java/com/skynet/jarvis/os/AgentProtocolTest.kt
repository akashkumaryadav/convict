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
        assertEquals(AgentOp.Tap(3, null), AgentProtocol.parse("Think: the search icon\nTAP [3]"))
        assertEquals(AgentOp.Next, AgentProtocol.parse("NEXT"))
        assertEquals(AgentOp.Tap(2, null), AgentProtocol.parse("Next, tap the search\nTAP 2")) // "Next," is chatter
    }

    @Test fun earlyStopOnceAnActionLineIsComplete() {
        assertTrue(!AgentProtocol.complete("Think: look for search"))
        assertTrue(!AgentProtocol.complete("Think: x\nTAP 3"))   // line may still grow ("TAP 31")
        assertTrue(AgentProtocol.complete("Think: x\nTAP 3\n"))
        assertTrue(AgentProtocol.complete("x".repeat(AgentProtocol.MAX_REPLY_CHARS + 1)))
        assertEquals("look for search", AgentProtocol.thought("Think: look for search\nTAP 3"))
    }

    @Test fun promptIsCompact() {
        // v0.9 (FR-37): elements are Set-of-Mark numbered from 1 (was the raw node index "0 btn …").
        val snap = ScreenSnapshot("com.x", 1080, 2400, listOf(UiNode(0, text = "Home", clickable = true, l = 0, t = 100, r = 300, b = 200)))
        val p = AgentProtocol.prompt("open home", emptyList(), snap)
        assertTrue(p, p.contains("[1] \"Home\""))
        assertTrue(p.length < 1200)
    }
}
