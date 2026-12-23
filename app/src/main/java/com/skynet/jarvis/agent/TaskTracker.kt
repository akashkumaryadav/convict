/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.agent

import com.skynet.jarvis.core.Lang
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

enum class StepState { PENDING, RUNNING, DONE, FAILED, SKIPPED }

enum class Phase {
    LISTENING, WORKING, YOUR_TURN, DONE, FAILED, CANCELLED;

    val terminal: Boolean get() = this == DONE || this == FAILED || this == CANCELLED
}

data class TaskStep(val label: String, val state: StepState = StepState.PENDING, val reason: String? = null)

/** A question waiting for "yes" / "no" — answered by voice, the card, or the notification (first one wins). */
data class Confirmation(val id: Int, val question: String, val confirmLabel: String, val cancelLabel: String)

data class TaskState(
    val id: Int,
    val title: String,
    val phase: Phase,
    val steps: List<TaskStep> = emptyList(),
    /** One muted line under the steps ("On screen: tap “Search” (2/3)", "Unlock to continue"). */
    val detail: String? = null,
    val confirmation: Confirmation? = null,
    /** What Skynet heard (lock-screen panel). */
    val transcript: String? = null,
    /** What Skynet answered (shown when done). */
    val reply: String? = null,
    /** Worth a floating card / ongoing notification (not for instant volume/torch/scroll). */
    val showCard: Boolean = false,
) {
    val doneCount: Int get() = steps.count { it.state == StepState.DONE }
    val runningIndex: Int get() = steps.indexOfFirst { it.state == StepState.RUNNING }
}

/** Everything the task card, lock-screen panel and notification draw from. */
data class AgentState(
    val task: TaskState? = null,
    /** A voice conversation is in progress (the lock-screen panel stays while this is true). */
    val sessionActive: Boolean = false,
)

/**
 * The single source of truth for "what is Skynet doing right now". Fed by the real execution path
 * (VoiceSession → CommandRouter → chain steps / ScreenAgent plan); drawn by the floating task card,
 * the lock-screen panel and the ongoing notification. Pure Kotlin (unit-tested); thread-safe.
 */
class TaskTracker {
    private val _state = MutableStateFlow(AgentState())
    val state: StateFlow<AgentState> = _state.asStateFlow()

    private val ids = AtomicInteger(0)
    private val confirmIds = AtomicInteger(0)
    private val lock = Any()
    private var pending: Pair<Int, CompletableDeferred<Boolean>>? = null
    private var canceller: (() -> Unit)? = null

    /** ScreenAgent's plan either IS the task's step list, or (inside a longer chain) only fills the detail line. */
    private var subPlan: List<String>? = null

    val current: TaskState? get() = _state.value.task

    // ── voice session ──

    fun sessionStarted() {
        sessionFirstId = ids.get() + 1
        beforeListening = null
        _state.update { it.copy(sessionActive = true) }
    }

    /** First task id of the current conversation (older results are never brought back). */
    @Volatile private var sessionFirstId = Int.MAX_VALUE

    fun sessionEnded() = _state.update { s ->
        // A "listening" turn with nothing heard gives way to the task before it (its result stays readable).
        s.copy(sessionActive = false, task = s.task?.let { if (it.phase == Phase.LISTENING) beforeListening else it })
    }

    /** The finished task that was on screen when a follow-up turn started listening. */
    @Volatile private var beforeListening: TaskState? = null

    /** The mic opened for a command. */
    fun listening(): Int {
        val id = ids.incrementAndGet()
        subPlan = null
        _state.update {
            beforeListening = it.task?.takeIf { t -> t.phase.terminal && t.id >= sessionFirstId }
            it.copy(task = TaskState(id, "Listening…", Phase.LISTENING))
        }
        return id
    }

    fun heard(text: String) = mutate(Phase.LISTENING) { it.copy(transcript = text, title = titleOf(text)) }

    /** Nothing was heard: drop the listening task (the previous result, if any, comes back). */
    fun idle() = _state.update { s -> s.copy(task = s.task?.let { if (it.phase == Phase.LISTENING) beforeListening else it }) }

    // ── task lifecycle ──

    /**
     * A command was understood and is about to run. Continues the "listening" task of the same
     * voice turn (keeps the transcript), else starts a new one.
     */
    fun begin(title: String, steps: List<String>, showCard: Boolean): Int {
        subPlan = null
        var id = 0
        _state.update { s ->
            val prev = s.task?.takeIf { it.phase == Phase.LISTENING }
            id = prev?.id ?: ids.incrementAndGet()
            s.copy(task = TaskState(
                id = id, title = titleOf(title), phase = Phase.WORKING, steps = steps.map { TaskStep(it) },
                transcript = prev?.transcript, showCard = showCard,
            ))
        }
        return id
    }

    fun stepRunning(i: Int) = setStep(i, StepState.RUNNING)
    fun stepDone(i: Int) = setStep(i, StepState.DONE)

    /** A step failed: it shows the reason; every step after it is skipped. */
    fun stepFailed(i: Int, reason: String?) = mutateActive { t ->
        t.copy(steps = t.steps.mapIndexed { k, s ->
            when {
                k == i -> s.copy(state = StepState.FAILED, reason = reason?.takeIf { it.isNotBlank() })
                k > i && s.state == StepState.PENDING -> s.copy(state = StepState.SKIPPED)
                else -> s
            }
        })
    }

    /**
     * The (single-action) command failed as a whole: marks the running step failed with [reason],
     * unless a step already failed (e.g. ScreenAgent's planned step, with its own reason).
     */
    fun failCurrent(reason: String?) = mutateActive { t ->
        if (t.steps.any { it.state == StepState.FAILED }) return@mutateActive t
        val i = t.runningIndex.takeIf { it >= 0 } ?: t.steps.indexOfFirst { it.state == StepState.PENDING }
        if (i < 0) t else t.copy(steps = t.steps.mapIndexed { k, s ->
            when {
                k == i -> s.copy(state = StepState.FAILED, reason = reason?.takeIf { r -> r.isNotBlank() })
                k > i && s.state == StepState.PENDING -> s.copy(state = StepState.SKIPPED)
                else -> s
            }
        })
    }

    fun detail(text: String?) = mutateActive { it.copy(detail = text) }

    /** Make an already-running task visible (e.g. it turned out to need a confirmation). */
    fun showCard() = mutateActive { it.copy(showCard = true) }

    /**
     * ScreenAgent planned [labels]. If the task is just this one screen goal (or no task is running),
     * the plan becomes the step list; inside a longer chain it is shown on the detail line.
     */
    fun plan(goal: String, labels: List<String>) {
        val t = current
        if (t == null || t.phase.terminal || t.phase == Phase.LISTENING) {
            begin(goal, labels, showCard = true)
            subPlan = null
            return
        }
        if (t.steps.size <= 1) {
            subPlan = null
            mutateActive { it.copy(steps = labels.map { l -> TaskStep(l) }, showCard = true) }
        } else {
            subPlan = labels
        }
    }

    /** Progress of planned step [k] (see [plan]). */
    fun planStep(k: Int, state: StepState, reason: String? = null) {
        val sub = subPlan
        if (sub == null) {
            if (state == StepState.FAILED) stepFailed(k, reason) else setStep(k, state)
        } else {
            val label = sub.getOrNull(k) ?: return
            detail(when (state) {
                StepState.FAILED -> "On screen: $label didn't work"
                else -> "On screen: $label (${k + 1}/${sub.size})"
            })
        }
    }

    /** ScreenAgent's open-ended (model-driven) steps: appended as they happen. Returns the step index. */
    fun addStep(label: String): Int {
        var idx = -1
        if (subPlan != null) { detail("On screen: $label"); return -1 }
        mutateActive { t ->
            idx = t.steps.size
            t.copy(steps = t.steps + TaskStep(label, StepState.RUNNING))
        }
        return idx
    }

    /** The command finished. A cancelled task stays cancelled. */
    fun finish(reply: String?, ok: Boolean) {
        synchronized(lock) { canceller = null }
        _state.update { s ->
            val t = s.task ?: return@update s
            if (t.phase.terminal) return@update s.copy(task = t.copy(reply = t.reply ?: reply))
            val phase = if (ok) Phase.DONE else Phase.FAILED
            s.copy(task = t.copy(
                phase = phase, reply = reply?.takeIf { it.isNotBlank() }, confirmation = null,
                steps = t.steps.map {
                    when {
                        it.state == StepState.RUNNING -> it.copy(state = if (ok) StepState.DONE else StepState.FAILED)
                        it.state == StepState.PENDING && ok -> it.copy(state = StepState.DONE)
                        it.state == StepState.PENDING -> it.copy(state = StepState.SKIPPED)
                        else -> it
                    }
                },
            ))
        }
    }

    /** Who to call when the user taps Cancel while the task runs (CommandRouter registers its job). */
    fun setCanceller(block: (() -> Unit)?) = synchronized(lock) { canceller = block }

    /**
     * Cancel button (card / notification). Resolves a pending confirmation as "no" and stops the
     * running job. [taskId] guards against a stale button from an earlier task. Returns true if it acted.
     */
    fun cancel(taskId: Int? = null): Boolean {
        val t = current ?: return false
        if (taskId != null && taskId != t.id) return false
        if (t.phase.terminal) return false
        val (p, c) = synchronized(lock) { (pending.also { pending = null }) to (canceller.also { canceller = null }) }
        _state.update { s ->
            val cur = s.task ?: return@update s
            if (cur.id != t.id || cur.phase.terminal) return@update s
            s.copy(task = cur.copy(
                phase = Phase.CANCELLED, confirmation = null,
                steps = cur.steps.map {
                    if (it.state == StepState.RUNNING || it.state == StepState.PENDING) it.copy(state = StepState.SKIPPED) else it
                },
            ))
        }
        p?.second?.complete(false)
        runCatching { c?.invoke() }
        return true
    }

    /** Hides everything (kill switch). */
    fun clear() {
        val p = synchronized(lock) { pending.also { pending = null; canceller = null } }
        p?.second?.complete(false)
        _state.value = AgentState()
    }

    // ── confirmation ("your turn") ──

    /**
     * Asks [question] and waits for the answer from whichever comes first: [voice] (returns what was
     * said; yes/no decided by [Lang.isYes]), the card's buttons or the notification's actions
     * ([resolve]). The loser is cancelled. If the voice side heard nothing, the buttons stay up for
     * [graceMs] more before it counts as "no".
     */
    suspend fun confirm(
        question: String, confirmLabel: String = "Yes", cancelLabel: String = "Cancel",
        graceMs: Long = 0, voice: (suspend () -> String?)?,
    ): Boolean {
        val cid = confirmIds.incrementAndGet()
        val d = CompletableDeferred<Boolean>()
        synchronized(lock) { pending?.second?.complete(false); pending = cid to d }
        val had = current
        if (had == null || had.phase.terminal || had.phase == Phase.LISTENING) begin(question, emptyList(), showCard = true)
        _state.update { s ->
            val t = s.task ?: return@update s
            s.copy(task = t.copy(phase = Phase.YOUR_TURN, showCard = true,
                confirmation = Confirmation(cid, question, confirmLabel, cancelLabel)))
        }
        val yes = try {
            coroutineScope {
                val voiceJob = voice?.let { ask ->
                    launch {
                        val said = ask()
                        if (said.isNullOrBlank() && graceMs > 0) {
                            if (withTimeoutOrNull(graceMs) { d.await() } == null) d.complete(false)
                        } else {
                            d.complete(Lang.isYes(said))
                        }
                    }
                }
                try { d.await() } finally { voiceJob?.cancel() }
            }
        } finally {
            synchronized(lock) { if (pending?.first == cid) pending = null }
        }
        _state.update { s ->
            val t = s.task ?: return@update s
            if (t.confirmation?.id != cid) return@update s
            if (t.phase != Phase.YOUR_TURN) return@update s.copy(task = t.copy(confirmation = null))
            s.copy(task = t.copy(confirmation = null, phase = if (yes) Phase.WORKING else Phase.CANCELLED,
                steps = if (yes) t.steps else t.steps.map { if (it.state == StepState.PENDING) it.copy(state = StepState.SKIPPED) else it }))
        }
        return yes
    }

    /** Card / notification button. Returns true if this answer won (the confirmation was still open). */
    fun resolve(confirmationId: Int, yes: Boolean): Boolean {
        val d = synchronized(lock) { pending?.takeIf { it.first == confirmationId }?.second } ?: return false
        return d.complete(yes)
    }

    // ── internals ──

    private fun setStep(i: Int, st: StepState) = mutateActive { t ->
        if (i !in t.steps.indices) t else t.copy(steps = t.steps.mapIndexed { k, s -> if (k == i) s.copy(state = st) else s })
    }

    /** Changes the task only while it is still running (terminal tasks are frozen). */
    private fun mutateActive(f: (TaskState) -> TaskState) = _state.update { s ->
        val t = s.task ?: return@update s
        if (t.phase.terminal || t.phase == Phase.LISTENING) s else s.copy(task = f(t))
    }

    private fun mutate(only: Phase, f: (TaskState) -> TaskState) = _state.update { s ->
        val t = s.task ?: return@update s
        if (t.phase != only) s else s.copy(task = f(t))
    }

    companion object {
        /** The process-wide tracker (CommandRouter, ScreenAgent, VoiceSession, the UI). */
        val shared = TaskTracker()

        fun titleOf(text: String): String =
            text.trim().replace(Regex("\\s+"), " ").replaceFirstChar { it.uppercase() }.let {
                if (it.length > 64) it.take(62).trimEnd() + "…" else it
            }
    }
}
