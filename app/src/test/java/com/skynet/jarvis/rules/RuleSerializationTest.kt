/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.rules

import com.skynet.jarvis.suggest.LogEntry
import com.skynet.jarvis.suggest.Suggestion
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rules saved by older versions must still load; new fields must round-trip. */
class RuleSerializationTest {
    @Test fun oldRuleJsonStillLoads() {
        // Shape written by v0.5 (no "enabled", no phrase trigger).
        val old = """{"id":"r1","description":"","trigger":{"type":"time","hour":7,"minute":0,"repeat":"daily"},""" +
            """"actions":[{"type":"send","to":["rahul"],"text":"Good morning","vary":true}],"once":false,"validFor":null,"expiresAt":null}"""
        val r = RuleJson.decodeFromString<Rule>(old)
        assertEquals("r1", r.id)
        assertTrue(r.enabled)
        assertEquals(Trigger.Time(7, 0, "daily"), r.trigger)
    }

    @Test fun nowRuleWithoutTriggerLoads() {
        val r = RuleJson.decodeFromString<Rule>("""{"actions":[{"type":"open_app","name":"YouTube"}]}""")
        assertEquals(Trigger.Now, r.trigger)
        assertTrue(r.enabled)
    }

    @Test fun phraseRuleRoundTrips() {
        val r = Rule(
            id = "m", trigger = Trigger.Phrase(listOf("movie night", "मूवी नाइट")),
            actions = listOf(Action.OpenApp("YouTube"), Action.SystemCmd("volume_level_8"), Action.SystemCmd("dnd_on")),
            once = false, enabled = false,
        )
        val json = RuleJson.encodeToString(Rule.serializer(), r)
        assertTrue(json, json.contains("\"type\":\"phrase\""))
        assertEquals(r, RuleJson.decodeFromString<Rule>(json))
    }

    @Test fun llmPhraseOutputParses() {
        val r = RuleJson.decodeFromString<Rule>(
            """{"trigger":{"type":"phrase","phrases":["good night"]},"actions":[{"type":"system","command":"dnd_on"}],"once":false}""",
        )
        assertEquals(Trigger.Phrase(listOf("good night")), r.trigger)
        assertEquals("When I say \"good night\", turn on Do Not Disturb", Describe.rule(r))
    }

    @Test fun suggestionAndLogRoundTrip() {
        val s = Suggestion(
            id = "cal:1:2", title = "Turn on Do Not Disturb until 11:30?", detail = "Because …",
            actions = listOf(Action.SystemCmd("dnd_on")), routine = Trigger.Time(9, 0, "weekdays"),
            followUp = Rule(trigger = Trigger.Time(11, 30), actions = listOf(Action.SystemCmd("dnd_off"))),
            timeSensitive = true, expiresAt = 5,
        )
        val ser = ListSerializer(Suggestion.serializer())
        assertEquals(listOf(s), RuleJson.decodeFromString(ser, RuleJson.encodeToString(ser, listOf(s))))
        val e = LogEntry(1, "k", actions = listOf(Action.OpenApp("YouTube")))
        assertEquals(e, RuleJson.decodeFromString(LogEntry.serializer(), RuleJson.encodeToString(LogEntry.serializer(), e)))
    }
}
