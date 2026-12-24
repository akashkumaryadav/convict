/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.audit

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Notifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** What kind of access. Each one has its own filter in Setup → Access log. */
enum class Category(val label: String) {
    CONTACTS("Contacts"),
    CAMERA("Camera"),
    MICROPHONE("Microphone"),
    LOCATION("Location"),
    SMS("SMS"),
    PHONE("Phone"),
    NOTIFICATIONS("Notifications"),
    ACCESSIBILITY("Accessibility"),
    NETWORK("Internet"),
    OUTBOUND("Sent out"),   // messages, calls, payments that Skynet started for you
    OTHER("Other"),
}

enum class Severity { INFO, SUSPICIOUS, BLOCKED }

@Entity(tableName = "access_log")
data class AuditEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val time: Long,
    val category: String,
    val severity: String,
    val what: String,
    val detail: String? = null,
    val source: String? = null, // which code made the access (class.method), when known
)

data class CategoryCount(val category: String, val n: Int)

@Dao
interface AuditDao {
    @Insert suspend fun insert(e: AuditEntry)
    @Query("SELECT * FROM access_log ORDER BY time DESC LIMIT :limit") fun observe(limit: Int): Flow<List<AuditEntry>>
    @Query("SELECT * FROM access_log WHERE category = :cat ORDER BY time DESC LIMIT :limit") fun observe(cat: String, limit: Int): Flow<List<AuditEntry>>
    @Query("SELECT * FROM access_log WHERE severity != 'INFO' ORDER BY time DESC LIMIT :limit") fun observeFlagged(limit: Int): Flow<List<AuditEntry>>
    @Query("SELECT category, COUNT(*) AS n FROM access_log WHERE time >= :since GROUP BY category") fun counts(since: Long): Flow<List<CategoryCount>>
    @Query("SELECT COUNT(*) FROM access_log WHERE severity != 'INFO' AND time >= :since") fun flaggedSince(since: Long): Flow<Int>
    @Query("DELETE FROM access_log WHERE time < :before") suspend fun prune(before: Long)
    @Query("DELETE FROM access_log") suspend fun clear()
    @Query("DELETE FROM access_log WHERE id = :id") suspend fun delete(id: Long)
}

/** Own file, like the internet log, so it can't be lost to a main-DB migration. */
@Database(entities = [AuditEntry::class], version = 1, exportSchema = false)
abstract class AuditDatabase : RoomDatabase() {
    abstract fun dao(): AuditDao

    companion object {
        fun get(ctx: Context): AuditDatabase = Room.databaseBuilder(ctx, AuditDatabase::class.java, "audit.db").build()
    }
}

/**
 * Every access Skynet makes to your private data, by category, stored only on this phone.
 * Suspicious or blocked events also raise a notification right away.
 */
object Audit {
    private lateinit var app: Context
    private lateinit var store: AuditDao
    private lateinit var scope: CoroutineScope
    private val lastSeen = ConcurrentHashMap<String, Long>()

    /** Features currently allowed to use the camera/mic, with when they stopped (grace period). */
    private val expected = ConcurrentHashMap<Category, MutableSet<String>>()
    private val expectedUntil = ConcurrentHashMap<Category, Long>()

    val ready get() = ::store.isInitialized
    fun dao() = store

    fun init(ctx: Context, dao: AuditDao, scope: CoroutineScope) {
        app = ctx.applicationContext; store = dao; this.scope = scope
        scope.launch { store.prune(System.currentTimeMillis() - 90L * 24 * 3600_000) } // keep 90 days
    }

    /**
     * @param dedupeMs repeated identical INFO events inside this window are collapsed
     *                 (e.g. the camera service noting access on every frame burst).
     */
    fun record(
        category: Category, what: String, detail: String? = null,
        severity: Severity = Severity.INFO, source: String? = null, dedupeMs: Long = 30_000,
    ) {
        if (!ready) return
        val now = System.currentTimeMillis()
        if (severity == Severity.INFO) {
            val key = "$category|$what|$detail"
            val prev = lastSeen.put(key, now)
            if (prev != null && now - prev < dedupeMs) return
        }
        DebugLog.log("ACCESS", "${category.label}: $what${detail?.let { " · $it" } ?: ""}${if (severity != Severity.INFO) " [$severity]" else ""}")
        scope.launch {
            store.insert(AuditEntry(time = now, category = category.name, severity = severity.name, what = what, detail = detail, source = source))
        }
        if (severity != Severity.INFO) {
            Notifications.info(app, "${category.label}: $what${detail?.let { " — $it" } ?: ""}",
                if (severity == Severity.BLOCKED) "Skynet blocked something" else "Suspicious activity")
        }
    }

    fun suspicious(category: Category, what: String, detail: String? = null, source: String? = null) =
        record(category, what, detail, Severity.SUSPICIOUS, source)

    fun blocked(category: Category, what: String, detail: String? = null, source: String? = null) =
        record(category, what, detail, Severity.BLOCKED, source)

    // ── expected sensor use: camera/mic access outside these windows is flagged ──

    fun expect(category: Category, feature: String) {
        expected.getOrPut(category) { ConcurrentHashMap.newKeySet() }.add(feature)
        record(category, "$feature started")
    }

    fun unexpect(category: Category, feature: String) {
        val set = expected[category] ?: return
        if (set.remove(feature)) {
            expectedUntil[category] = System.currentTimeMillis() + 10_000 // the OS notes access a little late
            record(category, "$feature stopped")
        }
    }

    fun isExpected(category: Category): Boolean =
        expected[category].orEmpty().isNotEmpty() || System.currentTimeMillis() < (expectedUntil[category] ?: 0)

    fun expectedBy(category: Category): String = expected[category].orEmpty().joinToString().ifEmpty { "nothing" }
}
