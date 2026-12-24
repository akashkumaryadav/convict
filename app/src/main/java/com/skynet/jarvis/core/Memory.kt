/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import android.content.Context
import android.provider.ContactsContract
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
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
        saveAlias(alias, c)
        return c
    }

    /** From the system contact picker. */
    suspend fun saveAlias(alias: String, c: ContactRef) {
        dao.upsert(AliasEntity(canonical(alias), c.name, c.phone))
        DebugLog.privateNames += c.name
        Audit.record(Category.CONTACTS, "Saved nickname", "${canonical(alias)} → ${c.name}")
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
        Audit.record(Category.CONTACTS, "Looked up a contact", "\"$q\"")
        runCatching {
            ctx.contentResolver.query(
                uri, proj,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$q%"), null
            )?.use { c ->
                while (c.moveToNext()) {
                    // Some contacts (SIM, WhatsApp-synced, business) have no name or number — skip, don't crash.
                    val number = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                    found += ContactRef(c.getString(0) ?: number, number)
                }
            }
        }.onFailure { if (it is SecurityException) Audit.record(Category.CONTACTS, "Lookup failed: Contacts permission not granted") }
        // Prefer exact name match, then starts-with, then anything.
        found.firstOrNull { it.name.equals(q, true) }
            ?: found.firstOrNull { it.name.startsWith(q, true) }
            ?: found.firstOrNull()
            ?: fuzzyContact(q)
    }

    /** Spoken/transliterated/misheard names: score every contact name on-device. */
    private fun fuzzyContact(q: String): ContactRef? = runCatching {
        val all = mutableListOf<ContactRef>()
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val number = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                val name = c.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                all += ContactRef(name, number)
            }
        }
        val name = ContactMatch.best(q, all.map { it.name }) ?: return@runCatching null
        com.skynet.jarvis.core.DebugLog.log("CONTACT", "\"$q\" ≈ $name (fuzzy)")
        all.first { it.name == name }
    }.getOrNull()
}
