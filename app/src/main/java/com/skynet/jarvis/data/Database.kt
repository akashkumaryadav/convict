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
)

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
    entities = [RuleEntity::class, AliasEntity::class, PlaceEntity::class, TxnEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun ruleDao(): RuleDao
    abstract fun aliasDao(): AliasDao
    abstract fun placeDao(): PlaceDao
    abstract fun txnDao(): TxnDao

    companion object {
        fun get(ctx: Context): AppDatabase =
            Room.databaseBuilder(ctx, AppDatabase::class.java, "skynet.db").build()
    }
}
