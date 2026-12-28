/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** FR-36: the up-front plan is parsed robustly; anything unusable means "no plan" (never a crash). */
class PlanParserTest {
    @Test fun numberedLines() = assertEquals(
        listOf("Open the search box", "Type lofi and search", "Tap the first video"),
        PlanParser.parse("1. Open the search box\n2) Type lofi and search\n3: Tap the first video"),
    )

    @Test fun bulletsAndChatter() = assertEquals(
        listOf("Open settings", "Tap Network"),
        PlanParser.parse("Sure! Here's the plan:\n- Open settings\n* Tap Network\nHope this helps."),
    )

    @Test fun jsonArray() = assertEquals(
        listOf("Open search", "Type lofi"),
        PlanParser.parse("```json\n[\"Open search\", \"Type lofi\"]\n```"),
    )

    @Test fun jsonObjectWithSteps() = assertEquals(
        listOf("a step", "b step"),
        PlanParser.parse("{\"steps\": [\"a step\", \"b step\"]}"),
    )

    @Test fun capsAtFiveAndDedupes() {
        val p = PlanParser.parse((1..9).joinToString("\n") { "$it. step ${if (it == 2) 1 else it}" })
        assertEquals(5, p.size)
        assertEquals(p.distinct(), p)
    }

    @Test fun trimsLongSteps() {
        val p = PlanParser.parse("1. " + "very ".repeat(40) + "long")
        assertTrue(p.single().length <= PlanParser.MAX_STEP_CHARS + 1)
    }

    @Test fun junkMeansNoPlan() {
        for (junk in listOf(null, "", "   ", "I can't help with that.", "TAP 3", "{\"op\":", "1.\n2.\n3.", "```\n```", "\u0000\u0001")) {
            assertEquals("junk: $junk", emptyList<String>(), PlanParser.parse(junk))
        }
    }

    @Test fun agentOpsAreNotSubgoals() =
        assertEquals(listOf("Find the search icon"), PlanParser.parse("1. Find the search icon\n2. TAP 4\nDONE"))

    @Test fun oneLineReplan() {
        assertEquals("Scroll down to find Wi-Fi", PlanParser.line("Sure.\n1. Scroll down to find Wi-Fi\n"))
        assertNull(PlanParser.line("  \n"))
        assertNull(PlanParser.line("BACK"))
    }
}
