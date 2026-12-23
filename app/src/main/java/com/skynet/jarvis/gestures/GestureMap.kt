/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import android.content.Context
import android.content.SharedPreferences
import com.skynet.jarvis.brain.Analysis
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.rules.Action
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide, persistent gesture map. Stored as one JSON string in its own SharedPreferences
 * file (not the main Room DB). Read once into memory; every lookup afterwards is a volatile read +
 * two hash lookups — no disk I/O on the gesture path. Writes are copy-on-write and saved with
 * apply() (async).
 */
object GestureMap {
    private const val FILE = "gesture_map"
    private const val KEY = "map_v1"

    @Volatile private var sp: SharedPreferences? = null
    private val state = MutableStateFlow(GestureMapping())
    val changes: StateFlow<GestureMapping> = state.asStateFlow()

    /** Loads once; cheap to call repeatedly. Call early (service/screen start) so the first gesture is instant. */
    fun load(ctx: Context): GestureMapping {
        if (sp == null) synchronized(this) {
            if (sp == null) {
                val prefs = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
                state.value = GestureMapping.fromJson(prefs.getString(KEY, null))
                sp = prefs
            }
        }
        return state.value
    }

    /** In-memory snapshot (call [load] once first; before that, defaults). */
    val current: GestureMapping get() = state.value

    fun resolve(kind: GestureKind, pkg: String?): Resolved = state.value.resolve(kind, pkg)

    @Synchronized
    fun update(ctx: Context, change: (GestureMapping) -> GestureMapping) {
        load(ctx)
        val next = change(state.value)
        if (next == state.value) return
        state.value = next
        sp?.edit()?.putString(KEY, next.toJson())?.apply()
        DebugLog.log("GESTURE", "map saved: ${next.global.size} global, ${next.appScopes.size} app override set(s), ${next.customGlobal.size} recorded")
    }

    fun set(ctx: Context, pkg: String?, kind: GestureKind, target: GestureTarget?) = update(ctx) { it.with(pkg, kind, target) }
    fun setCustom(ctx: Context, pkg: String?, id: String, target: GestureTarget?) = update(ctx) { it.withCustom(pkg, id, target) }
    fun resolveCustom(id: String, pkg: String?): Resolved = state.value.resolveCustom(id, pkg)
    fun resetScope(ctx: Context, pkg: String?) = update(ctx) { it.resetScope(pkg) }
    fun resetAll(ctx: Context) = update(ctx) { GestureMapping() }
}

/**
 * Understanding of command phrases bound to gestures, cached in memory so a gesture never waits
 * for the LLM twice. Fast-path phrases are instant anyway; LLM phrases are analysed when you save
 * them in the editor ([prepare]) so the first gesture is instant too.
 */
object GestureCommands {
    private val cache = ConcurrentHashMap<String, Analysis>()

    private fun key(text: String) = text.trim().lowercase()

    fun cached(text: String): Analysis? = cache[key(text)]

    suspend fun analyze(text: String): Analysis {
        cache[key(text)]?.let { return it }
        val a = JarvisApp.graph.router.analyze(text.trim())
        if (a.rule != null) cache[key(text)] = a
        return a
    }

    /** Pre-analyse (warm the cache). Returns the analysis for the editor to show. */
    suspend fun prepare(text: String): Analysis = analyze(text)

    /**
     * Must ask before running: anything the router would read back (sends/automations), plus calls,
     * payments and replies — things that go out in your name.
     */
    fun outbound(a: Analysis): Boolean = a.needsConfirmation || a.rule?.actions?.any {
        it is Action.Call || it is Action.Pay || it is Action.SendMessage || it is Action.Reply
    } == true
}
