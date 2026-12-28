/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

/** What the battery is spent on (FR-43), as shown in Setup → Battery and Debug → Battery. */
enum class PowerFeature(val label: String) {
    WAKE_WORD("Wake word mic"),
    VOICE_COMMAND("Voice command mic"),
    VOICE_ID("Voice ID"),
    GESTURE_CAMERA("Gesture camera"),
    LLM_MODEL("AI model loaded"),
    LLM_INFERENCE("AI model inference"),
    NEURAL_TTS("Neural voice"),
    AUDIO_FOCUS("Audio focus (ducking)"),
    BANKING_POLLER("Banking mode poller"),
    AGENT_SESSION("Agent session · cursor"),
    WATCH_ME("Watch me recorder"),
    LOCATION("Location fixes"),
    SENSORS("Motion sensors"),
    SUGGESTIONS("Suggestion & routine alarms"),
    OTHER("Other");

    companion object {
        /** DRY: every holder in [ResourceRegistry] maps to a feature by its kind and owner name. */
        fun of(kind: ResKind, owner: String): PowerFeature {
            val o = owner.lowercase()
            return when (kind) {
                ResKind.MIC -> when {
                    "wake" in o -> WAKE_WORD
                    "voice id" in o -> VOICE_ID
                    else -> VOICE_COMMAND
                }
                ResKind.MODEL -> when {
                    "voice id" in o -> VOICE_ID
                    "neural" in o || "tts" in o -> NEURAL_TTS
                    else -> LLM_MODEL
                }
                ResKind.CAMERA -> GESTURE_CAMERA
                ResKind.AUDIO_FOCUS -> AUDIO_FOCUS
                ResKind.POLLER -> BANKING_POLLER
                ResKind.OVERLAY -> AGENT_SESSION
                ResKind.SCREEN_EVENTS -> WATCH_ME
                ResKind.LOCATION -> LOCATION
                ResKind.SENSOR -> SENSORS
                ResKind.WAKE_LOCK -> OTHER
            }
        }
    }
}

/**
 * FR-43: per-feature battery accounting for the last 24 hours, in hourly buckets: active time (a resource
 * held, or a self-timed span such as one inference), starts (acquisitions) and polls / wake-ups.
 * Pure Kotlin, JVM-tested in PowerLedgerTest; persisted by [PowerLedgerStore] via [encode] / [decode].
 *
 * Fed from [ResourceRegistry] as its [ResourceRegistry.Observer] (every mic, camera, model, poller and
 * overlay hold is already registered there), plus [count] / [span] for things that hold nothing
 * (suggestion alarms, LLM inference time).
 */
class PowerLedger(private val clock: () -> Long = System::currentTimeMillis) : ResourceRegistry.Observer {

    data class Row(val feature: PowerFeature, val activeMs: Long, val starts: Int, val polls: Int) {
        val idle: Boolean get() = activeMs == 0L && starts == 0 && polls == 0
    }

    private class Bucket {
        val active = LongArray(N)
        val starts = IntArray(N)
        val polls = IntArray(N)
        fun empty() = active.all { it == 0L } && starts.all { it == 0 } && polls.all { it == 0 }
    }

    private class Open(val feature: PowerFeature, val since: Long)

    private val lock = Any()
    private val buckets = HashMap<Long, Bucket>()
    private val open = HashMap<Long, Open>()

    /** Called after every change (outside the lock), e.g. to schedule a save. */
    @Volatile var onChange: (() -> Unit)? = null

    // ── ResourceRegistry.Observer ──

    override fun onAcquire(h: ResourceRegistry.Handle) {
        val f = PowerFeature.of(h.kind, h.owner)
        synchronized(lock) {
            open[h.token] = Open(f, h.since)
            bucket(hour(h.since)).starts[f.ordinal]++
        }
        changed()
    }

    override fun onRelease(h: ResourceRegistry.Handle, at: Long) {
        synchronized(lock) {
            val o = open.remove(h.token) ?: return
            spread(o.feature, o.since, at)
        }
        changed()
    }

    override fun onTick(kind: ResKind, owner: String) = count(PowerFeature.of(kind, owner))

    // ── explicit ──

    /** [n] polls / wake-ups of [feature] now. */
    fun count(feature: PowerFeature, n: Int = 1) {
        synchronized(lock) { bucket(hour(clock())).polls[feature.ordinal] += n }
        changed()
    }

    /** A self-timed piece of work that just ended (one start, [ms] of active time). */
    fun span(feature: PowerFeature, ms: Long) {
        val now = clock()
        synchronized(lock) {
            bucket(hour(now)).starts[feature.ordinal]++
            spread(feature, now - ms.coerceAtLeast(0), now)
        }
        changed()
    }

    // ── reading ──

    /** One row per feature (all of them, in declaration order) for the last 24 hourly buckets, open holds up to now. */
    fun last24h(): List<Row> {
        val now = clock()
        val first = hour(now) - (HOURS - 1)
        return synchronized(lock) {
            val active = LongArray(N); val starts = IntArray(N); val polls = IntArray(N)
            for ((hr, b) in buckets) if (hr >= first) for (i in 0 until N) {
                active[i] += b.active[i]; starts[i] += b.starts[i]; polls[i] += b.polls[i]
            }
            for (o in open.values) active[o.feature.ordinal] += (now - maxOf(o.since, first * HOUR_MS)).coerceAtLeast(0)
            PowerFeature.entries.map { Row(it, active[it.ordinal], starts[it.ordinal], polls[it.ordinal]) }
        }
    }

    /** Active ms of [feature] per hour, oldest first, 24 values (closed spans only). */
    fun hourly(feature: PowerFeature): List<Long> {
        val cur = hour(clock())
        return synchronized(lock) { (cur - (HOURS - 1)..cur).map { buckets[it]?.active?.get(feature.ordinal) ?: 0L } }
    }

    /** Nothing is held and nothing was counted in the last 24 h. */
    fun idle(): Boolean = last24h().all { it.idle }

    /** "AI model inference · 1m 5s · 1 start" per busy feature; one line saying so when all are idle. */
    fun lines(): List<String> {
        val busy = last24h().filter { !it.idle }
        if (busy.isEmpty()) return listOf("Nothing used battery in the last 24 h.")
        return busy.map { r ->
            buildString {
                append(r.feature.label).append(" · ").append(ResourceRegistry.duration(r.activeMs))
                if (r.starts > 0) append(" · ").append(r.starts).append(if (r.starts == 1) " start" else " starts")
                if (r.polls > 0) append(" · ").append(r.polls).append(if (r.polls == 1) " poll" else " polls")
            }
        }
    }

    // ── persistence ──

    /** Snapshot for saving: open holds are included up to now (the live ledger is not changed). */
    fun encode(): String {
        val now = clock()
        val first = hour(now) - (HOURS - 1)
        return synchronized(lock) {
            val copy = HashMap<Long, Bucket>()
            for ((hr, b) in buckets) if (hr >= first) copy[hr] = Bucket().also {
                b.active.copyInto(it.active); b.starts.copyInto(it.starts); b.polls.copyInto(it.polls)
            }
            for (o in open.values) spreadInto(copy, o.feature, maxOf(o.since, first * HOUR_MS), now)
            buildString {
                append(VERSION).append('\n')
                for (hr in copy.keys.sorted()) {
                    val b = copy.getValue(hr)
                    for (f in PowerFeature.entries) {
                        val i = f.ordinal
                        if (b.active[i] == 0L && b.starts[i] == 0 && b.polls[i] == 0) continue
                        append(hr).append('|').append(f.name).append('|').append(b.active[i]).append('|')
                            .append(b.starts[i]).append('|').append(b.polls[i]).append('\n')
                    }
                }
            }
        }
    }

    private fun bucket(hr: Long): Bucket {
        buckets[hr]?.let { return it }
        prune(hr)
        return Bucket().also { buckets[hr] = it }
    }

    private fun prune(cur: Long) { buckets.keys.removeAll { it < cur - (HOURS - 1) } }

    private fun spread(f: PowerFeature, from: Long, to: Long) {
        prune(hour(clock()))
        spreadInto(buckets, f, maxOf(from, (hour(clock()) - (HOURS - 1)) * HOUR_MS), to)
    }

    private fun changed() { onChange?.invoke() }

    companion object {
        const val HOURS = 24
        const val HOUR_MS = 3_600_000L
        private const val VERSION = "power-ledger v1"
        private val N = PowerFeature.entries.size

        private fun hour(t: Long) = Math.floorDiv(t, HOUR_MS)

        /** Adds [from]..[to] to [into], split at hour boundaries. */
        private fun spreadInto(into: HashMap<Long, Bucket>, f: PowerFeature, from: Long, to: Long) {
            var t = from
            while (t < to) {
                val hr = hour(t)
                val end = minOf(to, (hr + 1) * HOUR_MS)
                into.getOrPut(hr) { Bucket() }.active[f.ordinal] += end - t
                t = end
            }
        }

        /** Reads [encode]'s output; unknown or malformed lines are skipped. */
        fun decode(text: String, clock: () -> Long = System::currentTimeMillis): PowerLedger {
            val l = PowerLedger(clock)
            val byName = PowerFeature.entries.associateBy { it.name }
            for (line in text.lineSequence()) {
                val p = line.split('|')
                if (p.size != 5) continue
                val hr = p[0].toLongOrNull() ?: continue
                val f = byName[p[1]] ?: continue
                val b = l.buckets.getOrPut(hr) { Bucket() }
                b.active[f.ordinal] += p[2].toLongOrNull() ?: 0
                b.starts[f.ordinal] += p[3].toIntOrNull() ?: 0
                b.polls[f.ordinal] += p[4].toIntOrNull() ?: 0
            }
            l.buckets.values.removeAll { it.empty() }
            return l
        }
    }
}
