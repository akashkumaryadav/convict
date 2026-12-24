/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.rules

import com.skynet.jarvis.brain.FastParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import com.skynet.jarvis.exec.Risk
import org.junit.Test

class RoutinePhrasesTest {
    private fun routine(s: String): Rule {
        val r = FastParser.parse(s)
        assertNotNull("not parsed: $s", r)
        assertTrue("not a phrase trigger: $s → ${r!!.trigger}", r.trigger is Trigger.Phrase)
        return r
    }
    private fun phrases(r: Rule) = (r.trigger as Trigger.Phrase).phrases

    // ── creation ──

    @Test fun englishWithCommas() {
        val r = routine("When I say movie night, open YouTube, set volume to 8 and turn on do not disturb")
        assertEquals(listOf("movie night"), phrases(r))
        assertEquals(
            listOf(Action.OpenApp("YouTube"), Action.SystemCmd("volume_level_8"), Action.SystemCmd("dnd_on")),
            r.actions,
        )
        assertFalse(r.once)
    }

    @Test fun englishWithThenAndQuotes() {
        assertEquals(listOf("good night"), phrases(routine("whenever I say \"good night\" turn on dnd and lock the phone")))
        val r = routine("if I say work mode then open slack")
        assertEquals(listOf("work mode"), phrases(r))
        assertEquals(listOf(Action.OpenApp("slack")), r.actions)
    }

    @Test fun englishWithoutSeparator() {
        val r = routine("when I say movie night open YouTube and set volume to 8")
        assertEquals(listOf("movie night"), phrases(r))
        assertEquals(listOf(Action.OpenApp("YouTube"), Action.SystemCmd("volume_level_8")), r.actions)
    }

    @Test fun phraseContainingTo() {
        val r = routine("when I say time to sleep, turn on do not disturb")
        assertEquals(listOf("time to sleep"), phrases(r))
        assertEquals(listOf(Action.SystemCmd("dnd_on")), r.actions)
    }

    @Test fun severalPhrases() =
        assertEquals(listOf("movie night", "film time"), phrases(routine("when I say movie night or film time, open netflix")))

    @Test fun hinglish() {
        val r = routine("jab main bolu movie night to YouTube kholo aur volume 8 karo")
        assertEquals(listOf("movie night"), phrases(r))
        assertEquals(listOf(Action.OpenApp("YouTube"), Action.SystemCmd("volume_level_8")), r.actions)
    }

    @Test fun hinglishDnd() {
        val r = routine("jab bhi main bolu good night toh dnd chalu karo aur phone lock karo")
        assertEquals(listOf("good night"), phrases(r))
        assertEquals(listOf(Action.SystemCmd("dnd_on"), Action.SystemCmd("lock")), r.actions)
    }

    @Test fun hindi() {
        val r = routine("जब मैं बोलूँ मूवी नाइट तो यूट्यूब खोलो और आवाज़ 8 करो")
        assertEquals(listOf("मूवी नाइट"), phrases(r))
        assertEquals(Action.OpenApp("यूट्यूब"), r.actions.first())
        assertEquals(Action.SystemCmd("volume_level_8"), r.actions[1])
    }

    @Test fun unknownStepsGoToLlm() =
        assertNull(FastParser.parse("when I say movie night, make the room cozy and dim the smart bulbs"))

    @Test fun ordinaryConditionalsUnchanged() {
        assertNull(FastParser.parse("when mom messages reply I'm busy"))
        assertNull(FastParser.parse("jab meri call khatam ho to papa ko call karna"))
    }

    // ── matching ──

    private val movie = Rule(trigger = Trigger.Phrase(listOf("movie night")), actions = listOf(Action.OpenApp("YouTube")), once = false)
    private val night = Rule(trigger = Trigger.Phrase(listOf("good night")), actions = listOf(Action.SystemCmd("dnd_on")), once = false)
    private val lightsOff = Rule(trigger = Trigger.Phrase(listOf("lights off")), actions = listOf(Action.SystemCmd("flashlight_off")), once = false)
    private val all = listOf(movie, night, lightsOff)

    @Test fun exactAndWrapped() {
        for (u in listOf("movie night", "Movie night!", "start movie night", "movie night mode", "let's do movie night",
            "movie night shuru karo", "it's movie night", "movie night please")) {
            assertEquals(u, movie, RoutinePhrases.best(u, all))
        }
    }

    @Test fun transliterated() {
        assertEquals(movie, RoutinePhrases.best("मूवी नाइट", all))
        assertEquals(movie, RoutinePhrases.best("मूवी नाइट शुरू करो", all))
        assertEquals(night, RoutinePhrases.best("गुड नाइट", all))
        assertEquals(night, RoutinePhrases.best("goodnight", all))
    }

    @Test fun noFalsePositives() {
        for (u in listOf("open YouTube", "play a movie on netflix", "movie", "night", "set volume to 8", "call papa",
            "good morning", "lights on", "turn on the lights", "what's on tonight", "movie night trailer on youtube",
            "when I say movie night, open YouTube")) {
            assertNull(u, RoutinePhrases.best(u, all))
        }
    }

    @Test fun disabledRoutineNeverMatches() =
        assertNull(RoutinePhrases.best("movie night", listOf(movie.copy(enabled = false))))

    @Test fun scores() {
        assertEquals(100, RoutinePhrases.score("movie night", "movie night"))
        assertTrue(RoutinePhrases.score("मूवी नाइट", "movie night") > 0)
        assertEquals(0, RoutinePhrases.score("lights on", "lights off"))
    }

    @Test fun sensitiveStepsNeedConfirmation() {
        assertFalse(Risk.needsReview(listOf(Action.OpenApp("YouTube"), Action.SystemCmd("dnd_on"))))
        assertTrue(Risk.needsReview(listOf(Action.OpenApp("YouTube"), Action.Call("mom"))))
        assertTrue(Risk.needsReview(listOf(Action.SendMessage(listOf("mom"), "home"))))
    }
}
