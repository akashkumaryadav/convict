/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Kinds of phone resource Skynet can hold. [budgetMs] is how long one handle may normally be held
 * before the leak check reports it (null = no limit, e.g. the AI model is resident by design).
 */
enum class ResKind(val budgetMs: Long?) {
    MIC(2 * 60_000L),
    CAMERA(30 * 60_000L),
    AUDIO_FOCUS(10 * 60_000L),
    MODEL(null),
    WAKE_LOCK(60_000L),
    LOCATION(2 * 60_000L),
    SENSOR(null),
    /** A short-lived watcher that polls the system (banking mode's usage-events poll, ≤1 Hz, ≤30 min). */
    POLLER(31 * 60_000L),
    /** An overlay window held for a task (the agent session's touch watch). */
    OVERLAY(10 * 60_000L),
    /** Extra accessibility events while "watch me" records a demonstration (FR-40); at most 5 min. */
    SCREEN_EVENTS(5 * 60_000L),
}

/**
 * FR-25: one registry of everything Skynet holds (mic, camera, audio focus, AI model, wake locks,
 * location, sensors). Pure Kotlin, JVM-tested in ResourcesTest.
 *
 * Holders call [acquire] when they open something and [release] when they close it themselves.
 * The release callback passed to [acquire] is for *forced* release: [releaseAll] (stop button,
 * kill switch, memory/thermal pressure) and [endTask] (a task finished but left something open).
 * Callbacks run outside the lock, each at most once, and exceptions are swallowed and logged.
 *
 * Sticky handles belong to a service that the user switched on (wake-word mic, gesture camera):
 * a "stop" leaves them alone; the kill switch passes `includeSticky = true`.
 */
open class ResourceRegistry(
    private val clock: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
) {
    data class Handle(
        val token: Long,
        val kind: ResKind,
        val owner: String,
        val since: Long,
        val task: String?,
        val budgetMs: Long?,
        val sticky: Boolean,
    ) {
        fun heldFor(now: Long) = now - since
        fun overBudget(now: Long) = budgetMs != null && heldFor(now) > budgetMs
    }

    private class Entry(val handle: Handle, val onRelease: () -> Unit)

    /**
     * FR-43: told about every hold and every poll, so battery accounting ([PowerLedger]) derives from this
     * one registry instead of calls sprinkled through every feature. Called outside the lock; must be cheap.
     */
    interface Observer {
        fun onAcquire(h: Handle) {}
        fun onRelease(h: Handle, at: Long) {}
        /** A holder woke up to poll or check something ([Slot.tick]). */
        fun onTick(kind: ResKind, owner: String) {}
    }

    @Volatile var observer: Observer? = null

    private val lock = Any()
    private val entries = LinkedHashMap<Long, Entry>()
    private val reported = HashSet<Long>()
    private var nextToken = 1L

    private val _held = MutableStateFlow<List<Handle>>(emptyList())
    /** Snapshot of what is held right now (Debug → "Held resources"). */
    val held: StateFlow<List<Handle>> = _held.asStateFlow()

    /** @return a token for [release]. */
    fun acquire(
        kind: ResKind,
        owner: String,
        task: String? = null,
        budgetMs: Long? = kind.budgetMs,
        sticky: Boolean = false,
        onRelease: () -> Unit = {},
    ): Long {
        val h = synchronized(lock) {
            val token = nextToken++
            val h = Handle(token, kind, owner, clock(), task, budgetMs, sticky)
            entries[token] = Entry(h, onRelease)
            publish()
            h
        }
        observer?.onAcquire(h)
        return h.token
    }

    /** The holder closed it itself. Its callback is not called. Safe to call twice. */
    fun release(token: Long): Boolean {
        val removed = synchronized(lock) {
            val e = entries.remove(token)
            if (e != null) { reported -= token; publish() }
            e
        } ?: return false
        observer?.onRelease(removed.handle, clock())
        return true
    }

    /** A holder polled / woke up once (counted per feature in Debug → Battery). */
    fun tick(kind: ResKind, owner: String) { observer?.onTick(kind, owner) }

    fun isHeld(token: Long): Boolean = synchronized(lock) { token in entries }

    /**
     * Force-release every handle (except sticky service handles unless [includeSticky]).
     * This is the hook for the stop control: `Resources.releaseAll("stop")`.
     * @return how many handles were released.
     */
    fun releaseAll(reason: String, includeSticky: Boolean = false): Int =
        forceRelease(reason) { includeSticky || !it.sticky }.size

    /**
     * A task ended. Anything it still holds is a leak: logged, then force-released.
     * @return the handles the task left behind.
     */
    fun endTask(task: String): List<Handle> {
        val left = forceRelease("task $task ended") { it.task == task }
        left.forEach { log("leak: ${describe(it)} still held when task $task ended") }
        return left
    }

    /** Handles held longer than their budget (nothing is released). */
    fun leaks(): List<Handle> {
        val now = clock()
        return synchronized(lock) { entries.values.map { it.handle }.filter { it.overBudget(now) } }
    }

    /** [leaks], logging each one the first time it is seen. Call periodically. */
    fun checkLeaks(): List<Handle> {
        val found = leaks()
        val fresh = synchronized(lock) { found.filter { reported.add(it.token) } }
        val now = clock()
        fresh.forEach { log("leak: ${describe(it)} held ${duration(it.heldFor(now))} (budget ${duration(it.budgetMs ?: 0)})") }
        return found
    }

    /** One line per handle, e.g. "MIC · wake word · 1m 5s"; "nothing held" when empty. */
    fun summary(): String {
        val now = clock()
        val all = held.value
        if (all.isEmpty()) return "nothing held"
        return all.joinToString("\n") { "${it.kind} · ${it.owner} · ${duration(it.heldFor(now))}" }
    }

    /** A holder's single handle of one kind: acquire once, release once, re-acquire after a forced release. */
    fun slot(kind: ResKind, owner: String): Slot = Slot(this, kind, owner)

    class Slot internal constructor(private val reg: ResourceRegistry, private val kind: ResKind, private val owner: String) {
        @Volatile private var token: Long? = null
        val held: Boolean get() = token?.let(reg::isHeld) == true

        @Synchronized
        fun acquire(task: String? = null, budgetMs: Long? = kind.budgetMs, sticky: Boolean = false, onRelease: () -> Unit = {}) {
            if (held) return
            token = reg.acquire(kind, owner, task, budgetMs, sticky, onRelease)
        }

        @Synchronized
        fun release() {
            token?.let(reg::release)
            token = null
        }

        /** One poll / wake-up by this holder (FR-43). */
        fun tick() = reg.tick(kind, owner)
    }

    private fun forceRelease(reason: String, which: (Handle) -> Boolean): List<Handle> {
        val taken = synchronized(lock) {
            val pick = entries.values.filter { which(it.handle) }
            pick.forEach { entries.remove(it.handle.token); reported -= it.handle.token }
            if (pick.isNotEmpty()) publish()
            pick
        }
        val at = clock()
        taken.forEach { e -> observer?.onRelease(e.handle, at) }
        taken.forEach { e ->
            runCatching { e.onRelease() }
                .onFailure { log("release ${describe(e.handle)} failed ($reason): ${it.message}") }
        }
        if (taken.isNotEmpty()) log("released ${taken.size} ($reason): ${taken.joinToString { describe(it.handle) }}")
        return taken.map { it.handle }
    }

    private fun publish() { _held.value = entries.values.map { it.handle } }

    private fun describe(h: Handle) = "${h.kind}/${h.owner}"

    companion object {
        fun duration(ms: Long): String {
            val s = ms / 1000
            return when {
                s < 60 -> "${s}s"
                s < 3600 -> "${s / 60}m ${s % 60}s"
                else -> "${s / 3600}h ${(s % 3600) / 60}m"
            }
        }
    }
}

/**
 * The app-wide registry. Logs to Debug → Log under "RES".
 * Stop control: `Resources.releaseAll("stop")`. Kill switch: `Resources.releaseAll("kill switch", includeSticky = true)`.
 */
object Resources : ResourceRegistry(log = { DebugLog.log("RES", it) }) {
    /** Task id for one voice conversation (mic per listen + audio focus). */
    const val TASK_VOICE = "voice"
}
