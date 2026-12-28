/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * What a gesture can do. Built-ins need no other code; [COMMAND] runs any phrase through the normal
 * command pipeline (FastParser → on-device LLM → RuleEngine), so every app/action is reachable
 * without hardcoding.
 *
 * @param screen acts on whatever app is in front (needs Skynet's Accessibility service)
 * @param rotary sensible for a knob (fires once per 15° step)
 */
enum class TargetType(val label: String, val screen: Boolean = false, val rotary: Boolean = false) {
    NONE("Do nothing"),
    SMART_NEXT("Next — smart (track / reel / page / swipe)", screen = true, rotary = true),
    SMART_PREVIOUS("Back — smart (Back, or previous track / reel / page)", screen = true, rotary = true),
    BACK("Back", screen = true),
    FORWARD("Forward — browser forward, else next (track / reel / page)", screen = true),
    HOME("Home", screen = true),
    RECENTS("Recent apps", screen = true),
    NOTIFICATIONS("Notification shade", screen = true),
    QUICK_SETTINGS("Quick settings", screen = true),
    SCROLL_DOWN("Scroll down / next reel (swipe screen up)", screen = true, rotary = true),
    SCROLL_UP("Scroll up / previous reel (swipe screen down)", screen = true, rotary = true),
    SWIPE_SCREEN_LEFT("Swipe screen left (next page)", screen = true, rotary = true),
    SWIPE_SCREEN_RIGHT("Swipe screen right (previous page)", screen = true, rotary = true),
    VOLUME_UP("Volume up", rotary = true),
    VOLUME_DOWN("Volume down", rotary = true),
    MUTE_TOGGLE("Mute / unmute"),
    MEDIA_PLAY_PAUSE("Media play / pause"),
    MEDIA_NEXT("Media next track", rotary = true),
    MEDIA_PREVIOUS("Media previous track", rotary = true),
    SCREENSHOT("Screenshot", screen = true),
    LOCK_SCREEN("Lock screen", screen = true),
    CONFIRM_PENDING("Confirm pending action"),
    CANCEL_PENDING("Cancel pending action"),
    DISARM("Disarm gestures"),
    /** FR-34 (opt-in): your fingertip drives a pointer until ✊. */
    AIR_CURSOR("Air cursor — point to move, pinch to tap", screen = true),
    STOP_GESTURES("Stop gesture mode"),
    COMMAND("Run a command…", screen = true),
}

data class GestureTarget(val type: TargetType, val command: String? = null) {
    val label: String get() = if (type == TargetType.COMMAND) "Run “${command.orEmpty()}”" else type.label

    fun encode(): String = if (type == TargetType.COMMAND) "COMMAND:${command.orEmpty()}" else type.name

    companion object {
        val NONE = GestureTarget(TargetType.NONE)
        fun of(t: TargetType) = GestureTarget(t)
        fun command(text: String) = GestureTarget(TargetType.COMMAND, text.trim())

        /** Unknown names (from a newer/older build) decode to null and are ignored. */
        fun decode(s: String): GestureTarget? {
            if (s.startsWith("COMMAND:")) return s.removePrefix("COMMAND:").trim().takeIf { it.isNotEmpty() }?.let(::command)
            return TargetType.entries.firstOrNull { it.name == s }?.takeIf { it != TargetType.COMMAND }?.let(::of)
        }
    }
}

/** Where a resolved mapping came from — per-app override beats global beats built-in default. */
enum class MapScope { APP, GLOBAL, DEFAULT }

data class Resolved(val target: GestureTarget, val scope: MapScope)

/**
 * Immutable (gesture, scope) → target table. Pure Kotlin: lookups are two hash-map reads, safe to
 * call per gesture from any thread; edits return a new instance (copy-on-write).
 */
class GestureMapping(
    val global: Map<GestureKind, GestureTarget> = emptyMap(),
    val apps: Map<String, Map<GestureKind, GestureTarget>> = emptyMap(),
    /** Recorded gestures (by [CustomGesture.id]) — same rules: app beats global; unset = do nothing. */
    val customGlobal: Map<String, GestureTarget> = emptyMap(),
    val customApps: Map<String, Map<String, GestureTarget>> = emptyMap(),
) {
    fun resolve(kind: GestureKind, pkg: String?): Resolved {
        if (pkg != null) apps[pkg]?.get(kind)?.let { return Resolved(it, MapScope.APP) }
        global[kind]?.let { return Resolved(it, MapScope.GLOBAL) }
        return Resolved(DEFAULTS[kind] ?: GestureTarget.NONE, MapScope.DEFAULT)
    }

    fun resolveCustom(id: String, pkg: String?): Resolved {
        if (pkg != null) customApps[pkg]?.get(id)?.let { return Resolved(it, MapScope.APP) }
        customGlobal[id]?.let { return Resolved(it, MapScope.GLOBAL) }
        return Resolved(GestureTarget.NONE, MapScope.DEFAULT)
    }

    fun atCustom(pkg: String?, id: String): GestureTarget? = if (pkg == null) customGlobal[id] else customApps[pkg]?.get(id)

    fun withCustom(pkg: String?, id: String, target: GestureTarget?): GestureMapping {
        fun edit(m: Map<String, GestureTarget>) = if (target == null) m - id else m + (id to target)
        return if (pkg == null) GestureMapping(global, apps, edit(customGlobal), customApps)
        else {
            val next = edit(customApps[pkg].orEmpty())
            GestureMapping(global, apps, customGlobal, if (next.isEmpty()) customApps - pkg else customApps + (pkg to next))
        }
    }

    /** Forget a deleted recorded gesture everywhere. */
    fun withoutCustom(id: String): GestureMapping = GestureMapping(
        global, apps, customGlobal - id,
        customApps.mapValues { it.value - id }.filterValues { it.isNotEmpty() },
    )

    /** Every app that has its own choices (built-in or recorded gestures). */
    val appScopes: Set<String> get() = apps.keys + customApps.keys

    /** Explicit entry at a scope (null pkg = global), or null if that scope doesn't set it. */
    fun at(pkg: String?, kind: GestureKind): GestureTarget? = if (pkg == null) global[kind] else apps[pkg]?.get(kind)

    /** Set (or with a null [target], clear) one entry. Null [pkg] = global. */
    fun with(pkg: String?, kind: GestureKind, target: GestureTarget?): GestureMapping {
        fun edit(m: Map<GestureKind, GestureTarget>) = if (target == null) m - kind else m + (kind to target)
        return if (pkg == null) GestureMapping(edit(global), apps, customGlobal, customApps)
        else {
            val next = edit(apps[pkg].orEmpty())
            GestureMapping(global, if (next.isEmpty()) apps - pkg else apps + (pkg to next), customGlobal, customApps)
        }
    }

    /** Drop every entry at a scope (null pkg = global). */
    fun resetScope(pkg: String?): GestureMapping =
        if (pkg == null) GestureMapping(emptyMap(), apps, emptyMap(), customApps)
        else GestureMapping(global, apps - pkg, customGlobal, customApps - pkg)

    /** Every command phrase in use (for pre-analysis). */
    fun commands(): Set<String> =
        (global.values + apps.values.flatMap { it.values } + customGlobal.values + customApps.values.flatMap { it.values }).mapNotNull { if (it.type == TargetType.COMMAND) it.command else null }.toSet()

    fun toJson(): String = buildJsonObject {
        put("v", JsonPrimitive(1))
        put("global", encodeMap(global))
        put("apps", buildJsonObject { apps.forEach { (pkg, m) -> put(pkg, encodeMap(m)) } })
        if (customGlobal.isNotEmpty()) put("custom", encodeCustom(customGlobal))
        if (customApps.isNotEmpty()) put("customApps", buildJsonObject { customApps.forEach { (pkg, m) -> put(pkg, encodeCustom(m)) } })
    }.toString()

    override fun equals(other: Any?) = other is GestureMapping && other.global == global && other.apps == apps &&
        other.customGlobal == customGlobal && other.customApps == customApps
    override fun hashCode() = ((global.hashCode() * 31 + apps.hashCode()) * 31 + customGlobal.hashCode()) * 31 + customApps.hashCode()

    companion object {
        /**
         * Built-in defaults. Swipes follow how you see your hand move: LEFT = go back (Back, or the
         * previous track / reel / page in media, feed and pager apps), RIGHT = go forward (browser
         * forward, or the next track / reel / page). Air circles turn the volume like a dial.
         */
        val DEFAULTS: Map<GestureKind, GestureTarget> = mapOf(
            GestureKind.SWIPE_LEFT to GestureTarget.of(TargetType.SMART_PREVIOUS),
            GestureKind.SWIPE_RIGHT to GestureTarget.of(TargetType.FORWARD),
            GestureKind.SWIPE_UP to GestureTarget.of(TargetType.SCROLL_DOWN),
            GestureKind.SWIPE_DOWN to GestureTarget.of(TargetType.SCROLL_UP),
            GestureKind.KNOB_CW to GestureTarget.of(TargetType.VOLUME_UP),
            GestureKind.KNOB_CCW to GestureTarget.of(TargetType.VOLUME_DOWN),
            GestureKind.CIRCLE_CW to GestureTarget.of(TargetType.VOLUME_UP),
            GestureKind.CIRCLE_CCW to GestureTarget.of(TargetType.VOLUME_DOWN),
            GestureKind.PINCH to GestureTarget.of(TargetType.MEDIA_PLAY_PAUSE),
            GestureKind.POINT to GestureTarget.NONE,
            GestureKind.V_SIGN to GestureTarget.of(TargetType.SCREENSHOT),
            GestureKind.THUMBS_UP to GestureTarget.of(TargetType.CONFIRM_PENDING),
            GestureKind.THUMBS_DOWN to GestureTarget.of(TargetType.CANCEL_PENDING),
            GestureKind.FIST to GestureTarget.of(TargetType.STOP_GESTURES),
        )

        private fun encodeMap(m: Map<GestureKind, GestureTarget>): JsonObject =
            buildJsonObject { m.forEach { (k, t) -> put(k.name, JsonPrimitive(t.encode())) } }

        private fun encodeCustom(m: Map<String, GestureTarget>): JsonObject =
            buildJsonObject { m.forEach { (k, t) -> put(k, JsonPrimitive(t.encode())) } }

        private fun decodeCustom(o: JsonObject?): Map<String, GestureTarget> = buildMap {
            o?.forEach { (k, v) -> runCatching { GestureTarget.decode(v.jsonPrimitive.content) }.getOrNull()?.let { put(k, it) } }
        }

        private fun decodeMap(o: JsonObject?): Map<GestureKind, GestureTarget> {
            if (o == null) return emptyMap()
            return buildMap {
                o.forEach { (k, v) ->
                    val kind = GestureKind.entries.firstOrNull { it.name == k } ?: return@forEach
                    val t = runCatching { GestureTarget.decode(v.jsonPrimitive.content) }.getOrNull() ?: return@forEach
                    put(kind, t)
                }
            }
        }

        /** Tolerant: corrupt or unknown content yields defaults rather than a crash. */
        fun fromJson(s: String?): GestureMapping {
            if (s.isNullOrBlank()) return GestureMapping()
            return runCatching {
                val root = Json.parseToJsonElement(s).jsonObject
                val apps = (root["apps"] as? JsonObject)?.mapNotNull { (pkg, m) ->
                    decodeMap(m as? JsonObject).takeIf { it.isNotEmpty() }?.let { pkg to it }
                }?.toMap().orEmpty()
                val customApps = (root["customApps"] as? JsonObject)?.mapNotNull { (pkg, m) ->
                    decodeCustom(m as? JsonObject).takeIf { it.isNotEmpty() }?.let { pkg to it }
                }?.toMap().orEmpty()
                GestureMapping(decodeMap(root["global"] as? JsonObject), apps, decodeCustom(root["custom"] as? JsonObject), customApps)
            }.getOrElse { GestureMapping() }
        }
    }
}
