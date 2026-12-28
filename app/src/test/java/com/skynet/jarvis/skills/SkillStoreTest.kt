/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import com.skynet.jarvis.data.SkillDao
import com.skynet.jarvis.data.SkillEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** In-memory stand-in for the Room DAO (same contract: upsert by id). */
class FakeSkillDao : SkillDao {
    val rows = LinkedHashMap<String, SkillEntity>()
    override suspend fun all(): List<SkillEntity> = rows.values.toList()
    override suspend fun upsert(e: SkillEntity) { rows[e.id] = e }
    override suspend fun delete(id: String) { rows.remove(id) }
}

class SkillStoreTest {
    private val yt = "com.google.android.youtube"
    private val dao = FakeSkillDao()
    private var now = 1_000L
    private fun store() = SkillStore(dao, CoroutineScope(Dispatchers.Unconfined), now = { now }).also { runBlocking { it.load() } }

    private val skill = Skill(
        id = "s1", pkg = yt, app = "YouTube", name = "search {q} on youtube", goalPattern = "search {q} on youtube", slots = listOf("q"),
        steps = listOf(SkillStep(SkillOp.Open("YouTube", yt)), SkillStep(SkillOp.Type(slot = "q", submit = true), ElementRef(role = "EditText", hint = "Search"))),
        createdAt = 5, source = Skill.SOURCE_DEMO,
    )

    @Test fun savedSkillsSurviveARestart() {
        store().save(skill)
        val again = store()
        assertEquals(listOf(skill), again.all())
        assertEquals("search {q} on youtube", dao.rows["s1"]!!.goalPattern)
    }

    @Test fun renameAndDelete() {
        val s = store()
        s.save(skill)
        assertTrue(s.rename("s1", "  YT search {q} "))
        assertEquals("YT search {q}", s.get("s1")!!.name)
        assertFalse("blank names are refused", s.rename("s1", "   "))
        assertFalse(s.rename("nope", "x"))
        assertEquals("YT search {q}", store().get("s1")!!.name)
        s.delete("s1")
        assertTrue(s.all().isEmpty())
        assertTrue(dao.rows.isEmpty())
    }

    @Test fun outcomesAreCounted() {
        val s = store()
        s.save(skill)
        now = 2_000
        s.failed("s1", "Step 2 (Type “lofi”): the search box wasn't there.")
        s.failed("s1", "Step 2: again")
        assertEquals(2, s.get("s1")!!.failCount)
        assertEquals(2, s.get("s1")!!.failStreak)
        now = 3_000
        s.succeeded("s1")
        val after = s.get("s1")!!
        assertEquals(1, after.successCount)
        assertEquals(0, after.failStreak)
        assertEquals(3_000L, after.lastUsed)
        assertEquals("lessons are kept, typed text scrubbed", listOf("Step 2 (Type ‹text›): the search box wasn't there.", "Step 2: again"), after.lessons)
    }

    @Test fun lessonsAreCapped() {
        val s = store()
        s.save(skill)
        repeat(Skill.MAX_LESSONS + 3) { s.failed("s1", "lesson $it") }
        assertEquals(Skill.MAX_LESSONS, s.get("s1")!!.lessons.size)
        assertEquals("lesson ${Skill.MAX_LESSONS + 2}", s.get("s1")!!.lessons.last())
    }

    @Test fun aRowThisVersionCannotReadIsSkipped() {
        dao.rows["bad"] = SkillCodec.encode(skill).copy(id = "bad", steps = "{not json")
        store().all().let { assertTrue(it.isEmpty()) }
        assertNull(store().get("bad"))
    }
}
