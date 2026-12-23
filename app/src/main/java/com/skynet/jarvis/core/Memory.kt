package com.skynet.jarvis.core

import android.content.Context
import android.provider.ContactsContract
import com.skynet.jarvis.data.AliasDao
import com.skynet.jarvis.data.AliasEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ContactRef(val name: String, val phone: String)

/**
 * Who is who. "mom" / "mummy" / "maa" / "मम्मी" all resolve to the same saved contact.
 * Aliases are stored locally; anything not aliased falls back to a contacts lookup.
 */
class Memory(private val ctx: Context, private val dao: AliasDao) {

    private val synonyms: List<Set<String>> = listOf(
        setOf("mom", "mommy", "mummy", "mumma", "mama", "maa", "ma", "mother", "amma", "मम्मी", "माँ", "मां"),
        setOf("dad", "daddy", "papa", "pappa", "father", "pitaji", "पापा", "पिताजी"),
        setOf("bro", "brother", "bhai", "bhaiya", "भाई", "भैया"),
        setOf("sis", "sister", "didi", "behen", "दीदी", "बहन"),
        setOf("wife", "biwi", "patni", "पत्नी"),
        setOf("husband", "pati", "पति"),
    )

    /** Canonical key: lowercase, strips "my"/"mere", collapses synonyms ("mummy" → "mom"). */
    fun canonical(name: String): String {
        val n = name.lowercase().trim()
            .removePrefix("my ").removePrefix("mere ").removePrefix("meri ")
            .removeSuffix(" ji").trim()
        return synonyms.firstOrNull { n in it }?.first() ?: n
    }

    suspend fun saveAlias(alias: String, contactQuery: String): ContactRef? {
        val c = findContact(contactQuery) ?: return null
        dao.upsert(AliasEntity(canonical(alias), c.name, c.phone))
        return c
    }

    suspend fun resolve(nameOrAlias: String): ContactRef? {
        dao.get(canonical(nameOrAlias))?.let { return ContactRef(it.displayName, it.phone) }
        return findContact(nameOrAlias)
    }

    /** Does a notification title (e.g. "Mummy" or "Mummy (3 messages)") come from [who]? */
    suspend fun matchesSender(who: String, title: String): Boolean {
        val t = title.lowercase()
        val candidates = buildList {
            add(who.lowercase())
            add(canonical(who))
            dao.get(canonical(who))?.let { add(it.displayName.lowercase()) }
            synonyms.firstOrNull { canonical(who) in it }?.let { addAll(it) }
        }.filter { it.length >= 2 }
        return candidates.any { c -> Regex("(^|\\W)${Regex.escape(c)}(\\W|$)").containsMatchIn(t) }
    }

    suspend fun summary(): String =
        dao.all().joinToString(", ") { "${it.alias} = ${it.displayName}" }.ifEmpty { "(none saved yet)" }

    suspend fun all() = dao.all()

    private suspend fun findContact(query: String): ContactRef? = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext null
        if (q.filter { it.isDigit() }.length >= 10) return@withContext ContactRef(q, q)

        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val proj = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )
        val found = mutableListOf<ContactRef>()
        runCatching {
            ctx.contentResolver.query(
                uri, proj,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$q%"), null
            )?.use { c ->
                while (c.moveToNext()) found += ContactRef(c.getString(0), c.getString(1))
            }
        }
        // Prefer exact name match, then starts-with, then anything.
        found.firstOrNull { it.name.equals(q, true) }
            ?: found.firstOrNull { it.name.startsWith(q, true) }
            ?: found.firstOrNull()
    }
}
