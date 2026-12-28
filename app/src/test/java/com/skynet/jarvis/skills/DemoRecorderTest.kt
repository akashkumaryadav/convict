/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import com.skynet.jarvis.brain.FastParser
import com.skynet.jarvis.os.UiNode
import com.skynet.jarvis.rules.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoRecorderTest {
    private val yt = "com.google.android.youtube"
    private val launcher = "com.sec.android.app.launcher"
    private var now = 0L
    private val rec = DemoRecorder(
        clock = { now }, ownPkg = "com.skynet.jarvis",
        appLabel = { mapOf(yt to "YouTube", "com.whatsapp" to "WhatsApp")[it] },
    )

    private val icon = UiNode(0, desc = "Search", viewId = "menu_item_1", cls = "ImageButton", l = 800, t = 50, r = 900, b = 150, clickable = true)
    private val field = UiNode(1, hint = "Search YouTube", viewId = "search_edit_text", cls = "EditText", editable = true)
    private val result = UiNode(2, text = "Lofi radio", viewId = "title", cls = "TextView", l = 0, t = 400, r = 1000, b = 600, clickable = true)
    private val list = UiNode(3, viewId = "results", cls = "RecyclerView", scrollable = true, l = 0, t = 200, r = 1000, b = 1900)
    private val pwd = UiNode(4, hint = "Password", cls = "EditText", editable = true, password = true)
    private val otp = UiNode(5, hint = "Enter OTP", viewId = "otp_input", cls = "EditText", editable = true)

    private fun click(n: UiNode, pkg: String = yt) = rec.onEvent(DemoEvent.Click(pkg, at(), n, W, H))
    private fun text(n: UiNode, t: String, pkg: String = yt) = rec.onEvent(DemoEvent.TextChanged(pkg, at(), n, t, W, H))
    private fun scroll(dy: Int, dx: Int = 0) = rec.onEvent(DemoEvent.Scrolled(yt, at(), list, dx, dy, W, H))
    private fun window(pkg: String) = rec.onEvent(DemoEvent.Window(pkg, at()))
    private fun at(): Long { now += 100; return now }

    @Test fun aDemonstrationBecomesSteps() {
        rec.start(launcher)
        click(UiNode(9, text = "YouTube", cls = "TextView", clickable = true), pkg = launcher) // launcher taps are not steps
        window(yt)
        click(icon)
        click(field)
        text(field, "l"); text(field, "lo"); text(field, "lofi")
        window(yt) // the results screen opened: the typing was submitted
        click(result)
        val steps = rec.stop(DemoRecorder.StopReason.DONE)
        assertEquals(listOf(
            SkillOp.Open("YouTube", yt), SkillOp.Tap, SkillOp.Type(literal = "lofi", submit = true), SkillOp.Tap,
        ), steps.map { it.op })
        assertEquals("Search", steps[1].target!!.label)
        assertEquals("search_edit_text", steps[2].target!!.viewId)
        assertEquals("Lofi radio", steps[3].target!!.label)
        assertEquals(yt, rec.pkg)
        assertFalse(rec.recording)
    }

    @Test fun typingIsDebouncedToTheFinalValue() {
        rec.start(yt)
        "hello world".indices.forEach { text(field, "hello world".substring(0, it + 1)) }
        text(field, "hello")
        val steps = rec.stop(DemoRecorder.StopReason.DONE)
        assertEquals(listOf(SkillOp.Open("YouTube", yt), SkillOp.Type(literal = "hello", submit = true)), steps.map { it.op })
    }

    @Test fun clearedFieldsAreNotSteps() {
        rec.start(yt)
        text(result.copy(editable = true, cls = "EditText", viewId = "note"), "x")
        text(result.copy(editable = true, cls = "EditText", viewId = "note"), "")
        assertEquals(listOf(SkillOp.Open("YouTube", yt)), rec.stop(DemoRecorder.StopReason.DONE).map { it.op })
    }

    @Test fun passwordAndOtpFieldsAreNeverRecorded() {
        rec.start(yt)
        click(pwd); text(pwd, "hunter2")
        click(otp); text(otp, "123456")
        val steps = rec.stop(DemoRecorder.StopReason.DONE)
        assertEquals(listOf(SkillOp.Open("YouTube", yt)), steps.map { it.op })
        assertFalse(steps.any { it.text()?.contains("hunter") == true || it.text()?.contains("123") == true })
    }

    @Test fun skynetsOwnWindowsAndTheKeyboardAreIgnored() {
        rec.start(yt)
        click(icon, pkg = "com.skynet.jarvis")
        click(icon, pkg = "com.android.systemui")
        click(icon, pkg = "com.samsung.android.honeyboard")
        assertEquals(1, rec.stop(DemoRecorder.StopReason.DONE).size)
    }

    @Test fun oneFlingIsOneScroll() {
        rec.start(yt)
        scroll(300); scroll(500); scroll(200)
        scroll(0) // a layout pass, not a scroll
        now += 2_000
        scroll(-400)
        assertEquals(listOf(SkillOp.Open("YouTube", yt), SkillOp.Scroll("down"), SkillOp.Scroll("up")),
            rec.stop(DemoRecorder.StopReason.DONE).map { it.op })
    }

    @Test fun switchingAppsOpensTheApp() {
        rec.start("com.skynet.jarvis") // "watch me" said inside Skynet: nothing to open yet
        window(launcher)
        window("com.whatsapp")
        click(UiNode(0, desc = "New chat", viewId = "fab", cls = "ImageButton", clickable = true), pkg = "com.whatsapp")
        assertEquals(listOf(SkillOp.Open("WhatsApp", "com.whatsapp"), SkillOp.Tap), rec.stop(DemoRecorder.StopReason.DONE).map { it.op })
        assertEquals("com.whatsapp", rec.pkg)
    }

    @Test fun stopCancelOrLockDiscardsTheRecording() {
        for (reason in listOf(DemoRecorder.StopReason.STOPPED, DemoRecorder.StopReason.CANCELLED, DemoRecorder.StopReason.LOCKED, DemoRecorder.StopReason.KILLED)) {
            rec.start(yt)
            click(icon)
            assertTrue(rec.stop(reason).isEmpty())
            assertFalse(rec.recording)
            assertEquals(reason, rec.stopReason)
        }
    }

    @Test fun eventsAfterStoppingAreIgnored() {
        rec.start(yt)
        rec.stop(DemoRecorder.StopReason.CANCELLED)
        click(icon)
        assertTrue(rec.steps.isEmpty())
    }

    @Test fun notRecordingMeansNoWork() {
        assertFalse(rec.recording)
        click(icon); text(field, "x")
        assertTrue(rec.steps.isEmpty())
        assertNull(rec.stopReason)
    }

    @Test fun itStopsByItselfAfterFiveMinutesAndKeepsTheSteps() {
        rec.start(yt)
        click(icon)
        now += DemoRecorder.MAX_MS
        click(result)
        assertFalse(rec.recording)
        assertEquals(DemoRecorder.StopReason.TIMEOUT, rec.stopReason)
        assertEquals("what happened before the time ran out is kept", listOf(SkillOp.Open("YouTube", yt), SkillOp.Tap), rec.steps.map { it.op })
    }

    @Test fun itStopsAtTheStepLimit() {
        rec.start(yt)
        repeat(DemoRecorder.MAX_STEPS + 5) { click(icon.copy(viewId = "b$it")) }
        assertFalse(rec.recording)
        assertEquals(DemoRecorder.StopReason.TOO_LONG, rec.stopReason)
        assertEquals(DemoRecorder.MAX_STEPS, rec.steps.size)
    }

    @Test fun watchMePhrases() {
        listOf("watch me", "Skynet, watch me", "watch me do it", "dekho", "देखो", "main dikhata hoon", "मैं दिखाता हूँ", "learn this").forEach {
            assertTrue(it, WatchMePhrases.isStart(it))
            assertEquals(it, listOf<Action>(Action.WatchMe), FastParser.parse(it)?.actions)
        }
        listOf("dekho youtube pe kya hai", "watch the match", "open youtube").forEach { assertFalse(it, WatchMePhrases.isStart(it)) }
        listOf("done", "I'm done", "ho gaya", "हो गया", "bas", "बस", "that's it").forEach { assertTrue(it, WatchMePhrases.isDone(it)) }
        assertFalse(WatchMePhrases.isDone("done with youtube search"))
    }

    companion object {
        const val W = 1000
        const val H = 2000
    }
}
