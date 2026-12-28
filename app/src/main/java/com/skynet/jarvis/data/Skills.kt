/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert

/**
 * One learned skill (FR-39, FR-40): [slots], [steps] and [lessons] are JSON (skills.SkillCodec).
 * Steps hold element identities and slot names, never typed private text or secret fields.
 */
@Entity(tableName = "skills", indices = [Index("pkg")])
data class SkillEntity(
    @PrimaryKey val id: String,
    val pkg: String,
    val app: String,
    val name: String,
    val goalPattern: String,
    val slots: String,
    val steps: String,
    val lessons: String,
    val successCount: Int,
    val failCount: Int,
    val failStreak: Int,
    val lastUsed: Long,
    val createdAt: Long,
    val source: String,
)

@Dao
interface SkillDao {
    @Query("SELECT * FROM skills ORDER BY createdAt") suspend fun all(): List<SkillEntity>
    @Upsert suspend fun upsert(e: SkillEntity)
    @Query("DELETE FROM skills WHERE id = :id") suspend fun delete(id: String)
}
