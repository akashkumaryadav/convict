/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import android.content.Context
import android.content.SharedPreferences
import com.skynet.jarvis.core.DebugLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Your recorded gestures, persisted as JSON in an app-private SharedPreferences file (never leaves
 * the phone). Loaded once into memory; [library] is the compiled, matcher-ready snapshot the camera
 * thread reads every frame (one volatile read). Edits are copy-on-write, saved async.
 */
object CustomGestureStore {
    private const val FILE = "custom_gestures"
    private const val KEY = "gestures_v1"

    @Volatile private var sp: SharedPreferences? = null
    private val state = MutableStateFlow<List<CustomGesture>>(emptyList())
    val changes: StateFlow<List<CustomGesture>> = state.asStateFlow()

    @Volatile var library: CustomLibrary = CustomLibrary.EMPTY
        private set

    fun load(ctx: Context): List<CustomGesture> {
        if (sp == null) synchronized(this) {
            if (sp == null) {
                val prefs = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
                val list = CustomGestureJson.decode(prefs.getString(KEY, null))
                state.value = list
                library = CustomLibrary(list)
                sp = prefs
            }
        }
        return state.value
    }

    val current: List<CustomGesture> get() = state.value

    fun byId(id: String): CustomGesture? = state.value.firstOrNull { it.id == id }

    @Synchronized
    private fun update(ctx: Context, change: (List<CustomGesture>) -> List<CustomGesture>) {
        load(ctx)
        val next = change(state.value)
        state.value = next
        library = CustomLibrary(next)
        sp?.edit()?.putString(KEY, CustomGestureJson.encode(next))?.apply()
    }

    /** Insert or replace (same id = re-record / settings change). */
    fun save(ctx: Context, g: CustomGesture) {
        update(ctx) { list -> if (list.any { it.id == g.id }) list.map { if (it.id == g.id) g else it } else list + g }
        DebugLog.log("GESTURE", "recorded gesture saved: ${g.name} (${g.kind.label}, spread ${"%.3f".format(g.spread)}, threshold ${"%.3f".format(g.threshold)})")
    }

    fun edit(ctx: Context, id: String, change: (CustomGesture) -> CustomGesture) =
        update(ctx) { list -> list.map { if (it.id == id) change(it) else it } }

    fun delete(ctx: Context, id: String) {
        val name = byId(id)?.name
        update(ctx) { list -> list.filterNot { it.id == id } }
        GestureMap.update(ctx) { it.withoutCustom(id) }
        DebugLog.log("GESTURE", "recorded gesture deleted: ${name ?: id}")
    }

    fun newId(): String = "c" + java.lang.Long.toString(System.currentTimeMillis(), 36) +
        java.lang.Integer.toString((Math.random() * 1296).toInt(), 36)
}
