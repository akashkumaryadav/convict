/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.core.Lang
import com.skynet.jarvis.rules.Action
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** FR-41: when Skynet checks that a spoken command came from your voice. */
enum class VoiceIdMode(val label: String) {
    OFF("Off"),
    /** Default: calls, messages, payments, deletes, contact changes and anything that needs an unlock. */
    SENSITIVE("Sensitive only"),
    EVERYTHING("Everything");

    companion object {
        val DEFAULT = SENSITIVE
        fun of(name: String?): VoiceIdMode = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/** Whose voice said the wake word. OTHER only ever comes from a confident low score, never from bad audio. */
enum class SpeakerVerdict { OWNER, UNSURE, OTHER }

/**
 * The speaker check for one voice session, carried by its [Request]s. [check] runs at most once, and only
 * when [VoiceGate] needs it (in "Sensitive only", opening YouTube never pays for it). [onRefused] is
 * the audit hook (the voice layer writes a suspicious entry to the access log).
 * Typed, UI, gesture and Talk-button requests carry no proof: the person is holding the phone.
 */
class VoiceProof(
    val mode: VoiceIdMode,
    private val onRefused: (String) -> Unit = {},
    private val check: suspend () -> SpeakerVerdict,
) {
    private val lock = Mutex()
    @Volatile private var result: SpeakerVerdict? = null

    suspend fun verdict(): SpeakerVerdict = result ?: lock.withLock { result ?: check().also { result = it } }

    /** The verdict if it was already computed (for logs); never triggers the check. */
    val known: SpeakerVerdict? get() = result

    fun refused(what: String) = runCatching { onRefused(what) }
}

/**
 * THE voice-ID policy (with [Risk]): which requests need your voice, and what each verdict means.
 * The coordinator asks this once per request, before the unlock prompt and the review.
 */
object VoiceGate {
    enum class Decision {
        ALLOW,
        /** Not sure it's you: confirm on the screen (card / 👍), never by voice. */
        CONFIRM,
        /** Not your voice: politely refuse, audit. */
        REFUSE,
    }

    /** How long the "is it you?" card waits for a tap before it counts as no. */
    const val CONFIRM_TIMEOUT_MS = 30_000L

    /**
     * Sensitive only: anything that acts in your name or is hard to undo (`Risk.needsReview`: calls,
     * messages, payments, buying, deleting, pressing Send/Pay), changing a contact alias (it would
     * redirect your next call), and, on a locked phone, anything that needs an unlock.
     */
    fun required(mode: VoiceIdMode, actions: List<Action>, locked: Boolean): Boolean = when (mode) {
        VoiceIdMode.OFF -> false
        VoiceIdMode.EVERYTHING -> true
        VoiceIdMode.SENSITIVE -> {
            val risk = Risk.of(actions)
            risk.needsReview || (locked && risk.needsUnlock) || actions.any { it is Action.Remember }
        }
    }

    fun decide(v: SpeakerVerdict): Decision = when (v) {
        SpeakerVerdict.OWNER -> Decision.ALLOW
        SpeakerVerdict.UNSURE -> Decision.CONFIRM
        SpeakerVerdict.OTHER -> Decision.REFUSE
    }

    suspend fun check(proof: VoiceProof?, actions: List<Action>, locked: Boolean): Decision =
        if (proof == null || !required(proof.mode, actions, locked)) Decision.ALLOW else decide(proof.verdict())

    fun unsureQuestion(lang: String, summary: String) = Lang.t(lang,
        "I'm not sure that was your voice. Tap Yes on the screen to: $summary",
        "मुझे पक्का नहीं कि यह आपकी आवाज़ थी। स्क्रीन पर हाँ दबाएँ: $summary")
}
