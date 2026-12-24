/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import com.skynet.jarvis.brain.ModelStatus.Kind
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** FR-12: the user always learns why the on-device AI couldn't help. */
class ModelStatusTest {
    private fun kind(s: ModelStatus) = s.flow.value.kind

    @Test fun startsMissingAndFollowsInstall() {
        val s = ModelStatus()
        assertEquals(Kind.MISSING, kind(s))
        s.installed(true)
        assertEquals(Kind.READY, kind(s))
        s.installed(false)
        assertEquals(Kind.MISSING, kind(s))
    }

    @Test fun loadingThenReadyOrFailed() {
        val s = ModelStatus().apply { installed(true) }
        s.loading()
        assertEquals(Kind.LOADING, kind(s))
        s.installed(true) // a refresh while loading must not hide the load
        assertEquals(Kind.LOADING, kind(s))
        s.loaded()
        assertEquals(Kind.READY, kind(s))
        s.loading()
        s.loadFailed("GPU delegate error")
        assertEquals(Kind.FAILED, kind(s))
        assertEquals("GPU delegate error", s.flow.value.detail)
    }

    @Test fun compileOutcomes() {
        val s = ModelStatus().apply { installed(true) }
        s.compiled(timedOut = true, planned = false, raw = "{\"actions\":[")
        assertEquals(Kind.TIMED_OUT, kind(s))
        s.compiled(timedOut = false, planned = false, raw = "I am not sure")
        assertEquals(Kind.NO_PLAN, kind(s))
        assertEquals("I am not sure", s.flow.value.detail)
        s.compiled(timedOut = false, planned = true, raw = "{}")
        assertEquals(Kind.READY, kind(s))
        // A plan that arrived despite the time limit still counts as a plan.
        s.compiled(timedOut = true, planned = true, raw = "{}")
        assertEquals(Kind.READY, kind(s))
    }

    @Test fun installedKeepsTheLastAttemptVisible() {
        val s = ModelStatus().apply { installed(true); compiled(timedOut = true, planned = false, raw = null) }
        s.installed(true)
        assertEquals(Kind.TIMED_OUT, kind(s))
    }

    @Test fun replyNamesTheExactProblem() {
        val s = ModelStatus()
        assertTrue(s.reply("en")!!.contains("isn't installed"))
        assertTrue(s.reply("hi")!!.contains("इंस्टॉल नहीं"))
        s.installed(true); s.loading()
        assertEquals("The on-device model is still loading — try again in a few seconds.", s.reply("en"))
        assertEquals("ऑन-डिवाइस मॉडल अभी लोड हो रहा है — कुछ सेकंड में फिर कोशिश करें।", s.reply("hi"))
        s.loadFailed("out of memory")
        assertTrue(s.reply("en")!!.contains("couldn't load"))
        assertTrue(s.reply("en")!!.contains("out of memory"))
        s.loaded(); s.compiled(timedOut = true, planned = false, raw = null)
        assertTrue(s.reply("en")!!.contains("timed out"))
        assertTrue(s.reply("hi")!!.contains("समय"))
        s.compiled(timedOut = false, planned = false, raw = "??")
        assertTrue(s.reply("en")!!.contains("couldn't turn that into a plan"))
        assertTrue(s.reply("hi")!!.any { it in '\u0900'..'\u097F' })
        s.compiled(timedOut = false, planned = true, raw = "{}")
        assertNull(s.reply("en"))
    }

    @Test fun everyStateHasALabel() {
        val s = ModelStatus()
        val labels = HashSet<String>()
        s.installed(false); labels += s.label()
        s.installed(true); labels += s.label()
        s.loading(); labels += s.label()
        s.loadFailed("x"); labels += s.label()
        s.compiled(true, false, null); labels += s.label()
        s.compiled(false, false, null); labels += s.label()
        assertEquals(6, labels.size)
    }

    @Test fun awaitSettledWaitsOutALoad() = runBlocking {
        val s = ModelStatus().apply { installed(true); loading() }
        launch { delay(50); s.loaded() }
        assertTrue(s.awaitSettled(2_000))
        assertEquals(Kind.READY, kind(s))
    }

    @Test fun awaitSettledGivesUpWhileStillLoading() = runBlocking {
        val s = ModelStatus().apply { installed(true); loading() }
        assertFalse(s.awaitSettled(30))
        assertEquals(Kind.LOADING, kind(s))
        assertTrue(ModelStatus().apply { installed(true) }.awaitSettled(0))
    }
}
