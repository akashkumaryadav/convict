/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.net

import android.content.Context
import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/** One HTTP exchange (one redirect hop = one row). */
@Entity(tableName = "net_log")
data class NetLogEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val time: Long,
    val method: String,
    val url: String,          // redacted: no query string
    val host: String,
    val purpose: String,      // e.g. "download: Gemma 3n E4B"
    val status: Int,          // HTTP status, -1 = failed before a response, 0 = blocked by policy
    val bytesIn: Long,
    val bytesOutApprox: Long, // request line + headers we sent (approximate)
    val durationMs: Long,
    val note: String? = null, // redirect target, error message, "BLOCKED", ...
)

@Dao
interface NetLogDao {
    @Insert suspend fun insert(e: NetLogEntry)
    @Query("SELECT * FROM net_log ORDER BY time DESC LIMIT :limit") fun observe(limit: Int = 100): Flow<List<NetLogEntry>>
    @Query("SELECT COALESCE(SUM(bytesIn), 0) FROM net_log WHERE time >= :since") suspend fun bytesInSince(since: Long): Long
    @Query("SELECT COALESCE(SUM(bytesOutApprox), 0) FROM net_log WHERE time >= :since") suspend fun bytesOutSince(since: Long): Long
    @Query("SELECT COUNT(*) FROM net_log") suspend fun count(): Int
    @Query("DELETE FROM net_log") suspend fun clear()
}

/** Separate database file so the log can never be lost to (or block) a main-DB migration. */
@Database(entities = [NetLogEntry::class], version = 1, exportSchema = false)
abstract class NetLogDatabase : RoomDatabase() {
    abstract fun dao(): NetLogDao

    companion object {
        fun get(ctx: Context): NetLogDatabase =
            Room.databaseBuilder(ctx, NetLogDatabase::class.java, "netlog.db").build()
    }
}

/**
 * Cross-check: Android's own per-app traffic counter (since boot) vs what Skynet logged since boot.
 * The OS number also includes TLS handshakes/headers, so it's always a bit higher — but a large gap
 * would mean traffic that didn't go through [Net].
 */
data class TrafficAudit(val osRx: Long, val osTx: Long, val loggedRx: Long, val loggedTxApprox: Long)

suspend fun NetLogDao.audit(): TrafficAudit {
    val uid = Process.myUid()
    val bootTime = System.currentTimeMillis() - SystemClock.elapsedRealtime()
    return TrafficAudit(
        osRx = TrafficStats.getUidRxBytes(uid).coerceAtLeast(0),
        osTx = TrafficStats.getUidTxBytes(uid).coerceAtLeast(0),
        loggedRx = bytesInSince(bootTime),
        loggedTxApprox = bytesOutSince(bootTime),
    )
}
