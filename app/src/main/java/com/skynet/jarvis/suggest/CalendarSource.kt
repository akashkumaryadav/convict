/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.suggest

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category

/**
 * Opt-in (Setup → Proactive suggestions → Calendar): the next timed, busy event, read from the
 * phone's calendar provider. Only start/end/title of events in the next few hours are read, on the
 * phone; nothing is stored or sent anywhere.
 */
object CalendarSource {
    data class Meeting(val id: Long, val title: String, val begin: Long, val end: Long)

    fun permitted(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Timed, busy events starting in [from, to), earliest first. Empty without the permission. */
    fun upcoming(ctx: Context, from: Long, to: Long): List<Meeting> {
        if (!permitted(ctx)) return emptyList()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from); ContentUris.appendId(it, to)
        }.build()
        val proj = arrayOf(
            CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.AVAILABILITY,
        )
        val out = ArrayList<Meeting>()
        runCatching {
            ctx.contentResolver.query(uri, proj, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
                while (c.moveToNext()) {
                    if (c.getInt(4) != 0) continue // all-day
                    if (c.getInt(5) == CalendarContract.Instances.AVAILABILITY_FREE) continue
                    val begin = c.getLong(2)
                    if (begin < from) continue
                    out += Meeting(c.getLong(0), c.getString(1).orEmpty().ifBlank { "Meeting" }, begin, c.getLong(3))
                }
            }
        }
        Audit.record(Category.OTHER, "Read upcoming calendar events (times only, for suggestions)", dedupeMs = 3 * 3600_000L)
        return out
    }
}
