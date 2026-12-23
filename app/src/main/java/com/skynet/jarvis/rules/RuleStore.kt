/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.rules

import android.util.Log
import com.skynet.jarvis.data.RuleDao
import com.skynet.jarvis.data.RuleEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RuleStore(private val dao: RuleDao) {

    private fun decode(e: RuleEntity): Rule? =
        runCatching { RuleJson.decodeFromString<Rule>(e.json) }
            .onFailure { Log.w("Skynet", "bad rule ${e.id}", it) }
            .getOrNull()

    suspend fun all(): List<Rule> = dao.all().mapNotNull(::decode)
    fun observe(): Flow<List<Rule>> = dao.observe().map { list -> list.mapNotNull(::decode) }
    suspend fun get(id: String): Rule? = dao.get(id)?.let(::decode)
    suspend fun save(rule: Rule) = dao.upsert(RuleEntity(rule.id, RuleJson.encodeToString(Rule.serializer(), rule)))
    suspend fun delete(id: String) = dao.delete(id)
}
