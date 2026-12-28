/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import com.skynet.jarvis.core.Redact
import com.skynet.jarvis.exec.Risk
import com.skynet.jarvis.os.Grammar
import com.skynet.jarvis.os.ScreenMatcher
import com.skynet.jarvis.os.ScreenSnapshot
import com.skynet.jarvis.os.UiNode
import com.skynet.jarvis.rules.RuleJson
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import java.util.UUID

/** Builds trace steps from what the agent did (ScreenAgent) or saw you do (DemoRecorder): one element model. */
object SkillSteps {
    fun tap(n: UiNode, snap: ScreenSnapshot) = SkillStep(SkillOp.Tap, ElementRef.of(n, snap.width, snap.height))

    /** The typed text is kept as a literal here; [SkillLearner] turns it into a slot or drops the skill. */
    fun type(text: String, submit: Boolean, field: UiNode?, snap: ScreenSnapshot) =
        SkillStep(SkillOp.Type(literal = text, submit = submit), field?.let { ElementRef.of(it, snap.width, snap.height) })

    fun enter(field: UiNode?, snap: ScreenSnapshot) = SkillStep(SkillOp.Enter, field?.let { ElementRef.of(it, snap.width, snap.height) })
    fun scroll(dir: String) = SkillStep(SkillOp.Scroll(dir.lowercase()))
    fun back() = SkillStep(SkillOp.Back)
    fun open(app: String, pkg: String = "") = SkillStep(SkillOp.Open(app, pkg))

    /** The screen agent's verified steps (`ScreenAgent.onGoalCompleted`) as skill steps; WAITs are dropped. */
    fun fromAgent(records: List<com.skynet.jarvis.os.AgentStepRecord>): List<SkillStep> = records.mapNotNull { r ->
        val snap = ScreenSnapshot(r.pkg, r.screenW, r.screenH, emptyList())
        when (r.op) {
            "TAP" -> r.node?.let { tap(it, snap) }
            "TYPE", "TYPE_SUBMIT" -> r.text?.let { type(it, r.op == "TYPE_SUBMIT", r.node, snap) }
            "ENTER" -> enter(r.node, snap)
            "SCROLL" -> scroll(r.text ?: "down")
            "BACK" -> back()
            "OPEN" -> open(r.label)
            else -> null
        }
    }

    /** A search box: submitting it is a search, not a message (risk SENSITIVE, not OUTBOUND). */
    fun isSearchField(ref: ElementRef?): Boolean =
        ref != null && ScreenMatcher.searchWords.containsMatchIn("${ref.label} ${ref.hint} ${ref.viewId.replace('_', ' ')}")
}

/**
 * A completed trace + the goal phrase → a [Skill] (FR-39, FR-40). Pure, JVM-tested (SkillLearnTest).
 *  - Typed text that appears in the goal becomes a slot ("search {q} on youtube"); labels that contain
 *    it are generalised the same way.
 *  - Other typed text stays literal only if it is short and harmless; a message body (typed, then a
 *    Send-like button), anything [Redact] would hide, or a long text rejects the skill: it is never stored.
 *  - Password / PIN / OTP fields: typing into one rejects the skill; tapping one is dropped.
 *  - The skill starts by opening its app, so it replays from anywhere.
 */
object SkillLearner {
    enum class Why { EMPTY, SECRET_FIELD, PRIVATE_TEXT }

    sealed interface Result {
        data class Learned(val skill: Skill) : Result
        data class Rejected(val why: Why) : Result
    }

    const val MAX_LITERAL = 30
    private const val SLOT = "q"

    fun learn(
        goal: String, pkg: String, app: String, steps: List<SkillStep>, source: String,
        now: Long = System.currentTimeMillis(), id: String = UUID.randomUUID().toString(),
    ): Result {
        var pattern = Grammar.prep(goal).lowercase()
        val kept = steps.filterNot { it.op == SkillOp.Tap && it.target?.secret == true }
        if (kept.isEmpty() || pattern.isBlank()) return Result.Rejected(Why.EMPTY)
        if (kept.any { it.op is SkillOp.Type && it.target?.secret == true }) return Result.Rejected(Why.SECRET_FIELD)

        val slots = LinkedHashMap<String, String>() // slot → value it had in this trace
        val out = ArrayList<SkillStep>(kept.size + 1)
        for ((i, s) in kept.withIndex()) {
            val op = s.op
            if (op !is SkillOp.Type || op.literal == null) { out += s; continue }
            val text = op.literal.trim()
            val at = indexOfWords(pattern, text)
            if (text.isNotEmpty() && at >= 0) {
                val name = slots.entries.firstOrNull { it.value.equals(text, ignoreCase = true) }?.key
                    ?: (if (slots.isEmpty()) SLOT else "$SLOT${slots.size + 1}").also { slots[it] = text }
                pattern = pattern.substring(0, at) + "{$name}" + pattern.substring(at + text.length)
                out += s.copy(op = SkillOp.Type(slot = name, submit = op.submit))
            } else {
                if (!harmless(text) || sentAfter(kept, i)) return Result.Rejected(Why.PRIVATE_TEXT)
                out += s.copy(op = op.copy(literal = text))
            }
        }
        val generalised = out.map { s -> s.target?.let { t -> s.copy(target = t.copy(label = generalise(t.label, slots))) } ?: s }
        val withOpen = if (generalised.first().op is SkillOp.Open || app.isBlank()) generalised else listOf(SkillSteps.open(app, pkg)) + generalised
        return Result.Learned(Skill(
            id = id, pkg = pkg, app = app, name = pattern, goalPattern = pattern, slots = slots.keys.toList(),
            steps = withOpen, createdAt = now, lastUsed = 0, source = source,
        ))
    }

    /** Short, nothing [Redact] would hide, not a quote. */
    private fun harmless(t: String) = t.length <= MAX_LITERAL && Redact.text(t) == t

    /** Typed text followed by a Send / Post / Pay button is a message body. */
    private fun sentAfter(steps: List<SkillStep>, i: Int): Boolean = steps.drop(i + 1).any { s ->
        (s.op == SkillOp.Tap && s.target?.let { Risk.ofLabel("${it.label} ${it.viewId.replace('_', ' ')}").needsReview } == true) ||
            (s.op == SkillOp.Enter || (s.op as? SkillOp.Type)?.submit == true) && !SkillSteps.isSearchField(s.target)
    }

    /** Whole-word, case-insensitive position of [text] in [pattern] (outside existing slots), or -1. */
    private fun indexOfWords(pattern: String, text: String): Int {
        if (text.isBlank()) return -1
        val m = Regex("(?<![\\p{L}\\p{N}{])${Regex.escape(text)}(?![\\p{L}\\p{N}}])", RegexOption.IGNORE_CASE).find(pattern)
        return m?.range?.first ?: -1
    }

    private fun generalise(label: String, slots: Map<String, String>): String {
        var out = label
        for ((name, value) in slots) {
            if (value.length < 2) continue
            out = Regex(Regex.escape(value), RegexOption.IGNORE_CASE).replace(out, "{$name}")
        }
        return out
    }
}

/** Skill ⇄ JSON for the Room row (one codec for the store, tests and any export). */
object SkillCodec {
    private val stepsSer = ListSerializer(SkillStep.serializer())
    private val stringsSer = ListSerializer(String.serializer())

    fun encodeSteps(steps: List<SkillStep>): String = RuleJson.encodeToString(stepsSer, steps)
    fun decodeSteps(json: String): List<SkillStep> = RuleJson.decodeFromString(stepsSer, json)

    fun encode(s: Skill) = com.skynet.jarvis.data.SkillEntity(
        id = s.id, pkg = s.pkg, app = s.app, name = s.name, goalPattern = s.goalPattern,
        slots = RuleJson.encodeToString(stringsSer, s.slots), steps = encodeSteps(s.steps),
        lessons = RuleJson.encodeToString(stringsSer, s.lessons), successCount = s.successCount, failCount = s.failCount,
        failStreak = s.failStreak, lastUsed = s.lastUsed, createdAt = s.createdAt, source = s.source,
    )

    /** Null for a row this version can't read. */
    fun decode(e: com.skynet.jarvis.data.SkillEntity): Skill? = runCatching {
        Skill(
            id = e.id, pkg = e.pkg, app = e.app, name = e.name, goalPattern = e.goalPattern,
            slots = RuleJson.decodeFromString(stringsSer, e.slots), steps = decodeSteps(e.steps),
            lessons = RuleJson.decodeFromString(stringsSer, e.lessons), successCount = e.successCount, failCount = e.failCount,
            failStreak = e.failStreak, lastUsed = e.lastUsed, createdAt = e.createdAt, source = e.source,
        )
    }.getOrNull()
}
