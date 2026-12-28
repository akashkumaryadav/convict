/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.brain

import com.skynet.jarvis.agent.TaskTracker
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Lang
import com.skynet.jarvis.core.Perf
import com.skynet.jarvis.core.Replies
import com.skynet.jarvis.exec.Approval
import com.skynet.jarvis.exec.Coordinator
import com.skynet.jarvis.exec.Request
import com.skynet.jarvis.exec.Risk
import com.skynet.jarvis.exec.Source
import com.skynet.jarvis.exec.VoiceProof
import com.skynet.jarvis.rules.Describe
import com.skynet.jarvis.rules.Rule
import com.skynet.jarvis.rules.RuleJson
import com.skynet.jarvis.rules.Routines
import com.skynet.jarvis.os.Grammar
import com.skynet.jarvis.rules.Action
import com.skynet.jarvis.skills.SkillLookup
import com.skynet.jarvis.skills.WatchMe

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

/**
 * Utterance → rule → exec.Coordinator (which does the card, lock gate, review and execution).
 * Fast path first (instant, no LLM), then the on-device LLM for anything complex.
 */
class CommandRouter(
    private val compiler: RuleCompiler,
    private val coordinator: Coordinator,
    private val tracker: TaskTracker = TaskTracker.shared,
    /** FR-39: a goal a learned skill knows skips the on-device LLM (replayed step by step instead). */
    private val skills: SkillLookup = SkillLookup.NONE,
    /** FR-40: the "watch me" conversation ("done" / the name), when one is going on. */
    private val watchMe: () -> WatchMe? = { null },
) {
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
        val skill = if (fast == null) Grammar.prep(utterance).takeIf { it.isNotBlank() && skills.match(it) != null }
            ?.let { Rule(actions = listOf(Action.ScreenAct(it))) } else null
        val (rule, source) = when {
            repeat != null -> fast to "fast path (repeat)"
            fast != null -> fast to if (fast.actions.size > 1) "fast path (${fast.actions.size}-step chain)" else "fast path"
            skill != null -> skill to "learned skill"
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
            raw, rule?.let(Describe::rule), rule?.let(Risk::needsReview) ?: false,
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
    suspend fun handle(
        utterance: String, session: SessionContext? = null,
        /** FR-41: the spoken command's speaker check (null for typed commands: unaffected). */
        voice: VoiceProof? = null,
        ask: suspend (String) -> String?,
    ): String {
        val ownTurn = !Perf.active          // typed commands: trace them as their own turn
        if (ownTurn) Perf.begin("typed")
        val source = if (ownTurn) Source.TYPED else Source.VOICE
        return try {
            // "done" / the skill's name while "watch me" is on ("bas" here means done, not stop).
            watchMe()?.handle(utterance, ask)?.let { return it }
            if (StopCommand.matches(utterance)) stop(utterance)?.let { return it }
            // Spoken-trigger routines first; they go through the same card / unlock / review path.
            val routine = Routines.match(utterance)
            if (routine != null) runRoutine(routine, utterance, session, voice, ask) else handleInner(utterance, session, source, voice, ask)
        } finally { if (ownTurn) Perf.end() }
    }

    /** Stops everything (FR-07). Null when nothing was running and the words mean something else ("stop" = stop media). */
    private fun stop(utterance: String): String? {
        val lang = Lang.detect(utterance)
        val n = coordinator.stopAll()
        DebugLog.log("BRAIN", "\"$utterance\" → stop ($n cancelled)")
        if (n == 0 && FastParser.parse(utterance) != null) return null
        return Lang.t(lang, "Stopped.", "रुक गया।").also { tracker.finish(it, ok = true) }
    }

    /** Card / notification / thumbs-down "stop": same as saying it. */
    fun stop(): Int = coordinator.stopAll()

    private suspend fun runRoutine(routine: Rule, utterance: String, session: SessionContext?, voice: VoiceProof?, ask: suspend (String) -> String?): String {
        val lang = Lang.detect(utterance)
        val name = Routines.name(routine)
        DebugLog.log("BRAIN", "\"$utterance\" → routine \"$name\" (${routine.actions.size} steps)")
        val rule = Rule(actions = routine.actions)
        val description = Lang.t(lang, "Routine \"$name\": ", "रूटीन \"$name\": ") + Describe.rule(rule)
        return coordinator.run(Request(
            Source.ROUTINE, rule, lang, title = "Routine · $name", summary = description,
            approval = Approval.Voice(ask), showCard = true, onStepDone = session?.let { s -> s::observe },
            beforeRun = { Routines.noteRan(routine) }, voice = voice,
        )).reply.also { Perf.mark("action dispatched", "routine") }
    }

    private suspend fun handleInner(utterance: String, session: SessionContext?, source: Source, voice: VoiceProof?, ask: suspend (String) -> String?): String {
        val a = analyze(utterance, session)
        val lang = a.lang
        // FR-12: say exactly why the on-device AI couldn't help (missing / loading / timed out / no plan).
        val rule = a.rule ?: return (compiler.status.reply(lang) ?: Replies.p.notUnderstood(lang))
            .also { tracker.finish(it, ok = false) } // the panel/card shows "didn't get that", not "Done"

        return coordinator.run(Request(
            source, rule, lang, title = utterance, summary = a.description ?: Describe.rule(rule),
            approval = Approval.Voice(ask), learn = true, onStepDone = session?.let { s -> s::observe },
            voice = voice.takeIf { source == Source.VOICE },
            context = com.skynet.jarvis.actions.ActionContext(lang = lang, ask = ask), // FR-35 "Keep going?" by voice
        )).reply.also { Perf.mark("action dispatched") }
    }

    /**
     * Runs/saves an already-understood rule the user just approved on screen (Debug → Execute,
     * Rules → Confirm): no second question. Still the same checks (lock, preflight, verification).
     */
    suspend fun execute(rule: Rule, lang: String): String =
        coordinator.run(Request(Source.UI, rule, lang, approval = Approval.Given)).reply
}
