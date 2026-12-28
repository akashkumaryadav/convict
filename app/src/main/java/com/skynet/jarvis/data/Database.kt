/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "rules")
data class RuleEntity(
    @PrimaryKey val id: String,
    val json: String,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "aliases")
data class AliasEntity(
    @PrimaryKey val alias: String,
    val displayName: String,
    val phone: String,
)

@Entity(tableName = "places")
data class PlaceEntity(
    @PrimaryKey val name: String,
    val lat: Double,
    val lng: Double,
    val radiusM: Float = 75f,
    val upiId: String? = null,
    val payeeName: String? = null,
) {
    companion object {
        /** How a place name is stored: "My Regular Shop " → "regular shop". */
        fun key(name: String) = name.lowercase().trim().removePrefix("my ").trim()
    }
}

@Entity(tableName = "txns", indices = [Index("timestamp")])
data class TxnEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val amount: Double,
    val isDebit: Boolean,
    val merchant: String,
    val category: String,
    val source: String,
    val timestamp: Long,
    val raw: String,
)

@Dao
interface RuleDao {
    @Query("SELECT * FROM rules ORDER BY createdAt") suspend fun all(): List<RuleEntity>
    @Query("SELECT * FROM rules ORDER BY createdAt") fun observe(): Flow<List<RuleEntity>>
    @Query("SELECT * FROM rules WHERE id = :id") suspend fun get(id: String): RuleEntity?
    @Upsert suspend fun upsert(rule: RuleEntity)
    @Query("DELETE FROM rules WHERE id = :id") suspend fun delete(id: String)
}

@Dao
interface AliasDao {
    @Query("SELECT * FROM aliases") suspend fun all(): List<AliasEntity>
    @Query("SELECT * FROM aliases WHERE alias = :alias") suspend fun get(alias: String): AliasEntity?
    @Upsert suspend fun upsert(alias: AliasEntity)
    @Query("DELETE FROM aliases WHERE alias = :alias") suspend fun delete(alias: String)
}

@Dao
interface PlaceDao {
    @Query("SELECT * FROM places") suspend fun all(): List<PlaceEntity>
    @Query("SELECT * FROM places WHERE name = :name") suspend fun get(name: String): PlaceEntity?
    @Upsert suspend fun upsert(place: PlaceEntity)
    @Query("DELETE FROM places WHERE name = :name") suspend fun delete(name: String)
}

@Dao
interface TxnDao {
    @Insert suspend fun insert(t: TxnEntity): Long

    @Query("SELECT * FROM txns WHERE timestamp BETWEEN :from AND :to ORDER BY timestamp DESC")
    suspend fun between(from: Long, to: Long): List<TxnEntity>

    @Query("SELECT * FROM txns WHERE isDebit = 1 AND amount = :amount AND timestamp >= :since LIMIT 1")
    suspend fun recentDebit(amount: Double, since: Long): TxnEntity?
}

@Database(
    entities = [RuleEntity::class, AliasEntity::class, PlaceEntity::class, TxnEntity::class, ReceiptEntity::class, SkillEntity::class],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun ruleDao(): RuleDao
    abstract fun aliasDao(): AliasDao
    abstract fun placeDao(): PlaceDao
    abstract fun txnDao(): TxnDao
    abstract fun receiptDao(): ReceiptDao
    abstract fun skillDao(): SkillDao

    companion object {
        /** Never destructive: every version bump adds a migration here (your rules, people and places stay). */
        val MIGRATIONS: Array<Migration> = arrayOf(Migrations.V1_TO_V2, Migrations.V2_TO_V3)

        fun get(ctx: Context): AppDatabase =
            Room.databaseBuilder(ctx, AppDatabase::class.java, "skynet.db").addMigrations(*MIGRATIONS).build()
    }
}

/** Schema changes, as plain SQL (exportSchema is off, so these mirror Room's generated CREATE statements exactly). */
object Migrations {
    /** v0.8.0: receipts (FR-21). */
    const val CREATE_RECEIPTS = "CREATE TABLE IF NOT EXISTS `receipts` (`id` TEXT NOT NULL, `requestId` TEXT NOT NULL, " +
        "`source` TEXT NOT NULL, `title` TEXT NOT NULL, `startedAt` INTEGER NOT NULL, `endedAt` INTEGER NOT NULL, " +
        "`status` TEXT NOT NULL, `handoff` TEXT, `reply` TEXT, `fast` INTEGER NOT NULL, `repeats` INTEGER NOT NULL, " +
        "`steps` TEXT NOT NULL, PRIMARY KEY(`id`))"
    const val INDEX_RECEIPTS = "CREATE INDEX IF NOT EXISTS `index_receipts_startedAt` ON `receipts` (`startedAt`)"

    val V1_TO_V2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(CREATE_RECEIPTS)
            db.execSQL(INDEX_RECEIPTS)
        }
    }

    /** v0.9.0: learned skills (FR-39, FR-40). Additive: a new table, nothing else touched. */
    const val CREATE_SKILLS = "CREATE TABLE IF NOT EXISTS `skills` (`id` TEXT NOT NULL, `pkg` TEXT NOT NULL, `app` TEXT NOT NULL, " +
        "`name` TEXT NOT NULL, `goalPattern` TEXT NOT NULL, `slots` TEXT NOT NULL, `steps` TEXT NOT NULL, `lessons` TEXT NOT NULL, " +
        "`successCount` INTEGER NOT NULL, `failCount` INTEGER NOT NULL, `failStreak` INTEGER NOT NULL, `lastUsed` INTEGER NOT NULL, " +
        "`createdAt` INTEGER NOT NULL, `source` TEXT NOT NULL, PRIMARY KEY(`id`))"
    const val INDEX_SKILLS = "CREATE INDEX IF NOT EXISTS `index_skills_pkg` ON `skills` (`pkg`)"

    val V2_TO_V3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(CREATE_SKILLS)
            db.execSQL(INDEX_SKILLS)
        }
    }
}
