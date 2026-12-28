/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import com.skynet.jarvis.audit.AuditDao
import com.skynet.jarvis.data.AliasDao
import com.skynet.jarvis.data.AliasEntity
import com.skynet.jarvis.data.PlaceDao
import com.skynet.jarvis.data.PlaceEntity
import com.skynet.jarvis.exec.ReceiptSink
import com.skynet.jarvis.rules.RuleControl
import com.skynet.jarvis.suggest.HabitStore
import com.skynet.jarvis.suggest.LogEntry

/**
 * Everything Skynet remembers about you, to inspect, correct and delete (FR-18): contact nicknames,
 * saved places, routines and automations ([rules]), receipts, the access history and learned habits.
 * One place for the Memory screen; pure over its stores, so it is JVM-tested with fakes.
 */
class MemoryStore(
    private val aliasDao: AliasDao,
    private val placeDao: PlaceDao,
    val rules: RuleControl,
    val receipts: ReceiptSink,
    /** The access log's DAO, once Audit is initialised. */
    private val access: () -> AuditDao?,
    private val habitStore: HabitStore,
    /** Re-register geofences after a place changed. */
    private val onPlacesChanged: suspend () -> Unit = {},
    /** Access-log line for each change (no phone numbers or UPI ids in it). */
    private val note: (String) -> Unit = {},
    /** Learned skills (FR-39, FR-40): listed, renamed and deleted on the Memory screen. */
    val skills: com.skynet.jarvis.skills.SkillLibrary? = null,
) {
    // ── contact nicknames ──

    suspend fun aliases(): List<AliasEntity> = aliasDao.all().sortedBy { it.alias }

    /** Point a nickname at another contact. */
    suspend fun retargetAlias(alias: String, c: ContactRef) {
        aliasDao.upsert(AliasEntity(alias, c.name, c.phone))
        note("Changed nickname \"$alias\" → ${c.name}")
    }

    suspend fun deleteAlias(alias: String) {
        aliasDao.delete(alias)
        note("Deleted nickname \"$alias\"")
    }

    // ── saved places ──

    suspend fun places(): List<PlaceEntity> = placeDao.all().sortedBy { it.name }

    /** False when [newName] is blank or another place already has it. */
    suspend fun renamePlace(name: String, newName: String): Boolean {
        val to = PlaceEntity.key(newName)
        val p = placeDao.get(name) ?: return false
        if (to.isEmpty()) return false
        if (to == p.name) return true
        if (placeDao.get(to) != null) return false
        placeDao.upsert(p.copy(name = to))
        placeDao.delete(p.name)
        onPlacesChanged()
        note("Renamed place \"${p.name}\" → \"$to\"")
        return true
    }

    /** Blank clears it; false when it isn't a UPI id ("name@bank"). */
    suspend fun setPlaceUpi(name: String, upi: String?): Boolean {
        val p = placeDao.get(name) ?: return false
        val v = upi?.trim().orEmpty()
        if (v.isNotEmpty() && !upiId.matches(v)) return false
        placeDao.upsert(p.copy(upiId = v.ifEmpty { null }))
        note(if (v.isEmpty()) "Removed the UPI ID of \"$name\"" else "Changed the UPI ID of \"$name\"")
        return true
    }

    suspend fun deletePlace(name: String) {
        placeDao.delete(name)
        onPlacesChanged()
        note("Deleted place \"$name\"")
    }

    // ── receipts ──

    fun deleteReceipt(id: String) = receipts.delete(id)
    fun clearReceipts() { receipts.clear(); note("Cleared all receipts") }

    // ── access history ──

    suspend fun deleteAccess(id: Long) { access()?.delete(id) }
    suspend fun clearAccess() { access()?.clear() }

    // ── skills ──

    /** Per app (by app name), most used first. */
    fun skillsByApp(): Map<String, List<com.skynet.jarvis.skills.Skill>> =
        skills?.store?.all().orEmpty()
            .sortedWith(compareByDescending<com.skynet.jarvis.skills.Skill> { it.successCount }.thenByDescending { it.lastUsed })
            .groupBy { it.app.ifBlank { it.pkg } }.toSortedMap(String.CASE_INSENSITIVE_ORDER)

    fun renameSkill(id: String, name: String): Boolean =
        (skills?.rename(id, name) == true).also { if (it) note("Renamed a skill → \"${name.trim()}\"") }

    fun deleteSkill(id: String) {
        val s = skills?.store?.get(id) ?: return
        skills.delete(id)
        note("Deleted skill \"${s.name}\"")
    }

    // ── learned habits ──

    /** Newest first. */
    fun habits(): List<LogEntry> = habitStore.all().sortedByDescending { it.t }
    fun deleteHabit(e: LogEntry) = habitStore.delete(e)
    fun clearHabits() { habitStore.clear(); note("Forgot all learned habits") }

    companion object {
        private val upiId = Regex("[\\w.\\-]{2,}@[A-Za-z][A-Za-z0-9]{1,}")

        /** "open YouTube", or "event: arrived home" for a context event. */
        fun habitLabel(e: LogEntry): String = when {
            e.kind == LogEntry.KIND_CTX -> "event: " + e.key.removePrefix("ctx:").replace('_', ' ')
            e.label.isNotBlank() -> e.label
            else -> e.key.take(40)
        }
    }
}
