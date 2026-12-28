/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import com.skynet.jarvis.os.AgentStepRecord
import com.skynet.jarvis.os.UiNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The navigator's verified steps (WS3) become skill steps (WS4) with element identity, not coordinates. */
class AgentBridgeTest {
    private val search = UiNode(3, text = "Search", viewId = "search_button", clickable = true, l = 900, t = 100, r = 1000, b = 200)
    private val box = UiNode(4, hint = "Search YouTube", viewId = "search_edit_text", editable = true, l = 0, t = 100, r = 900, b = 200)

    @Test fun mapsEveryOpAndDropsWaits() {
        val steps = SkillSteps.fromAgent(listOf(
            AgentStepRecord("OPEN", label = "YouTube", pkg = "yt"),
            AgentStepRecord("TAP", pkg = "yt", node = search, screenW = 1080, screenH = 2400),
            AgentStepRecord("TYPE_SUBMIT", text = "lofi", textSlot = true, pkg = "yt", node = box, screenW = 1080, screenH = 2400),
            AgentStepRecord("WAIT", pkg = "yt"),
            AgentStepRecord("SCROLL", text = "down", pkg = "yt"),
            AgentStepRecord("BACK", pkg = "yt"),
        ))
        assertEquals(5, steps.size)
        assertEquals(SkillOp.Open("YouTube", ""), steps[0].op)
        assertEquals(SkillOp.Tap, steps[1].op)
        assertEquals("search_button", steps[1].target?.viewId)
        assertEquals(SkillOp.Type(literal = "lofi", submit = true), steps[2].op)
        assertEquals("search_edit_text", steps[2].target?.viewId)
        assertEquals(SkillOp.Scroll("down"), steps[3].op)
        assertEquals(SkillOp.Back, steps[4].op)
    }

    @Test fun secretFieldsStayMarkedSoLearningDropsThem() {
        val pin = UiNode(5, hint = "Enter UPI PIN", editable = true, secret = true)
        val step = SkillSteps.fromAgent(listOf(AgentStepRecord("TYPE", text = "1234", pkg = "x", node = pin, screenW = 1080, screenH = 2400))).single()
        assertTrue(step.target?.secret == true)
    }
}
