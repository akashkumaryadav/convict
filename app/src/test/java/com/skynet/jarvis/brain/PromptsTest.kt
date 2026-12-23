/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptsTest {
    private fun picked(u: String) = Prompts.selectExamples(u).map { it.user }

    @Test fun picksThree() = assertEquals(3, Prompts.selectExamples("open youtube").size)

    @Test fun openAppPicksOpenExample() = assertTrue(picked("open instagram").contains("open youtube"))

    @Test fun messageXPicksSendExamples() {
        val p = picked("message Vishwa high")
        assertEquals("message vishwa hi", p.first())
        // A run-now command must not be taught with a "when X messages" example.
        p.forEach { assertFalse(it, Prompts.conditionalCue.containsMatchIn(it)) }
    }

    @Test fun conditionalPrefersConditionalExamples() {
        val p = Prompts.selectExamples("if rahul messages reply I'm driving")
        assertTrue(p.first().user.startsWith("if mom messages"))
    }

    @Test fun hinglishCallEnded() =
        assertTrue(picked("mummy ko call karna jab call khatam ho").contains("papa ko call karna jab meri call khatam ho"))

    @Test fun staticPartIsCacheable() {
        // No clock / user data in the cached prefix.
        assertFalse(Prompts.COMPILE_STATIC.contains("Now:"))
        assertTrue(Prompts.COMPILE_STATIC.contains("\"type\":\"send\""))
        assertTrue(Prompts.ACTION_SCHEMA.all { it.startsWith("{\"type\":\"") })
    }

    @Test fun promptIsShort() {
        val full = Prompts.compile("open youtube", "mom, papa", "(none)")
        // ~4 chars/token: keep the whole prompt well under ~650 tokens for fast prefill.
        assertTrue("prompt is ${full.length} chars", full.length < 2600)
        assertTrue(full.endsWith("User: open youtube"))
    }

    @Test fun examplesAreValidRules() {
        Prompts.EXAMPLES.forEach { ex -> assertTrue(ex.user, RuleCompiler.parse(ex.json) != null) }
    }
}
