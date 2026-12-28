/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SkillMatcherTest {
    private val yt = "com.google.android.youtube"

    private fun skill(pattern: String, app: String = "YouTube", pkg: String = yt, id: String = pattern, streak: Int = 0) = Skill(
        id = id, pkg = pkg, app = app, name = pattern, goalPattern = pattern,
        slots = Regex("\\{(\\w+)\\}").findAll(pattern).map { it.groupValues[1] }.toList(),
        steps = listOf(SkillStep(SkillOp.Open(app, pkg)), SkillStep(SkillOp.Type(slot = "q", submit = true))),
        failStreak = streak,
    )

    private val search = skill("search {q} on youtube")
    private fun bind(goal: String, pattern: String = "search {q} on youtube") = SkillMatcher.bind(pattern, goal)

    @Test fun slotIsFilledFromTheGoal() {
        assertEquals(mapOf("q" to "lofi"), bind("search lofi on youtube"))
        assertEquals(mapOf("q" to "lofi hip hop"), bind("Search lofi hip hop on YouTube"))
        assertEquals("edge stopwords are not part of the value", mapOf("q" to "dark knight trailer"), bind("search the dark knight trailer on youtube"))
        assertEquals("polite words go", mapOf("q" to "lofi"), bind("please search lofi on youtube"))
    }

    @Test fun hinglishAndHindiMatchTheSameSkill() {
        assertEquals(mapOf("q" to "lofi"), bind("youtube pe lofi search karo"))
        assertEquals(mapOf("q" to "lofi"), bind("youtube par lofi dhundo"))
        assertEquals(mapOf("q" to "lofi songs"), bind("youtube mein lofi songs khojo"))
        assertEquals(mapOf("q" to "lofi"), bind("यूट्यूब पर lofi खोजो"))
        assertEquals("a Devanagari value keeps its own script", mapOf("q" to "लोफ़ी गाने"), bind("यूट्यूब पर लोफ़ी गाने सर्च करो"))
    }

    @Test fun noSlotSkillsMatchInAnyWordOrder() {
        val p = "open watch later on youtube"
        assertEquals(emptyMap<String, String>(), bind("open watch later on youtube", p))
        assertEquals(emptyMap<String, String>(), bind("youtube mein watch later kholo", p))
        assertNull("extra words are not ignored", bind("open watch later on youtube and play the first one", p))
    }

    @Test fun noFalseMatches() {
        assertNull("another app", bind("search lofi on spotify"))
        assertNull("another verb", bind("play lofi on youtube"))
        assertNull("no value for the slot", bind("search on youtube"))
        assertNull("missing words", bind("open youtube"))
        assertNull(bind(""))
        assertNull("a slot never swallows another command", bind("search lofi on youtube and call papa"))
    }

    @Test fun aSlotValueMayRepeatALiteralWord() {
        assertEquals(mapOf("q" to "youtube tutorials"), bind("search youtube tutorials on youtube"))
    }

    @Test fun twoSlotsBindInOrder() {
        val p = "send {msg} to {who} on whatsapp"
        assertEquals(mapOf("msg" to "good morning", "who" to "papa"), bind("send good morning to papa on whatsapp", p))
        assertNull(bind("send to papa on whatsapp", p))
    }

    @Test fun matchPicksTheSkillAndItsValues() {
        val m = SkillMatcher.match("search lofi on youtube", pkg = null, skills = listOf(skill("open watch later on youtube"), search))
        assertNotNull(m)
        assertEquals(search.id, m!!.skill.id)
        assertEquals(mapOf("q" to "lofi"), m.values)
    }

    @Test fun aSkillThatDoesNotNameItsAppOnlyMatchesInThatApp() {
        val orders = skill("show my orders", app = "Amazon", pkg = "in.amazon")
        assertNull(SkillMatcher.match("show my orders", pkg = "com.whatsapp", skills = listOf(orders)))
        assertNull(SkillMatcher.match("show my orders", pkg = null, skills = listOf(orders)))
        assertEquals(orders.id, SkillMatcher.match("show my orders", pkg = "in.amazon", skills = listOf(orders))?.skill?.id)
        // Naming the app in the pattern makes it work from anywhere.
        assertNotNull(SkillMatcher.match("search lofi on youtube", pkg = "com.whatsapp", skills = listOf(search)))
    }

    @Test fun theMostSpecificSkillWins() {
        val general = skill("search {q} on youtube", id = "general")
        val specific = skill("search {q} on youtube music", app = "YouTube Music", pkg = "com.google.android.apps.youtube.music", id = "music")
        assertEquals("music", SkillMatcher.match("search lofi on youtube music", null, listOf(general, specific))?.skill?.id)
        assertEquals("general", SkillMatcher.match("search lofi on youtube", null, listOf(general, specific))?.skill?.id)
    }

    @Test fun aSkillThatKeepsFailingIsBenched() {
        val failing = skill("search {q} on youtube", streak = Skill.MAX_FAIL_STREAK)
        assertNull(SkillMatcher.match("search lofi on youtube", null, listOf(failing)))
    }

    @Test fun theRenamedNameAlsoMatches() {
        val renamed = search.copy(name = "tube hunt {q}")
        assertEquals(mapOf("q" to "lofi"), SkillMatcher.match("tube hunt lofi", yt, listOf(renamed))?.values)
        assertEquals("the old pattern still works", mapOf("q" to "lofi"), SkillMatcher.match("search lofi on youtube", yt, listOf(renamed))?.values)
    }
}
