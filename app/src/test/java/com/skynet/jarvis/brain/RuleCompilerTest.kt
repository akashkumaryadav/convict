/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleCompilerTest {
    @Test fun parsesPrimedMinimalOutput() {
        val r = RuleCompiler.parse("{\"actions\":[{\"type\":\"open_app\",\"name\":\"YouTube\"}]}")!!
        assertEquals(Trigger.Now, r.trigger)
        assertEquals(Action.OpenApp("YouTube"), r.actions.single())
        assertTrue(r.once)
    }

    @Test fun ignoresTrailingChatter() {
        val r = RuleCompiler.parse("{\"actions\":[{\"type\":\"call\",\"contact\":\"papa\"}]}\nDone! {oops}")!!
        assertEquals(Action.Call("papa"), r.actions.single())
    }

    @Test fun messageXFixedToSendNow() {
        val misread = RuleCompiler.parse(
            "{\"description\":\"When Vishwa messages\",\"trigger\":{\"type\":\"message\",\"app\":\"any\",\"from\":\"vishwa\"},\"actions\":[{\"type\":\"reply\",\"text\":\"high\"}]}"
        )!!
        val fixed = RuleCompiler.fixTrigger("message Vishwa high", misread)
        assertEquals(Trigger.Now, fixed.trigger)
        assertEquals(Action.SendMessage(listOf("vishwa"), "high"), fixed.actions.single())
        assertEquals("", fixed.description)
    }

    @Test fun realConditionalKept() {
        val r = RuleCompiler.parse(
            "{\"trigger\":{\"type\":\"message\",\"app\":\"any\",\"from\":\"boss\"},\"actions\":[{\"type\":\"speak\",\"text\":\"Boss\"}]}"
        )!!
        assertEquals(r, RuleCompiler.fixTrigger("boss ka message aaye to bata dena", r))
        assertEquals(r, RuleCompiler.fixTrigger("when boss messages tell me", r))
    }
}
