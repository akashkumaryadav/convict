/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GrammarTest {
    @Test fun doNotDisturb() {
        for (u in listOf("turn on do not disturb", "do not disturb on", "DND on", "dnd chalu karo", "enable DND",
            "do not disturb", "डीएनडी चालू करो", "डू नॉट डिस्टर्ब ऑन")) {
            assertEquals(u, Cmd.System("dnd_on"), Grammar.parseDevice(u))
        }
        for (u in listOf("turn off do not disturb", "DND off", "dnd band karo", "disable dnd", "डीएनडी बंद करो")) {
            assertEquals(u, Cmd.System("dnd_off"), Grammar.parseDevice(u))
        }
    }

    @Test fun compoundGoalSteps() {
        assertEquals(
            listOf(Cmd.Search("lofi", "YouTube"), Cmd.Tap("the first video")),
            Grammar.parseGoal("in YouTube search lofi and play the first video"),
        )
        assertEquals(
            listOf(Cmd.Open("YouTube Music"), Cmd.Tap("library")),
            Grammar.parseGoal("in YouTube Music tap library"),
        )
        assertEquals(
            listOf(Cmd.Search("lofi", "youtube"), Cmd.Tap("pehla video")),
            Grammar.parseGoal("youtube pe lofi search karo phir pehla video dabao"),
        )
        assertEquals(
            listOf(Cmd.Open("whatsapp"), Cmd.Tap("mom"), Cmd.Type("hello", false)),
            Grammar.parseGoal("open whatsapp, tap mom and type hello"),
        )
    }

    @Test fun playVariants() {
        assertEquals(listOf(Cmd.Play("lofi", "spotify")), Grammar.parseGoal("play lofi on spotify"))
        assertEquals(listOf(Cmd.Play("", "spotify")), Grammar.parseGoal("spotify pe gaana chalao"))
        assertEquals(listOf(Cmd.Play("arijit ke gaane", null)), Grammar.parseGoal("arijit ke gaane chalao"))
    }

    @Test fun outboundIsLeftToTheMessageParsersOrLlm() {
        assertNull(Grammar.parse("send hi to mom"))
        assertNull(Grammar.parseGoal("open whatsapp and message mom hi"))
    }

    @Test fun notUnderstood() = assertNull(Grammar.parseGoal("what's the weather like"))
}
