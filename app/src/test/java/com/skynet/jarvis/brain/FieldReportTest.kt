/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.voice.VoiceSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cases from the owner's on-device log (v0.4.0). */
class FieldReportTest {
    private fun actions(s: String) = FastParser.parse(s)?.actions

    @Test fun fullSentenceOpenAndSearch() =
        assertEquals(listOf(Action.OpenApp("YouTube", "mkbhd")), actions("open YouTube and search for mkbhd"))

    @Test fun halfHeardSearchIsNotAnAction() {
        assertNull(actions("search for"))
        assertNull(actions("search for m"))
    }

    @Test fun openOrSearchNeverCommitEarly() {
        assertFalse(VoiceSession.fastUnderstood("open YouTube"))
        assertFalse(VoiceSession.fastUnderstood("open YouTube and search for"))
        assertFalse(VoiceSession.fastUnderstood("search for mkbhd"))
        assertTrue(VoiceSession.fastUnderstood("scroll down"))
        assertTrue(VoiceSession.fastUnderstood("next song"))
    }

    @Test fun remainderAfterPauseStillParses() {
        val ctx = SessionContext()
        ctx.observeAll(FastParser.parse("open YouTube")!!.actions)
        val a = FastParser.parse("and search for mkbhd")
        assertNotNull(a)
        assertEquals(listOf(Action.OpenApp("YouTube", "mkbhd")), ctx.resolve(a!!).actions)
    }

    @Test fun socialActionsTapOnScreen() {
        assertEquals(listOf(Action.Tap("like")), actions("like this video"))
        assertEquals(listOf(Action.Tap("like")), actions("is video ko like karo"))
        assertEquals(listOf(Action.Tap("subscribe")), actions("subscribe to this channel"))
        assertEquals(listOf(Action.Tap("share")), actions("share this video"))
    }

    @Test fun informalHindiCall() {
        assertEquals(listOf(Action.Call("बैसा")), actions("बैसा को कॉल कर"))
        assertEquals(listOf(Action.Call("vishwa")), actions("vishwa ko call kar"))
    }
}
