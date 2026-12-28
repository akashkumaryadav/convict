/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import com.skynet.jarvis.core.Redact
import com.skynet.jarvis.data.SkillDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Skills on this phone: an in-memory list (the Planner matches synchronously, the UI observes
 * [skills]) in front of the Room table. Writes go through [scope] (one writer thread on the phone).
 * Lessons are scrubbed ([Redact.content]) and capped at [Skill.MAX_LESSONS].
 */
class SkillStore(
    private val dao: SkillDao,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _skills = MutableStateFlow<List<Skill>>(emptyList())
    val skills: StateFlow<List<Skill>> = _skills.asStateFlow()

    /** Reads the table once (at start-up). Rows this version can't read are skipped. */
    suspend fun load() {
        _skills.value = runCatching { dao.all().mapNotNull(SkillCodec::decode) }.getOrDefault(emptyList())
    }

    fun all(): List<Skill> = _skills.value
    fun get(id: String): Skill? = _skills.value.firstOrNull { it.id == id }

    /** Insert or replace by id. */
    fun save(s: Skill) {
        put(s)
    }

    /** False when [name] is blank or there is no such skill. */
    fun rename(id: String, name: String): Boolean {
        val to = name.trim().replace(Regex("\\s+"), " ")
        if (to.isEmpty()) return false
        val s = get(id) ?: return false
        put(s.copy(name = to))
        return true
    }

    fun delete(id: String) {
        synchronized(this) { _skills.value = _skills.value.filterNot { it.id == id } }
        write { dao.delete(id) }
    }

    fun succeeded(id: String) = update(id) { it.copy(successCount = it.successCount + 1, failStreak = 0, lastUsed = now()) }

    /** One more failure; [lesson] (one line, Reflexion) is kept with the skill. */
    fun failed(id: String, lesson: String?) = update(id) { s ->
        val l = lesson?.let { Redact.content(it).replace('\n', ' ').take(160) }
        s.copy(failCount = s.failCount + 1, failStreak = s.failStreak + 1, lastUsed = now(),
            lessons = (s.lessons + listOfNotNull(l)).takeLast(Skill.MAX_LESSONS))
    }

    private fun update(id: String, f: (Skill) -> Skill) {
        val s = get(id) ?: return
        put(f(s))
    }

    private fun put(s: Skill) {
        synchronized(this) {
            val list = _skills.value
            val i = list.indexOfFirst { it.id == s.id }
            _skills.value = if (i < 0) list + s else list.toMutableList().also { it[i] = s }
        }
        write { dao.upsert(SkillCodec.encode(s)) }
    }

    private fun write(block: suspend () -> Unit) {
        scope.launch { runCatching { block() } }
    }
}
