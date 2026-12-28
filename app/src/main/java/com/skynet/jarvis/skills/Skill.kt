/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import com.skynet.jarvis.core.Redact
import com.skynet.jarvis.os.UiNode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.math.roundToInt

/**
 * An on-screen element by identity, not by pixels (AppAgent, Zhang et al. 2023): its role (class),
 * label, view id and hint. [x]/[y] (screen fractions of its centre) are kept only when it has no
 * label, as a tie-break between look-alikes (rows of a list share a view id).
 */
@Serializable
data class ElementRef(
    val role: String = "",
    val label: String = "",
    val viewId: String = "",
    val hint: String = "",
    val x: Float? = null,
    val y: Float? = null,
    /** A password / PIN / OTP field. Never stored ([Transient]): only learning looks at it, to drop it. */
    @Transient val secret: Boolean = false,
) {
    val hasIdentity: Boolean get() = label.isNotBlank() || viewId.isNotBlank() || hint.isNotBlank()

    /** Card / receipt name: "“Search”", "search_button", "a Button". */
    fun describe(): String = when {
        label.isNotBlank() -> "“${label.take(30)}”"
        hint.isNotBlank() -> "“${hint.take(30)}”"
        viewId.isNotBlank() -> viewId.replace('_', ' ')
        else -> "an item"
    }

    companion object {
        /** Longer labels are content (a message, a post), not a control's name: not stored. */
        const val MAX_LABEL = 40

        /** One element model for agent traces and demonstrations (DRY): a pure [UiNode] copy. */
        fun of(n: UiNode, screenW: Int, screenH: Int): ElementRef {
            // An editable field's text is what someone typed: never its name.
            val raw = if (n.editable) n.desc else n.text.ifBlank { n.desc }
            val label = safeLabel(raw)
            val keepPos = label.isBlank() && screenW > 0 && screenH > 0 && n.area > 0
            return ElementRef(
                role = n.cls, label = label, viewId = n.viewId, hint = safeLabel(n.hint),
                x = if (keepPos) frac((n.l + n.r) / 2f / screenW) else null,
                y = if (keepPos) frac((n.t + n.b) / 2f / screenH) else null,
                secret = SecretField.isSecret(n),
            )
        }

        /** Short, and nothing [Redact] would hide (numbers, UPI ids, amounts, quoted text); else blank. */
        fun safeLabel(s: String): String {
            val t = s.trim().replace('\n', ' ')
            if (t.isEmpty() || t.length > MAX_LABEL) return ""
            return if (Redact.text(t) == t) t else ""
        }

        private fun frac(v: Float) = ((v.coerceIn(0f, 1f) * 1000).roundToInt() / 1000f)
    }
}

/** What a step does. Typed text is a slot (filled from the goal) or a short, non-private literal. */
@Serializable
sealed interface SkillOp {
    @Serializable @SerialName("open")
    data class Open(val app: String, val pkg: String = "") : SkillOp

    @Serializable @SerialName("tap")
    data object Tap : SkillOp

    @Serializable @SerialName("type")
    data class Type(val slot: String? = null, val literal: String? = null, val submit: Boolean = false) : SkillOp

    @Serializable @SerialName("scroll")
    data class Scroll(val dir: String = "down") : SkillOp

    @Serializable @SerialName("back")
    data object Back : SkillOp

    /** The keyboard's action key (Search / Go) on the field. */
    @Serializable @SerialName("enter")
    data object Enter : SkillOp
}

/** One replayable step: an op on a [target] element. Its expectation follows from the op (exec.Planner). */
@Serializable
data class SkillStep(val op: SkillOp, val target: ElementRef? = null) {
    /** The text this step types, with [values] filled in (null = not a typing step or an unfilled slot). */
    fun text(values: Map<String, String> = emptyMap()): String? = (op as? SkillOp.Type)?.let { t -> t.slot?.let(values::get) ?: t.literal }

    /** Card row ("Tap “Search”", "Type “lofi”", "Open YouTube"). */
    fun label(values: Map<String, String> = emptyMap()): String = when (val o = op) {
        is SkillOp.Open -> "Open ${o.app.replaceFirstChar { it.uppercase() }}"
        SkillOp.Tap -> "Tap ${target?.describe() ?: "an item"}"
        is SkillOp.Type -> {
            val t = text(values).orEmpty()
            "Type " + (if (t.length <= 18) "“$t”" else "“${t.take(14)}…”") + if (o.submit) " and submit" else ""
        }
        is SkillOp.Scroll -> "Scroll ${o.dir}"
        SkillOp.Back -> "Go back"
        SkillOp.Enter -> "Press enter"
    }
}

/**
 * A learned way to do a goal in one app (FR-39): replayed without the AI, each step verified.
 * [goalPattern] = the goal with slot markers ("search {q} on youtube"); [name] = what the Memory
 * screen shows (renamable; also matched). [failStreak] counts failures since the last success: a
 * skill that keeps failing is skipped until the agent relearns it.
 */
data class Skill(
    val id: String,
    val pkg: String,
    val app: String,
    val name: String,
    val goalPattern: String,
    val slots: List<String>,
    val steps: List<SkillStep>,
    val lessons: List<String> = emptyList(),
    val successCount: Int = 0,
    val failCount: Int = 0,
    val failStreak: Int = 0,
    val lastUsed: Long = 0,
    val createdAt: Long = 0,
    /** "agent" (learned from a completed AI task) or "demo" (watch me). */
    val source: String = SOURCE_AGENT,
) {
    /** Failing again and again: matching skips it until a fresh success or relearn. */
    val benched: Boolean get() = failStreak >= MAX_FAIL_STREAK

    companion object {
        const val SOURCE_AGENT = "agent"
        const val SOURCE_DEMO = "demo"
        const val MAX_FAIL_STREAK = 3
        const val MAX_LESSONS = 5
    }
}
