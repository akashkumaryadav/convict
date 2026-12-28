/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The hand-written migration must create exactly what Room expects, or Room refuses to open the
 * database on an upgraded phone. Compares against Room's generated CREATE statements.
 */
class MigrationTest {
    private val generated = listOf(
        "build/generated/ksp/debug/java/com/skynet/jarvis/data/AppDatabase_Impl.java",
        "app/build/generated/ksp/debug/java/com/skynet/jarvis/data/AppDatabase_Impl.java",
    ).map(::File).firstOrNull { it.exists() }

    @Test fun receiptsMigrationMatchesRoomsSchema() {
        assumeTrue("generated Room code not found", generated != null)
        val impl = generated!!.readText()
        assertTrue("CREATE TABLE differs from Room's", impl.contains(Migrations.CREATE_RECEIPTS.replace("\"", "\\\"")))
        assertTrue("index differs from Room's", impl.contains(Migrations.INDEX_RECEIPTS))
    }

    @Test fun skillsMigrationMatchesRoomsSchema() {
        assumeTrue("generated Room code not found", generated != null)
        val impl = generated!!.readText()
        assertTrue("CREATE TABLE differs from Room's", impl.contains(Migrations.CREATE_SKILLS.replace("\"", "\\\"")))
        assertTrue("index differs from Room's", impl.contains(Migrations.INDEX_SKILLS))
    }

    @Test fun skillsMigrationIsAdditive() {
        val sql = listOf(Migrations.CREATE_SKILLS, Migrations.INDEX_SKILLS)
        assertTrue(sql.all { it.startsWith("CREATE ") && it.contains("IF NOT EXISTS") })
        assertTrue(sql.none { Regex("\\b(DROP|DELETE|ALTER)\\b", RegexOption.IGNORE_CASE).containsMatchIn(it) })
    }

    @Test fun everyVersionHasAPath() {
        val versions = AppDatabase.MIGRATIONS.map { it.startVersion to it.endVersion }
        assertEquals(listOf(1 to 2, 2 to 3), versions)
    }
}
