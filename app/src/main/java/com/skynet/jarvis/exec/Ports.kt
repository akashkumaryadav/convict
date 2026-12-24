/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.actions.ActionContext
import com.skynet.jarvis.rules.Rule

/** Port: performs one step on the phone (ActionExecutor on Android, a fake in tests). */
interface Executor {
    /** Never throws for an ordinary failure: reports it as a [StepOutcome]. */
    suspend fun run(step: Step, ctx: ActionContext): StepOutcome

    /** The on-device model can finish a screen goal when the grammar's steps fall short. */
    val canFinishWithModel: Boolean get() = false
}

/** What the executor did: [spoken] is the reply for this step (or why it failed). */
data class StepOutcome(
    val ok: Boolean,
    val spoken: String? = null,
    val failure: Failure = Failure.RECOVERABLE,
    val handoff: Handoff? = null,
) {
    companion object {
        fun ok(spoken: String? = null) = StepOutcome(true, spoken)
    }
}

/** Port: saves an automation that runs later (the RuleEngine). */
fun interface RuleSaver {
    suspend fun save(rule: Rule)
}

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
