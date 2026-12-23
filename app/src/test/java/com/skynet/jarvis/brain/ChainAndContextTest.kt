/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChainAndContextTest {
    private fun actions(s: String) = FastParser.parse(s)?.actions
    private fun resolved(s: String, ctx: SessionContext = SessionContext()) = FastParser.parse(s)?.let(ctx::resolve)?.actions

    // ───────── chained commands ─────────

    @Test fun absoluteVolume() {
        assertEquals(listOf(Action.SystemCmd("volume_level_5")), actions("set volume to 5"))
        assertEquals(listOf(Action.SystemCmd("volume_pct_50")), actions("volume 50 percent"))
        assertEquals(listOf(Action.SystemCmd("volume_level_8")), actions("awaaz 8 pe karo"))
        assertEquals(listOf(Action.SystemCmd("volume_pct_100")), actions("max volume"))
        assertEquals(listOf(Action.SystemCmd("volume_pct_100")), actions("volume full kar do"))
        assertEquals(listOf(Action.SystemCmd("volume_level_10")), actions("set the volume to ten"))
        assertEquals(listOf(Action.SystemCmd("volume_pct_40")), actions("volume 40"))
    }

    @Test fun chainWithAbsoluteVolume() = assertEquals(
        listOf(Action.OpenApp("youtube"), Action.SystemCmd("volume_level_5")),
        actions("open youtube and then set volume to 5"),
    )

    @Test fun englishChainWithAppContext() = assertEquals(
        listOf(Action.OpenApp("YouTube", "lofi"), Action.Volume(2)),
        resolved("open YouTube and search lofi then turn the volume up"),
    )

    @Test fun hinglishTorchAndVolume() = assertEquals(
        listOf(Action.SystemCmd("flashlight_on"), Action.Volume(2)),
        actions("torch on aur volume badhao"),
    )

    @Test fun hinglishOpenThenSearch() =
        assertEquals(listOf(Action.OpenApp("YouTube", "lofi")), resolved("YouTube kholo phir lofi search karo"))

    @Test fun devanagariVolumeAndTorch() = assertEquals(
        listOf(Action.Volume(2), Action.SystemCmd("flashlight_on")),
        actions("वॉल्यूम बढ़ाओ और टॉर्च जलाओ"),
    )

    @Test fun afterThatAndUskeBaad() {
        assertEquals(listOf(Action.SystemCmd("flashlight_off"), Action.Media("pause")), actions("torch off after that pause the music"))
        assertEquals(listOf(Action.Volume(-2), Action.SystemCmd("screenshot")), actions("volume kam karo uske baad screenshot lo"))
    }

    @Test fun torchThenOpenApp() =
        assertEquals(listOf(Action.SystemCmd("flashlight_on"), Action.OpenApp("youtube")), actions("torch on aur youtube kholo"))

    @Test fun messageTextIsNeverSplit() {
        assertEquals(listOf(Action.SendMessage(listOf("mom"), "I'm coming and bring milk")), actions("tell mom I'm coming and bring milk"))
        // Ambiguous (message text, or a second command?) → not guessed here; the LLM reads the whole sentence.
        assertNull(FastParser.parse("tell mom I'm coming and then turn the volume up"))
    }

    @Test fun verbClosedMessageCanBeFollowedByAnotherCommand() = assertEquals(
        listOf(Action.SendMessage(listOf("papa"), "hi"), Action.Volume(2)),
        actions("papa ko hi bolo aur volume badhao"),
    )

    @Test fun openThenMessage() = assertEquals(
        listOf(Action.OpenApp("whatsapp"), Action.SendMessage(listOf("mom"), "hi")),
        actions("open whatsapp and message mom hi"),
    )

    @Test fun singleCommandsWithAndStayWhole() {
        assertEquals(listOf(Action.OpenApp("youtube", "rock and roll")), actions("search rock and roll on youtube"))
        assertEquals(listOf(Action.OpenApp("youtube", "lofi")), actions("open youtube and search lofi"))
        assertEquals(listOf(Action.ScreenAct("in YouTube search lofi and play the first video")),
            actions("in YouTube search lofi and play the first video"))
    }

    @Test fun conditionalChainsGoToLlm() {
        assertNull(FastParser.parse("if it is late then turn the torch on"))
        assertNull(FastParser.parse("torch on and remind me when I reach home"))
    }

    @Test fun keywordMatchSpanningCommandsIsNotTrusted() =
        // "volume … up" must not swallow an unknown command; the LLM gets the whole sentence.
        assertNull(FastParser.parse("water the plants and turn the volume up"))

    @Test fun unfinishedPartialIsNotCommitted() {
        assertTrue(FastParser.endsWithConnector("torch on and"))
        assertTrue(FastParser.endsWithConnector("youtube kholo phir"))
        assertTrue(FastParser.endsWithConnector("वॉल्यूम बढ़ाओ और"))
        assertFalse(FastParser.endsWithConnector("torch on"))
        assertFalse(FastParser.endsWithConnector("search rock and roll"))
    }

    // ───────── context carry-over ─────────

    @Test fun searchAfterOpeningAnAppSearchesInIt() {
        val ctx = SessionContext().apply { observe(Action.OpenApp("YouTube")) }
        assertEquals(listOf(Action.OpenApp("YouTube", "lofi")), resolved("search lofi", ctx))
        assertEquals(listOf(Action.ScreenAct("play arijit on YouTube")), resolved("play arijit", ctx))
    }

    @Test fun searchWithoutContextStaysAScreenGoal() =
        assertEquals(listOf(Action.ScreenAct("search lofi")), resolved("search lofi"))

    @Test fun pronounsResolveToLastContact() {
        val ctx = SessionContext().apply { observe(Action.Call("Papa")) }
        assertEquals(listOf(Action.SendMessage(listOf("Papa"), "hi")), resolved("message him hi", ctx))
        assertEquals(listOf(Action.Call("Papa")), resolved("usko call karo", ctx))
        assertEquals(listOf(Action.Call("Papa")), resolved("उसको कॉल करो", ctx))
        assertEquals(listOf(Action.Call("Papa")), resolved("call her back", ctx))
        assertEquals(listOf(Action.SendMessage(listOf("Papa"), "hi")), resolved("usko hi bolo", ctx))
    }

    @Test fun pronounsWithinOneChain() = assertEquals(
        listOf(Action.Call("mom"), Action.Volume(2)),
        resolved("call mom and volume up"),
    )

    @Test fun pronounWithoutContextIsLeftAlone() =
        assertEquals(listOf(Action.Call("him")), resolved("call him"))

    @Test fun repeatLastAction() {
        val ctx = SessionContext().apply { observe(Action.Volume(2)) }
        assertEquals(Rule(actions = listOf(Action.Volume(2))).actions, ctx.repeat("aur")?.actions)
        assertEquals(listOf(Action.Volume(2)), ctx.repeat("ek aur")?.actions)
        assertEquals(listOf(Action.Volume(2)), ctx.repeat("again")?.actions)
        assertEquals(listOf(Action.Volume(2)), ctx.repeat("फिर से")?.actions)
        assertNull(ctx.repeat("open youtube"))

        val scroll = SessionContext().apply { observe(Action.Scroll("down")) }
        assertEquals(listOf(Action.Scroll("down")), scroll.repeat("next")?.actions)

        val media = SessionContext().apply { observe(Action.Media("next")) }
        assertEquals(listOf(Action.Media("next")), media.repeat("one more")?.actions)
        assertNull(media.repeat("next")) // plain "next" → the media parser's "next song"

        assertNull(SessionContext().apply { observe(Action.Call("papa")) }.repeat("again")) // never redial on "again"
        assertNull(SessionContext().repeat("again"))
    }

    @Test fun observeTracksAppQueryContact() {
        val ctx = SessionContext()
        ctx.observe(Action.ScreenAct("youtube pe lofi chalao"))
        assertEquals("youtube", ctx.lastApp)
        assertEquals("lofi", ctx.lastQuery)
        ctx.observe(Action.SendMessage(listOf("Rahul"), "hi"))
        assertEquals("Rahul", ctx.lastContact)
        assertTrue(ctx.promptHint()!!.contains("person=Rahul"))
        assertNull(SessionContext().promptHint())
    }

    // ───────── session end ─────────

    @Test fun sessionEndPhrases() {
        listOf("bas", "Stop", "that's all", "Thank you.", "thanks", "ho gaya", "बस", "धन्यवाद", "convict thanks", "no thanks")
            .forEach { assertTrue(it, SessionContext.isSessionEnd(it)) }
        listOf("stop the music", "thanks mom message karo", "open youtube", "bas stop ka time", "", null)
            .forEach { assertFalse("$it", SessionContext.isSessionEnd(it)) }
    }

    @Test fun promptCarriesContextOnlyWhenGiven() {
        val withCtx = Prompts.compileDynamic("search lofi", "mom", "(none)", now = "x", context = "Context: app=YouTube.")
        assertTrue(withCtx.contains("Context: app=YouTube."))
        assertFalse(Prompts.compileDynamic("search lofi", "mom", "(none)", now = "x").contains("Context"))
    }
}
