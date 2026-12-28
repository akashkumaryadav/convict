/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.safety

import com.skynet.jarvis.core.ResKind
import com.skynet.jarvis.core.ResourceRegistry
import com.skynet.jarvis.exec.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One app-switch event from UsageStatsManager, reduced to what [UsageDecider] needs. */
data class UsageEv(val pkg: String, val kind: Kind, val time: Long) {
    enum class Kind { RESUMED, PAUSED, STOPPED }
}

/** Pure: is a protected app still in front, judging by the usage events since Skynet stepped aside? */
object UsageDecider {
    sealed interface Verdict {
        /** A protected app is (or is about to be) in front; [pkg] null = not seen yet. */
        data class InFront(val pkg: String?) : Verdict
        data object Left : Verdict
    }

    /** Short-lived system screens over the app (permission dialogs, chooser, account picker): not leaving. */
    val TRANSIENT = setOf(
        "android", "com.android.systemui", "com.android.intentresolver", "com.google.android.intentresolver",
        "com.google.android.permissioncontroller", "com.android.permissioncontroller",
        "com.google.android.packageinstaller", "com.android.packageinstaller", "com.google.android.gms",
    )

    /** How long a protected app may take to appear after Skynet stepped aside for it (e.g. a cancelled chooser). */
    const val NEVER_SHOWN_MS = 10_000L

    /**
     * Left = another, non-protected, non-transient app came to the front after the last protected one.
     * A protected app pausing or stopping alone (screen off, a dialog) is not leaving: nothing else came up.
     */
    fun verdict(events: List<UsageEv>, protection: AppProtection, asideAt: Long, now: Long): Verdict {
        val resumes = events.filter { it.kind == UsageEv.Kind.RESUMED && it.pkg !in TRANSIENT }.sortedBy { it.time }
        val lastProtected = resumes.lastOrNull { protection.isProtected(it.pkg) }
            ?: return if (now - asideAt > NEVER_SHOWN_MS) Verdict.Left else Verdict.InFront(null)
        return if (resumes.any { it.time > lastProtected.time && !protection.isProtected(it.pkg) }) Verdict.Left
        else Verdict.InFront(lastProtected.pkg)
    }
}

/**
 * FR-28 / FR-29: Skynet genuinely turns its accessibility service off while a protected (banking / UPI)
 * app is in front, and back on afterwards. Nothing is hidden: the protected app sees the true state.
 *
 *   ACTIVE ──stepAside(pkg)──▶ STEPPING_ASIDE ──off (≤800 ms)──▶ ASIDE ──app left (2 polls)──▶ RETURNING ──▶ ACTIVE
 *
 * While ASIDE a usage-events poll runs at ≤1 Hz for at most 30 min (registered with [ResourceRegistry]
 * as a sticky POLLER: the kill switch releases it). Without usage access there is no poll and one
 * "Turn back on" notice is posted at once; without the re-enable grant the notice is posted when the
 * app leaves. Nothing runs while ACTIVE (zero idle cost). Pure: Android lives behind [Port].
 */
class StepAside(
    private val port: Port,
    private val protection: AppProtection,
    private val clock: Clock,
    private val scope: CoroutineScope,
    resources: ResourceRegistry,
    private val config: Config = Config(),
) {
    enum class State { ACTIVE, STEPPING_ASIDE, ASIDE, RETURNING }

    data class Config(
        val disableTimeoutMs: Long = 800,
        val checkEveryMs: Long = 40,
        val pollMs: Long = 1_000,
        val maxAsideMs: Long = 30 * 60_000L,
        /** Consecutive "left" polls before coming back (a quick look at Recents is not leaving). */
        val leftPolls: Int = 2,
        val returnTimeoutMs: Long = 4_000,
        /** Usage events are read from a little before stepping aside (the app's own resume). */
        val lookbackMs: Long = 5_000,
    )

    /** The phone. Every call is cheap and never throws. */
    interface Port {
        /** Android reports Skynet's accessibility service as enabled (what other apps see). */
        fun serviceOn(): Boolean
        /** The clean way off (AccessibilityService.disableSelf); false if it couldn't be asked. */
        fun disableSelf(): Boolean
        /** WRITE_SECURE_SETTINGS was granted over adb. */
        fun canReEnable(): Boolean
        fun reEnable(): Boolean
        /** Usage access (PACKAGE_USAGE_STATS) is allowed. */
        fun hasUsageAccess(): Boolean
        /** App-switch events since [sinceMs] ([Clock] time); null without usage access. */
        fun usageEvents(sinceMs: Long): List<UsageEv>?
        /** The one "Skynet paused for BHIM · Turn back on" notice. */
        fun notifyPaused(app: String, canReEnable: Boolean)
        fun clearPausedNotice()
        /** Audit log, category Accessibility. */
        fun audit(what: String)
    }

    private val lock = Mutex()
    private val slot = resources.slot(ResKind.POLLER, "banking mode")

    @Volatile var state: State = State.ACTIVE
        private set
    /** The protected app Skynet stepped aside for (the one believed in front), or null. */
    @Volatile var asideFor: String? = null
        private set
    @Volatile private var asideAt = 0L
    @Volatile private var noticePosted = false
    @Volatile private var pauseNoticeTaken = false
    @Volatile private var watch: Job? = null

    /** A usage poll is running. */
    val watching: Boolean get() = watch?.isActive == true

    /** Skynet is holding its accessibility service off for a protected app. */
    val holdingOff: Boolean get() = state != State.ACTIVE

    /**
     * Turn accessibility off before [pkg] comes up. Returns once Android reports it off (true), or after
     * [Config.disableTimeoutMs] (false). Already aside: just notes the new app.
     */
    suspend fun stepAside(pkg: String): Boolean = lock.withLock {
        if (state == State.ASIDE || state == State.STEPPING_ASIDE) { asideFor = pkg; return true }
        if (!port.serviceOn()) return true
        stopWatch()
        state = State.STEPPING_ASIDE
        asideFor = pkg
        noticePosted = false
        pauseNoticeTaken = false
        val t0 = clock.now()
        port.disableSelf()
        while (port.serviceOn() && clock.now() - t0 < config.disableTimeoutMs) clock.sleep(config.checkEveryMs)
        val off = !port.serviceOn()
        val took = clock.now() - t0
        port.audit(if (off) "Stepped aside for ${protection.label(pkg)}: accessibility off (${took} ms)"
            else "Stepped aside for ${protection.label(pkg)}: Android hadn't confirmed after ${took} ms")
        state = State.ASIDE
        asideAt = clock.now()
        startWatch()
        off
    }

    /** Our service saw a protected app come to the front: step aside at once. */
    fun onProtectedForeground(pkg: String) {
        if (state == State.ACTIVE) scope.launch { stepAside(pkg) } else asideFor = pkg
    }

    /** The service connected (re-enabled by us or by the owner): the episode is over. */
    fun onServiceConnected() {
        if (state == State.STEPPING_ASIDE) return
        if (state != State.RETURNING) stopWatch()
        if (state != State.ACTIVE) port.audit("Accessibility back on")
        state = State.ACTIVE
        asideFor = null
        port.clearPausedNotice()
    }

    /** The owner tapped "Turn back on". False without the grant (the caller opens Settings instead). */
    suspend fun returnNow(): Boolean {
        if (!port.canReEnable()) return false
        stopWatch()
        return comeBack("you asked")
    }

    /** "Gestures paused while BHIM is open", once per episode; null otherwise. */
    fun takePauseNotice(): String? {
        if (!holdingOff || pauseNoticeTaken) return null
        pauseNoticeTaken = true
        return "Gestures paused while ${asideFor?.let(protection::label) ?: "a banking app"} is open"
    }

    /** Test hook: wait for the usage poll to end. */
    suspend fun awaitWatch() { watch?.join() }

    private fun startWatch() {
        if (!port.hasUsageAccess()) { notifyOnce(); return } // no usage access: no poll at all
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { poll() }
        watch = job
        slot.acquire(sticky = true) { job.cancel(); notifyOnce() }
        job.invokeOnCompletion { if (watch === job) slot.release() }
        job.start()
    }

    private fun stopWatch() {
        watch?.cancel()
        watch = null
        slot.release()
    }

    private suspend fun poll() {
        var lefts = 0
        while (clock.now() - asideAt < config.maxAsideMs) {
            clock.sleep(config.pollMs)
            if (state != State.ASIDE) return
            slot.tick() // FR-43: one poll, counted per feature in Debug → Battery
            val events = port.usageEvents(asideAt - config.lookbackMs) ?: run { notifyOnce(); return }
            when (val v = UsageDecider.verdict(events, protection, asideAt, clock.now())) {
                UsageDecider.Verdict.Left -> if (++lefts >= config.leftPolls) { comeBack("${label()} left the screen"); return }
                is UsageDecider.Verdict.InFront -> { lefts = 0; v.pkg?.let { asideFor = it } }
            }
        }
        port.audit("Banking mode: still paused after ${config.maxAsideMs / 60_000} min, stopped watching")
        notifyOnce()
    }

    private suspend fun comeBack(why: String): Boolean {
        val app = label()
        state = State.RETURNING
        port.audit("Coming back: $why")
        val back = port.canReEnable() && port.reEnable() && run {
            val t0 = clock.now()
            while (!port.serviceOn() && clock.now() - t0 < config.returnTimeoutMs) clock.sleep(config.checkEveryMs * 5)
            port.serviceOn()
        }
        if (back) {
            port.audit("Accessibility back on after $app")
            port.clearPausedNotice()
        } else {
            notifyOnce(app)
        }
        asideFor = null
        state = State.ACTIVE
        return back
    }

    private fun label() = asideFor?.let(protection::label) ?: "the banking app"

    private fun notifyOnce(app: String = label()) {
        if (noticePosted) return
        noticePosted = true
        port.notifyPaused(app, port.canReEnable())
    }
}
