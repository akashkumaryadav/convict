/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import com.skynet.jarvis.rules.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PhrasingTest {
    private fun phrasing(mode: Confirmations = Confirmations.SHORT, address: String = "", seed: Int = 7) =
        Phrasing(Random(seed), { mode }, { address })

    private fun devanagari(s: String) = s.any { it in '\u0900'..'\u097F' }

    @Test fun neverRepeatsThePhraseTwiceInARow() {
        val p = phrasing()
        for (lang in listOf("en", "hi")) {
            val said = List(200) { p.done(lang) }
            said.zipWithNext().forEach { (a, b) -> assertNotEquals("repeated \"$a\"", a, b) }
            val opens = List(100) { p.opening(lang, "YouTube") }
            opens.zipWithNext().forEach { (a, b) -> assertNotEquals(a, b) }
        }
    }

    @Test fun variesItsWording() {
        val p = phrasing()
        assertTrue(List(60) { p.done("en") }.toSet().size >= 3)
        assertTrue(List(60) { p.opening("en", "YouTube") }.toSet().size >= 3)
        assertTrue(List(60) { p.done("hi") }.toSet().size >= 3)
    }

    @Test fun differentKeysDoNotBlockEachOther() {
        val p = Phrasing(Random(1))
        assertEquals("x", p.pick("a", listOf("x")))
        assertEquals("x", p.pick("a", listOf("x"))) // a single option may repeat
        assertEquals("x", p.pick("b", listOf("x")))
    }

    @Test fun picksTheLanguage() {
        val p = phrasing()
        repeat(20) {
            assertFalse(devanagari(p.done("en")))
            assertTrue(devanagari(p.done("hi")))
            assertTrue(p.opening("en", "YouTube").contains("YouTube"))
            assertTrue(devanagari(p.opening("hi", "YouTube")))
            assertTrue(devanagari(p.calling("hi", "Papa")))
            assertFalse(devanagari(p.notUnderstood("en")))
            assertTrue(devanagari(p.notUnderstood("hi")))
            assertTrue(devanagari(p.cancelled("hi")))
        }
    }

    @Test fun shortOrGarbledQueryIsSaidPlainly() {
        val p = phrasing()
        assertEquals("Searching for m.", p.searching("en", "m"))
        assertEquals("Searching for m on YouTube.", p.searching("en", "m", "YouTube"))
        repeat(10) {
            val s = p.searching("en", "mkbhd", "YouTube")
            assertTrue(s, s.contains("mkbhd") && s.contains("YouTube"))
            assertFalse(s, s.startsWith("Searching mkbhd"))
        }
    }

    @Test fun quickActionsFollowTheConfirmationSetting() {
        val scroll = listOf(Action.Scroll("down"))
        val vol = listOf(Action.Volume(2))
        assertEquals("", phrasing(Confirmations.NEEDED).ack(scroll, "en"))
        assertEquals("", phrasing(Confirmations.NEEDED).ack(vol, "hi"))

        val short = phrasing(Confirmations.SHORT)
        repeat(20) {
            val s = short.ack(scroll, "en")
            assertTrue(s, s.split(' ').size <= 2 && s.isNotBlank())
        }
        val always = phrasing(Confirmations.ALWAYS)
        repeat(10) { assertTrue(always.ack(scroll, "en").contains("scrolled down", ignoreCase = true)) }
        repeat(10) { assertTrue(devanagari(always.ack(vol, "hi"))) }
    }

    @Test fun nonQuickActionsAlwaysGetAnAnswer() {
        val p = phrasing(Confirmations.NEEDED)
        val s = p.ack(listOf(Action.Remember("boss", "Ravi")), "en")
        assertTrue(s.isNotBlank())
        // a chain that mixes a quick and a non-quick step is not "quick"
        assertTrue(p.ack(listOf(Action.Scroll("down"), Action.Notify("x")), "en").isNotBlank())
        assertTrue(Phrasing.isQuick(Action.SystemCmd("back")))
        assertTrue(Phrasing.isQuick(Action.SystemCmd("volume_pct_50")))
        assertFalse(Phrasing.isQuick(Action.SystemCmd("screenshot")))
        assertFalse(Phrasing.isQuick(Action.OpenApp("YouTube")))
    }

    @Test fun preferredAddressIsOccasionalAndNeverTwiceInARow() {
        val p = Phrasing(Random(3), { Confirmations.SHORT }, { "Akash" }, addressChance = 0.5)
        val said = List(200) { p.done("en") }
        val addressed = said.map { it.contains("Akash") }
        assertTrue(addressed.any { it })
        assertTrue(addressed.count { it } < 120)
        addressed.zipWithNext().forEach { (a, b) -> assertFalse(a && b) }
        said.filter { it.contains("Akash") }.forEach { assertTrue(it, it.endsWith(", Akash.")) }
        // no address set → never
        val none = phrasing(address = "")
        repeat(50) { assertFalse(none.done("en").contains(",  ")) }
    }

    @Test fun addressKeepsHindiPunctuation() {
        val p = Phrasing(Random(0), { Confirmations.SHORT }, { "Akash" }, addressChance = 1.0)
        assertEquals("हो गया, Akash।", p.addressed("हो गया।"))
        assertEquals("Done.", p.addressed("Done.")) // never twice in a row
        assertEquals("Done, Akash.", p.addressed("Done."))
        assertEquals("All set, Akash!", Phrasing(Random(0), address = { "Akash" }, addressChance = 1.0).addressed("All set!"))
    }

    @Test fun confirmationQuestionKeepsTheDescription() {
        val p = phrasing()
        repeat(10) {
            val q = p.confirm("en", "Send hi to Papa")
            assertTrue(q.startsWith("Send hi to Papa. ") && q.endsWith("?"))
        }
    }

    @Test fun confirmationsParseSafely() {
        assertEquals(Confirmations.SHORT, Confirmations.of(null))
        assertEquals(Confirmations.SHORT, Confirmations.of("bogus"))
        assertEquals(Confirmations.NEEDED, Confirmations.of("NEEDED"))
    }
}
