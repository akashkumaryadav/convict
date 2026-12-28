/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.os.Cmd
import com.skynet.jarvis.rules.Action

/** Preflight verdict for one step. */
sealed interface Gate {
    data object Go : Gate
    /** The user must act first (unlock, authenticate, pick a target, take over the screen). */
    data class NeedsUser(val handoff: Handoff) : Gate
    /** Can't be done until something is turned on or allowed. */
    data class Blocked(val handoff: Handoff) : Gate
    /** The step acts inside [app], but another app is in front: bring it back first. */
    data class Reopen(val app: String) : Gate
}

/**
 * Checks before every step (FR-02, FR-08, FR-14): accessibility, permissions, lock state (via [Risk]),
 * the app in front, a readable screen, an authentication prompt, and an unambiguous target.
 */
class Preflight(private val probe: DeviceProbe) {
    /** @param inApp the app the previous steps left in front ("open YouTube, then tap Library"). */
    fun check(step: PlannedStep, inApp: String?): Gate {
        capabilities(step).let { if (it != Gate.Go) return it }
        if (!step.actsOnScreen && step.tapTarget == null) return Gate.Go

        if (inApp != null) {
            val want = probe.packageFor(inApp)
            val fg = probe.foregroundPkg()
            if (want != null && fg != null && fg != want) return Gate.Reopen(inApp)
        }
        val text = probe.screenText() ?: return Gate.NeedsUser(Handoff.UnsupportedScreen)
        if (authPrompt.containsMatchIn(text)) return Gate.NeedsUser(Handoff.Auth)
        step.tapTarget?.let { target ->
            val options = probe.tapCandidates(target)
            if (options.size > 1) return Gate.NeedsUser(Handoff.AmbiguousTarget(target, options))
        }
        return Gate.Go
    }

    /**
     * The checks that don't depend on what will be on screen at run time: accessibility, permissions,
     * lock state. Also what a routine preview (dry run) shows.
     */
    fun capabilities(step: PlannedStep): Gate {
        if (needsAccessibility(step) && !probe.a11yOn) return Gate.Blocked(Handoff.Permission(Handoff.ACCESSIBILITY))
        permission(step)?.let { if (!probe.hasPermission(it)) return Gate.Blocked(Handoff.Permission(it)) }
        if (probe.locked && step.risk.needsUnlock) return Gate.NeedsUser(Handoff.Unlock)
        return Gate.Go
    }

    private val a11ySystem = setOf(
        "back", "home", "recents", "recent_apps", "notifications", "quick_settings", "dismiss_notifications",
        "screenshot", "lock", "lock_screen", "power_menu", "split_screen",
    )

    private fun needsAccessibility(s: PlannedStep): Boolean = when (val st = s.step) {
        is Step.Do -> when (val a = st.action) {
            is Action.Tap, is Action.TypeText, is Action.Scroll, is Action.ScreenAct, Action.WatchMe -> true
            is Action.SystemCmd -> a.command.lowercase() in a11ySystem
            else -> false
        }
        is Step.Screen -> s.actsOnScreen || (st.cmd is Cmd.System && st.cmd.command.lowercase() in a11ySystem)
        is Step.Skill -> true
        is Step.ModelGoal -> true
    }

    private fun permission(s: PlannedStep): String? =
        if ((s.step as? Step.Do)?.action is Action.Call) Handoff.CALL_PHONE else null

    private val authPrompt = Regex(
        "enter (your )?(upi |screen lock |device )?(pin|password|passcode)|use (your )?fingerprint|verify (it'?s|its) you|" +
            "confirm (it'?s|its) you|confirm your identity|biometric|पिन डालें|पिन दर्ज|पासवर्ड डालें",
        RegexOption.IGNORE_CASE,
    )
}
