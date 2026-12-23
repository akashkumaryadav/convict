/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JsonExtractTest {
    @Test fun incompleteIsNull() {
        assertNull(JsonExtract.firstCompleteObject("{\"actions\":[{\"type\":\"call\""))
        assertNull(JsonExtract.firstCompleteObject("no json yet"))
    }

    @Test fun stopsAtFirstCompleteObject() {
        val s = "{\"actions\":[{\"type\":\"call\",\"contact\":\"papa\"}]}\nSure! Here is {another}"
        assertEquals("{\"actions\":[{\"type\":\"call\",\"contact\":\"papa\"}]}", JsonExtract.firstCompleteObject(s))
    }

    @Test fun bracesInsideStringsIgnored() {
        val s = "{\"text\":\"use } and { and \\\" quote\"}"
        assertEquals(s, JsonExtract.firstCompleteObject("```json\n$s\n```"))
    }

    @Test fun streamingGrowth() {
        val full = "{\"trigger\":{\"type\":\"call_ended\"},\"actions\":[{\"type\":\"call\",\"contact\":\"papa\"}]}"
        for (i in 1 until full.length) assertNull(full.substring(0, i), JsonExtract.firstCompleteObject(full.substring(0, i)))
        assertEquals(full, JsonExtract.firstCompleteObject(full + " extra"))
    }

    @Test fun bestEffortFallsBack() {
        assertEquals("{\"a\":1}", JsonExtract.bestEffort("x {\"a\":1} y"))
        assertNull(JsonExtract.bestEffort("nothing"))
    }
}
