/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import com.skynet.jarvis.audit.AuditDao
import com.skynet.jarvis.audit.AuditEntry
import com.skynet.jarvis.audit.CategoryCount
import com.skynet.jarvis.data.AliasDao
import com.skynet.jarvis.data.AliasEntity
import com.skynet.jarvis.data.PlaceDao
import com.skynet.jarvis.data.PlaceEntity
import com.skynet.jarvis.data.RuleDao
import com.skynet.jarvis.data.RuleEntity
import com.skynet.jarvis.exec.InMemoryReceipts
import com.skynet.jarvis.exec.Receipt
import com.skynet.jarvis.exec.ReceiptStatus
import com.skynet.jarvis.exec.Source
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.Alarms
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.RuleControl
import com.skynet.jarvis.rules.RuleStore
import com.skynet.jarvis.rules.Trigger
import com.skynet.jarvis.suggest.HabitStore
import com.skynet.jarvis.suggest.LogEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeAliasDao : AliasDao {
    val rows = LinkedHashMap<String, AliasEntity>()
    override suspend fun all() = rows.values.toList()
    override suspend fun get(alias: String) = rows[alias]
    override suspend fun upsert(alias: AliasEntity) { rows[alias.alias] = alias }
    override suspend fun delete(alias: String) { rows.remove(alias) }
}

class FakePlaceDao : PlaceDao {
    val rows = LinkedHashMap<String, PlaceEntity>()
    override suspend fun all() = rows.values.toList()
    override suspend fun get(name: String) = rows[name]
    override suspend fun upsert(place: PlaceEntity) { rows[place.name] = place }
    override suspend fun delete(name: String) { rows.remove(name) }
}

class FakeRuleDao : RuleDao {
    val rows = MutableStateFlow<Map<String, RuleEntity>>(emptyMap())
    override suspend fun all() = rows.value.values.sortedBy { it.createdAt }
    override fun observe(): Flow<List<RuleEntity>> = rows.map { it.values.sortedBy { e -> e.createdAt } }
    override suspend fun get(id: String) = rows.value[id]
    override suspend fun upsert(rule: RuleEntity) { rows.value = rows.value + (rule.id to rule) }
    override suspend fun delete(id: String) { rows.value = rows.value - id }
}

class FakeAlarms : Alarms {
    val scheduled = LinkedHashMap<String, Trigger.Time>()
    val cancelled = mutableListOf<String>()
    override fun schedule(ruleId: String, t: Trigger.Time) { scheduled[ruleId] = t }
    override fun cancel(ruleId: String) { cancelled += ruleId; scheduled.remove(ruleId) }
}

class FakeAuditDao : AuditDao {
    val rows = MutableStateFlow<List<AuditEntry>>(emptyList())
    override suspend fun insert(e: AuditEntry) { rows.value = rows.value + e }
    override fun observe(limit: Int) = rows.map { it.sortedByDescending { e -> e.time }.take(limit) }
    override fun observe(cat: String, limit: Int) = rows.map { it.filter { e -> e.category == cat }.take(limit) }
    override fun observeFlagged(limit: Int) = rows.map { it.filter { e -> e.severity != "INFO" }.take(limit) }
    override fun counts(since: Long) = rows.map { l -> l.groupBy { it.category }.map { CategoryCount(it.key, it.value.size) } }
    override fun flaggedSince(since: Long) = rows.map { it.count { e -> e.severity != "INFO" } }
    override suspend fun prune(before: Long) { rows.value = rows.value.filter { it.time >= before } }
    override suspend fun clear() { rows.value = emptyList() }
    override suspend fun delete(id: Long) { rows.value = rows.value.filter { it.id != id } }
}

class FakeHabits : HabitStore {
    val list = mutableListOf<LogEntry>()
    var changed = 0
    override fun all() = list.toList()
    override fun delete(entry: LogEntry) { list.remove(entry); changed++ }
    override fun clear() { list.clear(); changed++ }
}

class MemoryStoreTest {
    private val aliases = FakeAliasDao()
    private val places = FakePlaceDao()
    private val ruleDao = FakeRuleDao()
    private val alarms = FakeAlarms()
    private val audit = FakeAuditDao()
    private val habits = FakeHabits()
    private val receipts = InMemoryReceipts()
    private var placesChanged = 0
    private val notes = mutableListOf<String>()
    private val rules = RuleControl(RuleStore(ruleDao), alarms) { notes += it }
    private val m = MemoryStore(aliases, places, rules, receipts, { audit }, habits,
        onPlacesChanged = { placesChanged++ }, note = { notes += it })

    private fun go(block: suspend () -> Unit) = runBlocking { block() }

    // ── contact aliases ──

    @Test fun retargetsAndDeletesAnAlias() = go {
        aliases.upsert(AliasEntity("mom", "Mummy", "+911111111111"))
        m.retargetAlias("mom", ContactRef("Mother", "+912222222222"))
        assertEquals(AliasEntity("mom", "Mother", "+912222222222"), aliases.rows["mom"])
        m.deleteAlias("mom")
        assertTrue(m.aliases().isEmpty())
        assertEquals(2, notes.size) // both recorded in the access log, without the phone number
        assertFalse(notes.any { "2222" in it })
    }

    // ── saved places ──

    @Test fun renamesAPlaceKeepingItsDetails() = go {
        places.upsert(PlaceEntity("shop", 1.0, 2.0, 75f, "shop@ybl", "Ram"))
        assertTrue(m.renamePlace("shop", "My Regular Shop "))
        assertNull(places.rows["shop"])
        assertEquals(PlaceEntity("regular shop", 1.0, 2.0, 75f, "shop@ybl", "Ram"), places.rows["regular shop"])
        assertEquals(1, placesChanged) // geofences re-registered under the new name
    }

    @Test fun renameRefusesBlankOrTakenNames() = go {
        places.upsert(PlaceEntity("shop", 1.0, 2.0))
        places.upsert(PlaceEntity("office", 3.0, 4.0))
        assertFalse(m.renamePlace("shop", "  "))
        assertFalse(m.renamePlace("shop", "Office"))
        assertEquals(setOf("shop", "office"), places.rows.keys)
    }

    @Test fun editsAndClearsTheUpiId() = go {
        places.upsert(PlaceEntity("shop", 1.0, 2.0))
        assertTrue(m.setPlaceUpi("shop", " store@ybl "))
        assertEquals("store@ybl", places.rows["shop"]!!.upiId)
        assertFalse("not a UPI id", m.setPlaceUpi("shop", "hello"))
        assertEquals("store@ybl", places.rows["shop"]!!.upiId)
        assertTrue(m.setPlaceUpi("shop", ""))
        assertNull(places.rows["shop"]!!.upiId)
    }

    @Test fun deletesAPlace() = go {
        places.upsert(PlaceEntity("shop", 1.0, 2.0))
        m.deletePlace("shop")
        assertTrue(m.places().isEmpty())
        assertEquals(1, placesChanged)
    }

    // ── routines and rules ──

    @Test fun pausesResumesAndDeletesARule() = go {
        val r = Rule(trigger = Trigger.Time(7, 0, "daily"), actions = listOf(Action.Speak("hi")), once = false)
        RuleStore(ruleDao).save(r)
        alarms.schedule(r.id, Trigger.Time(7, 0, "daily"))
        m.rules.setEnabled(r, false)
        assertFalse(RuleStore(ruleDao).get(r.id)!!.enabled)
        assertTrue(r.id in alarms.cancelled)
        m.rules.setEnabled(r, true)
        assertTrue(RuleStore(ruleDao).get(r.id)!!.enabled)
        assertTrue(r.id in alarms.scheduled)
        m.rules.delete(r)
        assertNull(RuleStore(ruleDao).get(r.id))
        assertFalse(r.id in alarms.scheduled)
    }

    // ── receipts ──

    @Test fun deletesOneReceiptOrAll() {
        receipts.record(Receipt("a", Source.VOICE, "a", 0, 0, emptyList(), ReceiptStatus.COMPLETED))
        receipts.record(Receipt("b", Source.VOICE, "b", 1, 1, emptyList(), ReceiptStatus.COMPLETED))
        m.deleteReceipt(receipts.recent().first { it.requestId == "a" }.id)
        assertEquals(listOf("b"), receipts.recent().map { it.requestId })
        m.clearReceipts()
        assertTrue(receipts.recent().isEmpty())
    }

    // ── access history ──

    @Test fun deletesOneAccessEntryOrAll() = go {
        audit.insert(AuditEntry(1, 10, "CONTACTS", "INFO", "Looked up a contact"))
        audit.insert(AuditEntry(2, 20, "CAMERA", "INFO", "Gestures started"))
        m.deleteAccess(1)
        assertEquals(listOf(2L), audit.rows.value.map { it.id })
        m.clearAccess()
        assertTrue(audit.rows.value.isEmpty())
    }

    // ── learned habits ──

    @Test fun deletesOneHabitEntryOrAll() {
        val a = LogEntry(1, "k1", label = "open YouTube")
        val b = LogEntry(2, "k2", label = "torch on")
        habits.list += listOf(a, b)
        m.deleteHabit(a)
        assertEquals(listOf(b), m.habits())
        m.clearHabits()
        assertTrue(m.habits().isEmpty())
        assertEquals(2, habits.changed)
    }

    @Test fun habitsAreListedNewestFirstWithReadableLabels() {
        habits.list += listOf(LogEntry(1, "k1", label = "open YouTube"), LogEntry(5, "ctx:arrived_home", kind = LogEntry.KIND_CTX), LogEntry(3, "k3", label = "torch on"))
        assertEquals(listOf("event: arrived home", "torch on", "open YouTube"), m.habits().map { MemoryStore.habitLabel(it) })
    }
}
