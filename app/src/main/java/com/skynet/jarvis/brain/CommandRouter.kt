/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import com.skynet.jarvis.agent.LockPolicy
import com.skynet.jarvis.agent.TaskLabels
import com.skynet.jarvis.agent.TaskTracker
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Lang
import com.skynet.jarvis.core.Perf
import com.skynet.jarvis.core.Replies
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.rules.actsOnYourBehalf
import com.skynet.jarvis.rules.Describe
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.RuleEngine
import com.skynet.jarvis.rules.RuleJson
import com.skynet.jarvis.rules.Trigger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive

/** How a command was understood — without running it (Debug → Command lab). */
data class Analysis(
    val utterance: String,
    val lang: String,
    val source: String,          // "fast path", "on-device LLM", "not understood", "LLM not installed"
    val rule: Rule?,
    val ruleJson: String?,
    val llmRaw: String?,
    val description: String?,
    val needsConfirmation: Boolean,
    val millis: Long,
    /** Where the time went, e.g. "fast 1ms" or "LLM GPU load-wait 0ms, prefill≈310ms, decode 640ms". */
    val perf: String? = null,
)

/** The lock screen: is it up, and can the user be asked to unlock (see agent/LockScreen). */
interface UnlockGate {
    fun locked(): Boolean
    /** Asks for an unlock; true only after a successful unlock. [what] = the command, for the audit log. */
    suspend fun unlock(what: String): Boolean
    /** A quick command ran from the lock screen without unlocking (audit). */
    fun ranLocked(what: String) = Unit

    object None : UnlockGate {
        override fun locked() = false
        override suspend fun unlock(what: String) = true
    }
}

/**
 * Utterance → rule → (confirm) → engine.
 * Fast path first (instant, no LLM), then the on-device LLM for anything complex.
 */
class CommandRouter(
    private val compiler: RuleCompiler,
    private val engine: RuleEngine,
    private val tracker: TaskTracker = TaskTracker.shared,
) {
    /** Set by the Graph: the lock-screen panel's unlock request. */
    @Volatile var unlockGate: UnlockGate = UnlockGate.None

    /**
     * @param session the voice conversation's context (follow-ups: "search lofi" after "open YouTube",
     *   "message him hi" after "call papa", "aur" after "volume up"). Null = a standalone command;
     *   context is still resolved *within* a chained command.
     */
    suspend fun analyze(utterance: String, session: SessionContext? = null): Analysis {
        val start = System.currentTimeMillis()
        val lang = Lang.detect(utterance)
        val ctx = session ?: SessionContext()
        val repeat = session?.repeat(utterance)
        val fast = (repeat ?: FastParser.parse(utterance))?.let(ctx::resolve)
        val fastMs = System.currentTimeMillis() - start
        var raw: String? = null
        var perf = "fast ${fastMs}ms"
        val (rule, source) = when {
            repeat != null -> fast to "fast path (repeat)"
            fast != null -> fast to if (fast.actions.size > 1) "fast path (${fast.actions.size}-step chain)" else "fast path"
            !compiler.available -> null to "LLM not installed"
            else -> {
                Perf.mark("fast path miss → LLM", "${fastMs}ms")
                val c = compiler.compileDetailed(utterance, session?.promptHint())
                raw = c.raw
                c.stats?.let { perf += "; LLM ${it.summary()}" }
                c.rule?.let(ctx::resolve) to if (c.rule != null) "on-device LLM" else "not understood"
            }
        }
        return Analysis(
            utterance, lang, source, rule,
            rule?.let { RuleJson.encodeToString(Rule.serializer(), it) },
            raw, rule?.let(Describe::rule), rule?.let(::needsConfirmation) ?: false,
            System.currentTimeMillis() - start, perf,
        ).also {
            DebugLog.log("BRAIN", "\"$utterance\" → ${it.source}${it.description?.let { d -> ": $d" } ?: ""} (${it.millis} ms)")
            Perf.mark("understood (${it.source})", perf)
        }
    }

    /**
     * @param ask speaks a question and returns the user's answer (voice), or auto-confirms (typed UI).
     * @return what to say back.
     */
    suspend fun handle(utterance: String, session: SessionContext? = null, ask: suspend (String) -> String?): String {
        val ownTurn = !Perf.active          // typed commands: trace them as their own turn
        if (ownTurn) Perf.begin("typed")
        return try {
            // Spoken-trigger routines first; they go through the same card / unlock / confirm path.
            val routine = com.skynet.jarvis.rules.Routines.match(utterance)
            if (routine != null) runRoutine(routine, utterance, session, ask) else handleInner(utterance, session, ask)
        } finally { if (ownTurn) Perf.end() }
    }

    private suspend fun runRoutine(routine: Rule, utterance: String, session: SessionContext?, ask: suspend (String) -> String?): String {
        val routines = com.skynet.jarvis.rules.Routines
        val lang = Lang.detect(utterance)
        val name = routines.name(routine)
        DebugLog.log("BRAIN", "\"$utterance\" → routine \"$name\" (${routine.actions.size} steps)")
        val rule = Rule(actions = routine.actions)
        val description = Lang.t(lang, "Routine \"$name\": ", "रूटीन \"$name\": ") + Describe.rule(rule)
        return proceed(rule, "Routine · $name", description, lang, routines.needsConfirmation(rule.actions), session, ask) {
            routines.noteRan(routine)
        }
    }

    private suspend fun handleInner(utterance: String, session: SessionContext?, ask: suspend (String) -> String?): String {
        val a = analyze(utterance, session)
        val lang = a.lang
        val rule = a.rule ?: return when (a.source) {
            "LLM not installed" -> Lang.t(lang, "I can only do simple commands until the on-device model is installed.",
                "ऑन-डिवाइस मॉडल इंस्टॉल होने तक मैं सिर्फ़ आसान कमांड कर सकता हूँ।")
            else -> Replies.p.notUnderstood(lang)
        }.also { tracker.finish(it, ok = false) } // the panel/card shows "didn't get that", not "Done"

        return proceed(rule, utterance, a.description ?: Describe.rule(rule), lang, a.needsConfirmation, session, ask)
    }

    /** Understood → card, lock gate, confirmation, execution. Shared by commands and routines. */
    private suspend fun proceed(
        rule: Rule, title: String, description: String, lang: String, needsConfirmation: Boolean,
        session: SessionContext?, ask: suspend (String) -> String?, beforeRun: () -> Unit = NOOP,
    ): String {
        tracker.begin(title, stepLabels(rule), TaskLabels.showsCard(rule, needsConfirmation) || beforeRun !== NOOP)
        // Locked phone: quick things run right here; anything sensitive waits for a real unlock.
        val gate = unlockGate
        if (gate.locked()) {
            if (LockPolicy.needsUnlock(rule)) {
                tracker.detail(Lang.t(lang, "Unlock to continue", "आगे बढ़ने के लिए अनलॉक करें"))
                if (!gate.unlock(description)) {
                    tracker.cancel()
                    return Lang.t(lang, "Okay, cancelled. That one needs the phone unlocked.",
                        "ठीक है, रद्द किया। उसके लिए फ़ोन अनलॉक करना होगा।")
                }
                tracker.detail(null)
            } else {
                gate.ranLocked(description)
            }
        }
        if (needsConfirmation) {
            val question = Replies.p.confirm(lang, description)
            val yes = tracker.confirm(question, TaskLabels.confirmLabel(rule), Lang.t(lang, "Cancel", "रद्द"),
                graceMs = CARD_GRACE_MS) { ask(question) }
            if (!yes) {
                tracker.finish(null, ok = false) // already cancelled; keeps that state
                return Replies.p.cancelled(lang)
            }
        }
        beforeRun()
        return execute(rule, lang, session)
    }

    /** Runs/saves an already-understood rule (Debug → Execute skips the spoken confirmation). */
    suspend fun execute(rule: Rule, lang: String, session: SessionContext? = null): String {
        val t = tracker.current
        if (t == null || t.phase.terminal) {
            tracker.begin(Describe.rule(rule), stepLabels(rule), TaskLabels.showsCard(rule, false))
        }
        return cancellable(lang) { executeInner(rule, lang, session) }
    }

    /** The card / notification Cancel button stops the running job; the reply says so. */
    private suspend fun cancellable(lang: String, block: suspend () -> Pair<String, Boolean>): String = coroutineScope {
        val job = async { block() }
        tracker.setCanceller { job.cancel() }
        try {
            val (reply, ok) = job.await()
            tracker.finish(reply, ok)
            reply
        } catch (e: CancellationException) {
            ensureActive() // the whole conversation was cancelled: propagate
            tracker.cancel()
            Replies.p.cancelled(lang)
        } finally {
            tracker.setCanceller(null)
        }
    }

    private suspend fun executeInner(rule: Rule, lang: String, session: SessionContext?): Pair<String, Boolean> {
        if (rule.trigger is Trigger.Now && rule.actions.size > 1) return runChain(rule.actions, lang, session)
        tracker.stepRunning(0)
        if (rule.trigger is Trigger.Now && rule.actions.size == 1) {
            // One action: run it as a step so the card knows whether it worked.
            val a = rule.actions[0]
            val r = engine.runStep(a, lang, settle = false)
            if (!r.ok) tracker.failCurrent(r.spoken) else session?.observe(a)
            Perf.mark("action dispatched")
            return (r.spoken ?: if (r.ok) Replies.p.ack(rule.actions, lang) else Lang.t(lang, "That didn't work.", "वह नहीं हो पाया।")) to r.ok
        }
        val feedback = engine.add(rule, lang)
        if (rule.trigger is Trigger.Now) session?.observeAll(rule.actions)
        Perf.mark("action dispatched")
        // Nothing to report (scroll, volume, media keys…): a varied acknowledgement, a word, or just a tone.
        return (feedback ?: if (rule.trigger is Trigger.Now) {
            Replies.p.ack(rule.actions, lang)
        } else {
            Replies.p.saved(lang, Describe.rule(rule))
        }) to true
    }

    private fun stepLabels(rule: Rule): List<String> =
        if (rule.trigger is Trigger.Now) rule.actions.map(TaskLabels::step) else listOf("Save: ${Describe.rule(rule)}")

    /**
     * A chained command, step by step: each step waits until it has taken effect (an opened app is in
     * front before "search lofi" runs inside it). Stops at the first failed step and says which one.
     */
    private suspend fun runChain(actions: List<Action>, lang: String, session: SessionContext?): Pair<String, Boolean> {
        val spoken = LinkedHashSet<String>()
        for ((i, a) in actions.withIndex()) {
            val step = "${i + 1}/${actions.size}"
            tracker.stepRunning(i)
            val r = engine.runStep(a, lang, settle = i < actions.size - 1)
            Perf.mark("chain step $step ${if (r.ok) "done" else "FAILED"}", Describe.action(a))
            DebugLog.log("BRAIN", "chain step $step ${Describe.action(a)} → ${if (r.ok) "ok" else "failed"}")
            if (!r.ok) {
                tracker.stepFailed(i, r.spoken)
                val why = r.spoken?.let { " $it" } ?: ""
                val prefix = spoken.joinToString(" ").let { if (it.isBlank()) "" else "$it " }
                return prefix + Lang.t(lang,
                    "Step ${i + 1}, ${Describe.action(a)}, didn't work.$why I stopped there.",
                    "कदम ${i + 1} (${Describe.action(a)}) नहीं हो पाया।$why वहीं रुक गया।") to false
            }
            tracker.stepDone(i)
            session?.observe(a)
            r.spoken?.let(spoken::add)
        }
        Perf.mark("action dispatched", "${actions.size}-step chain")
        return spoken.joinToString(" ").ifBlank { Replies.p.ack(actions, lang) } to true
    }

    /**
     * Anything that runs later, or sends something in your name, gets read back first. In a chained
     * command a call or payment is read back too (a misheard split must not dial anyone).
     */
    private fun needsConfirmation(rule: Rule): Boolean =
        rule.trigger !is Trigger.Now ||
            rule.actions.any { it is Action.SendMessage || it is Action.CancelRule || it.actsOnYourBehalf() } ||
            (rule.actions.size > 1 && rule.actions.any { it is Action.Call || it is Action.Pay })

    companion object {
        /** After a silent voice answer, the card's buttons stay up this long before it counts as "no". */
        const val CARD_GRACE_MS = 8_000L
        private val NOOP: () -> Unit = {}
    }
}
