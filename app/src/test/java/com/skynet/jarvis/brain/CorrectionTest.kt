/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import com.skynet.jarvis.rules.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * FR-10: "no, I meant X" / "nahi yaar X" / "नहीं, X" fixes the most relevant slot of the last command
 * and hands back the corrected rule to run again (outbound ones still get the router's confirmation).
 */
class CorrectionTest {
    /** A voice session in which [command] was just understood (the router resolves every rule it runs). */
    private fun after(command: String) = SessionContext().also { ctx -> ctx.resolve(FastParser.parse(command)!!) }

    private fun fixed(command: String, correction: String): List<Action>? = after(command).correct(correction)?.actions

    // ───────── app ─────────
    @Test fun appEnglish() {
        assertEquals(listOf(Action.OpenApp("spotify")), fixed("open youtube", "no, I meant spotify"))
        assertEquals(listOf(Action.OpenApp("spotify")), fixed("open youtube", "I said spotify"))
        assertEquals(listOf(Action.OpenApp("spotify")), fixed("open youtube", "actually spotify"))
        assertEquals(listOf(Action.OpenApp("spotify")), fixed("open youtube", "not youtube, spotify"))
        assertEquals(listOf(Action.OpenApp("spotify")), fixed("open youtube", "not youtube but spotify"))
    }

    @Test fun appHinglishAndHindi() {
        assertEquals(listOf(Action.OpenApp("spotify")), fixed("youtube kholo", "nahi, spotify"))
        assertEquals(listOf(Action.OpenApp("spotify")), fixed("youtube kholo", "nahi yaar spotify"))
        assertEquals(listOf(Action.OpenApp("spotify")), fixed("youtube kholo", "matlab spotify"))
        assertEquals(listOf(Action.OpenApp("spotify")), fixed("youtube kholo", "youtube nahi spotify"))
        assertEquals(listOf(Action.OpenApp("spotify")), fixed("open youtube", "नहीं, spotify"))
        assertEquals(listOf(Action.OpenApp("spotify")), fixed("open youtube", "मेरा मतलब spotify"))
    }

    // ───────── search query vs app ─────────
    @Test fun queryIsTheDefaultSlotOfASearch() {
        assertEquals(listOf(Action.OpenApp("youtube", "jazz")), fixed("search lofi on youtube", "no, I meant jazz"))
        assertEquals(listOf(Action.OpenApp("youtube", "jazz")), fixed("search lofi on youtube", "nahi, jazz"))
        assertEquals(listOf(Action.OpenApp("youtube", "jazz")), fixed("search lofi on youtube", "not lofi, jazz"))
    }

    @Test fun appOfASearchWhenNamedOrCued() {
        assertEquals(listOf(Action.OpenApp("spotify", "lofi")), fixed("search lofi on youtube", "not youtube, spotify"))
        assertEquals(listOf(Action.OpenApp("spotify", "lofi")), fixed("search lofi on youtube", "actually on spotify"))
        assertEquals(listOf(Action.OpenApp("spotify", "lofi")), fixed("search lofi on youtube", "nahi, spotify pe"))
    }

    // ───────── contact ─────────
    @Test fun contact() {
        assertEquals(listOf(Action.Call("rohan")), fixed("call rahul", "no, I meant rohan"))
        assertEquals(listOf(Action.Call("rohan")), fixed("call rahul", "nahi yaar rohan"))
        assertEquals(listOf(Action.Call("रोहन")), fixed("राहुल को कॉल करो", "नहीं, रोहन"))
        assertEquals(listOf(Action.Call("rohan")), fixed("rahul ko call karo", "mera matlab rohan"))
        assertEquals(listOf(Action.SendMessage(listOf("vishal"), "hi")), fixed("message vishwa hi", "no, I meant vishal"))
    }

    // ───────── message text ─────────
    @Test fun messageText() {
        assertEquals(listOf(Action.SendMessage(listOf("vishwa"), "hello there")), fixed("message vishwa hi", "actually say hello there"))
        assertEquals(listOf(Action.SendMessage(listOf("vishwa"), "hello")), fixed("message vishwa hi", "not hi, hello"))
        assertEquals(
            listOf(Action.SendMessage(listOf("vishwa"), "main 10 minute mein aa raha hoon")),
            fixed("message vishwa hi", "nahi, main 10 minute mein aa raha hoon"),
        )
    }

    // ───────── numbers: volume level, amount ─────────
    @Test fun volumeLevel() {
        assertEquals(listOf(Action.SystemCmd("volume_level_8")), fixed("set volume to 5", "no, 8"))
        assertEquals(listOf(Action.SystemCmd("volume_level_8")), fixed("set volume to 5", "nahi 8"))
        assertEquals(listOf(Action.SystemCmd("volume_level_10")), fixed("set volume to 5", "actually ten"))
        assertEquals(listOf(Action.SystemCmd("volume_pct_70")), fixed("volume 50 percent", "no, I said 70"))
        assertEquals(listOf(Action.SystemCmd("volume_level_5")), fixed("volume up", "no, I meant 5"))
        assertEquals(listOf(Action.SystemCmd("volume_level_6")), fixed("set volume to 5", "नहीं, 6"))
    }

    @Test fun amountAndPayee() {
        assertEquals(listOf(Action.Pay("sharmastore@ybl", 250.0)), fixed("pay 500 to sharmastore@ybl", "no, 250"))
        assertEquals(listOf(Action.Pay("guptastore@ybl", 500.0)), fixed("pay 500 to sharmastore@ybl", "nahi, guptastore@ybl"))
    }

    // ───────── a whole new command, and corrections of corrections ─────────
    @Test fun fullCommandReplacesTheLastOne() =
        assertEquals(listOf(Action.Call("mummy")), fixed("call papa", "actually call mummy"))

    @Test fun correctingACorrection() {
        val ctx = after("call rahul")
        val first = ctx.correct("no, I meant rohan")!!
        ctx.resolve(first)
        assertEquals(listOf(Action.Call("mohan")), ctx.correct("nahi, mohan")?.actions)
    }

    // ───────── not corrections ─────────
    @Test fun noPreviousCommandIsNotACorrection() {
        assertNull(SessionContext().correct("no, I meant spotify"))
        assertNull(SessionContext().correct("nahi yaar rohan"))
        assertNull(SessionContext().repeat("no, I meant spotify"))
    }

    @Test fun refusalsAndPlainCommandsAreNotCorrections() {
        val ctx = after("open youtube")
        for (s in listOf("no", "nahi", "no thanks", "nahi chahiye", "nahi rehne do", "नहीं", "open spotify", "not now", "actually"))
            assertNull(s, ctx.correct(s))
    }

    @Test fun theWrongWordMustBeInTheLastCommand() =
        assertNull(after("call rahul").correct("not priya, rohan"))

    // ───────── hooks ─────────
    @Test fun routerHookRunsTheCorrection() =
        assertEquals(listOf(Action.OpenApp("spotify")), after("open youtube").repeat("no, I meant spotify")?.actions)

    @Test fun correctionPhrasesAreRecognised() {
        assertNotNull(FastParser.correction("nahi yaar rohan"))
        assertNotNull(FastParser.correction("मेरा मतलब रोहन"))
        assertEquals("spotify", FastParser.correction("not youtube, spotify")?.right)
        assertEquals("youtube", FastParser.correction("not youtube, spotify")?.wrong)
        assertNull(FastParser.correction("open spotify"))
    }
}
