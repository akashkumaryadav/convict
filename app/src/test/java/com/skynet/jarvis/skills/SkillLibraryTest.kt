/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import com.skynet.jarvis.os.ScreenSnapshot
import com.skynet.jarvis.os.UiNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Learning from finished agent goals, self-repair after a mismatch, and the "watch me" conversation. */
class SkillLibraryTest {
    private val yt = "com.google.android.youtube"
    private var now = 0L
    private val store = SkillStore(FakeSkillDao(), CoroutineScope(Dispatchers.Unconfined), now = { now })
    private val lib = SkillLibrary(store, foreground = { yt }, appLabel = { mapOf(yt to "YouTube")[it] }, now = { now })
    private val snap = ScreenSnapshot(yt, 1000, 2000, emptyList())
    private val library = UiNode(0, text = "Library", viewId = "tab_library", cls = "TextView", clickable = true)
    private val later = UiNode(1, text = "Watch later", viewId = "row", cls = "TextView", clickable = true)
    private val you = UiNode(2, text = "You", viewId = "tab_you", cls = "TextView", clickable = true)

    @Test fun aFinishedAgentGoalIsLearnedThenReplayedForTheSameGoal() {
        lib.onGoalCompleted("show my watch later list", yt, listOf(SkillSteps.tap(library, snap), SkillSteps.tap(later, snap)))
        val m = lib.match("show my watch later list")
        assertNotNull(m)
        assertEquals(3, m!!.skill.steps.size)
        assertEquals("only in YouTube: the goal doesn't name the app", null, lib.match("show my watch later list", "com.whatsapp"))
    }

    @Test fun partialTracesAfterTheGrammarAreNotLearned() {
        // The grammar did "search lofi" itself; the model only finished the rest.
        assertNull(lib.onGoalCompleted("in youtube search lofi and tap the first video", yt, listOf(SkillSteps.tap(later, snap))))
        assertTrue(store.all().isEmpty())
    }

    @Test fun aMismatchIsRepairedFromWhatTheModelDidNext() {
        lib.onGoalCompleted("show my watch later list", yt, listOf(SkillSteps.tap(library, snap), SkillSteps.tap(later, snap)))
        val id = store.all().single().id
        // The app renamed its "Library" tab to "You": the replay stops at step 2 (index 1)…
        lib.failed(id, "show my watch later list", 1, "I couldn't find “Library” on the screen.")
        assertEquals(1, store.get(id)!!.failStreak)
        assertTrue(store.get(id)!!.lessons.single().startsWith("Step 2 (Tap Library): "))
        // …and the model finishes it: the skill now has the new path.
        now = 1_000
        lib.onGoalCompleted("show my watch later list", yt, listOf(SkillSteps.tap(you, snap), SkillSteps.tap(later, snap)))
        val fixed = store.get(id)!!
        assertEquals(listOf("Open YouTube", "Tap “You”", "Tap “Watch later”"), fixed.steps.map { it.label() })
        assertEquals("the lesson stays with the skill", 1, fixed.lessons.size)
        assertEquals(0, fixed.failStreak)
    }

    @Test fun storedLessonsAreHandedToTheModelFallback() {
        lib.onGoalCompleted("show my watch later list", yt, listOf(SkillSteps.tap(library, snap), SkillSteps.tap(later, snap)))
        val id = store.all().single().id
        assertTrue(lib.lessons(id).isEmpty())
        lib.failed(id, "show my watch later list", 1, "I couldn't find “Library” on the screen.")
        assertEquals(1, lib.lessons(id).size)
        assertTrue(lib.lessons(id).single().startsWith("Step 2 (Tap Library): "))
        assertTrue(lib.lessons("no-such-skill").isEmpty())
    }

    @Test fun aRepairKeepsTheSlots() {
        val field = UiNode(3, hint = "Search YouTube", viewId = "search_edit_text", cls = "EditText", editable = true)
        val icon = UiNode(4, desc = "Search", viewId = "menu_search", cls = "ImageButton", clickable = true)
        lib.saveDemo("find lofi in youtube", yt, listOf(SkillSteps.open("YouTube", yt), SkillSteps.tap(icon, snap), SkillSteps.type("lofi", true, field, snap)))
        val id = store.all().single().id
        assertEquals("find {q} in youtube", store.get(id)!!.goalPattern)
        lib.failed(id, "find jazz in youtube", 2, "no box")
        lib.onGoalCompleted("find jazz in youtube", yt, listOf(SkillSteps.type("jazz", true, field, snap), SkillSteps.tap(later, snap)))
        val s = store.get(id)!!
        assertEquals("find {q} in youtube", s.goalPattern)
        assertEquals(listOf(SkillOp.Type(slot = "q", submit = true)), s.steps.filter { it.op is SkillOp.Type }.map { it.op })
    }

    @Test fun replayOutcomesAreCounted() {
        lib.onGoalCompleted("show my watch later list", yt, listOf(SkillSteps.tap(library, snap)))
        val id = store.all().single().id
        repeat(Skill.MAX_FAIL_STREAK) { lib.failed(id, "show my watch later list", 1, "gone") }
        assertNull("benched after failing again and again", lib.match("show my watch later list"))
        // The agent completes it again (from scratch): relearned, back in use.
        lib.onGoalCompleted("show my watch later list", yt, listOf(SkillSteps.tap(you, snap)))
        assertEquals(id, lib.match("show my watch later list")?.skill?.id)
        lib.succeeded(id)
        assertEquals(1, store.get(id)!!.successCount)
    }

    // ── "watch me" ──

    private val rec = DemoRecorder(clock = { now }, ownPkg = "com.skynet.jarvis", appLabel = { mapOf(yt to "YouTube")[it] })
    private val watch = WatchMe(lib, rec)
    private val field = UiNode(5, hint = "Search YouTube", viewId = "search_edit_text", cls = "EditText", editable = true)
    private val icon = UiNode(6, desc = "Search", viewId = "menu_search", cls = "ImageButton", clickable = true)

    private fun demo() {
        watch.start(yt, "en")
        watch.onEvent(DemoEvent.Click(yt, ++now, icon, 1000, 2000))
        watch.onEvent(DemoEvent.TextChanged(yt, ++now, field, "lofi", 1000, 2000))
        watch.onEvent(DemoEvent.Window(yt, ++now))
    }

    @Test fun watchMeDoneAndANameSaveASkillWithABlank() = runBlocking {
        demo()
        assertEquals(WatchMe.Phase.RECORDING, watch.phase)
        assertEquals(2, watch.state.value.steps)
        val reply = watch.handle("done") { q -> assertTrue(q.contains("What should I call it")); "search lofi on youtube" }
        assertTrue(reply!!, reply.startsWith("Saved"))
        assertEquals(WatchMe.Phase.IDLE, watch.phase)
        val s = store.all().single()
        assertEquals("search {q} on youtube", s.goalPattern)
        assertEquals(Skill.SOURCE_DEMO, s.source)
        assertEquals(mapOf("q" to "jazz"), lib.match("youtube pe jazz dhundo", null)?.values)
    }

    @Test fun typedTurnsGetTheNameOnTheNextTurn() = runBlocking {
        demo()
        val q = watch.handle("ho gaya") { "yes" } // typed: no real answer
        assertTrue(q!!.contains("What should I call it"))
        assertEquals(WatchMe.Phase.NAMING, watch.phase)
        assertTrue(watch.handle("search lofi on youtube") { null }!!.startsWith("Saved"))
    }

    @Test fun otherTurnsPassThroughWhileWatching() = runBlocking {
        demo()
        assertNull("not ours: normal handling", watch.handle("volume up") { null })
        assertNull(WatchMe(lib, DemoRecorder({ now }, "x", { null })).handle("done") { null })
    }

    @Test fun stopWhileNamingDiscards() = runBlocking {
        demo()
        watch.handle("bas") { null }
        assertEquals("Okay, I didn't save it.", watch.handle("stop") { null })
        assertTrue(store.all().isEmpty())
        assertEquals(WatchMe.Phase.IDLE, watch.phase)
    }

    @Test fun lockOrStopWhileRecordingDiscards() {
        demo()
        watch.stop(DemoRecorder.StopReason.LOCKED)
        assertEquals(WatchMe.Phase.IDLE, watch.phase)
        demo()
        watch.stop(DemoRecorder.StopReason.TIMEOUT)
        assertEquals("the time limit keeps it for naming", WatchMe.Phase.NAMING, watch.phase)
    }

    @Test fun nothingDemonstratedNothingToName() = runBlocking {
        watch.start(yt, "en")
        assertEquals("I didn't see you do anything, so there's nothing to save.", watch.handle("done") { "x" })
        assertEquals(WatchMe.Phase.IDLE, watch.phase)
    }
}
