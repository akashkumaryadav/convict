/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import com.skynet.jarvis.os.UiNode

/** A user action seen through accessibility events (pure copy: the element as a [UiNode], no pixels kept). */
sealed interface DemoEvent {
    val pkg: String
    val at: Long

    /** TYPE_VIEW_CLICKED. */
    data class Click(override val pkg: String, override val at: Long, val node: UiNode, val w: Int, val h: Int) : DemoEvent
    /** TYPE_VIEW_TEXT_CHANGED: [text] is the field's whole text now. */
    data class TextChanged(override val pkg: String, override val at: Long, val node: UiNode, val text: String, val w: Int, val h: Int) : DemoEvent
    /** TYPE_VIEW_SCROLLED: [dx]/[dy] = scroll deltas (positive = content moved to show more right / below). */
    data class Scrolled(override val pkg: String, override val at: Long, val node: UiNode, val dx: Int, val dy: Int, val w: Int, val h: Int) : DemoEvent
    /** TYPE_WINDOW_STATE_CHANGED: a new screen (or app) came up. */
    data class Window(override val pkg: String, override val at: Long) : DemoEvent
}

/**
 * "Watch me" (FR-40, AppAgent-style learning from a demonstration): turns your own taps, typing and
 * scrolls into [SkillStep]s by element identity. Pure, JVM-tested (DemoRecorderTest); the Android side
 * (DemoSession) only feeds it events while [recording], so it costs nothing otherwise.
 *
 * Mapping:
 *  - an event from a new app (not Skynet, the launcher, System UI or a keyboard) → Open(app)
 *  - click → Tap(element); a tap on a field you then type into is folded into the typing
 *  - text changed → Type(final text): keystrokes on the same field are debounced to the last value;
 *    an emptied field is no step; submitted when a new screen follows or the field is a search box
 *  - scroll → Scroll(direction), one per fling (same direction within [SCROLL_MERGE_MS])
 *  - password / PIN / OTP fields ([SecretField]): nothing recorded, not even the tap
 * Stops on [stop], after [MAX_MS] or at [MAX_STEPS]. DONE / TIMEOUT / TOO_LONG keep the steps.
 */
class DemoRecorder(
    private val clock: () -> Long,
    private val ownPkg: String,
    private val appLabel: (String) -> String?,
    private val ignorePkg: (String) -> Boolean = ::isChrome,
) {
    enum class StopReason(val keepsSteps: Boolean) {
        DONE(true), TIMEOUT(true), TOO_LONG(true), CANCELLED(false), STOPPED(false), LOCKED(false), KILLED(false)
    }

    @Volatile var recording = false
        private set
    var stopReason: StopReason? = null
        private set
    private var startedAt = 0L
    private val done = ArrayList<SkillStep>()
    private var pending: Pending? = null
    private var currentPkg: String? = null
    private var lastScrollAt = 0L
    private val pkgCounts = HashMap<String, Int>()

    /** A field being typed into (its text keeps changing until another event commits it). */
    private class Pending(val ref: ElementRef, var text: String, var submit: Boolean)

    /** Steps so far (including the field being typed into). */
    val steps: List<SkillStep> get() = done + listOfNotNull(pending?.let(::typed))

    /** The app most steps happened in. */
    val pkg: String? get() = pkgCounts.maxByOrNull { it.value }?.key

    fun start(foregroundPkg: String?) {
        done.clear(); pending = null; currentPkg = null; pkgCounts.clear(); stopReason = null
        startedAt = clock(); lastScrollAt = 0
        recording = true
        foregroundPkg?.takeIf(::isApp)?.let(::enter)
    }

    fun onEvent(e: DemoEvent) {
        if (!recording) return
        if (e.at - startedAt >= MAX_MS || clock() - startedAt >= MAX_MS) { stop(StopReason.TIMEOUT); return }
        if (!isApp(e.pkg)) return
        if (e.pkg != currentPkg) { commit(); enter(e.pkg) }
        when (e) {
            is DemoEvent.Click -> click(e)
            is DemoEvent.TextChanged -> text(e)
            is DemoEvent.Scrolled -> scroll(e)
            is DemoEvent.Window -> pending?.let { it.submit = true; commit() }
        }
        if (recording && done.size >= MAX_STEPS) stop(StopReason.TOO_LONG)
    }

    /** Ends the recording; the steps for a [StopReason.keepsSteps] reason, else nothing. */
    fun stop(reason: StopReason): List<SkillStep> {
        if (recording) {
            commit()
            recording = false
            stopReason = reason
            if (!reason.keepsSteps) { done.clear(); pkgCounts.clear() }
        }
        return if (stopReason?.keepsSteps == true) done.toList() else emptyList()
    }

    private fun click(e: DemoEvent.Click) {
        val ref = ElementRef.of(e.node, e.w, e.h)
        if (ref.secret) return
        val p = pending
        if (p != null && p.ref.sameElement(ref)) return // tapping the field you are typing in
        commit()
        add(SkillStep(SkillOp.Tap, ref))
    }

    private fun text(e: DemoEvent.TextChanged) {
        val ref = ElementRef.of(e.node, e.w, e.h)
        if (ref.secret) { dropTapOn(ref); return }
        val p = pending
        if (p != null && p.ref.sameElement(ref)) { p.text = e.text; return }
        commit()
        dropTapOn(ref)
        pending = Pending(ref, e.text, submit = SkillSteps.isSearchField(ref))
    }

    private fun scroll(e: DemoEvent.Scrolled) {
        val dir = when {
            e.dy > 0 -> "down"
            e.dy < 0 -> "up"
            e.dx > 0 -> "right"
            e.dx < 0 -> "left"
            else -> return // a layout pass, not a scroll
        }
        commit()
        val last = done.lastOrNull()
        val merge = (last?.op as? SkillOp.Scroll)?.dir == dir && e.at - lastScrollAt <= SCROLL_MERGE_MS
        lastScrollAt = e.at
        if (!merge) add(SkillStep(SkillOp.Scroll(dir), ElementRef.of(e.node, e.w, e.h).copy(x = null, y = null)))
    }

    private fun enter(pkg: String) {
        currentPkg = pkg
        add(SkillStep(SkillOp.Open(appLabel(pkg) ?: pkg, pkg)))
    }

    private fun add(s: SkillStep) {
        if (done.size >= MAX_STEPS) return
        done += s
        currentPkg?.let { pkgCounts[it] = (pkgCounts[it] ?: 0) + 1 }
    }

    private fun commit() {
        val p = pending ?: return
        pending = null
        if (p.text.isNotBlank()) add(typed(p))
    }

    private fun typed(p: Pending) = SkillStep(SkillOp.Type(literal = p.text.trim(), submit = p.submit), p.ref)

    /** The tap that focused a field is part of typing into it (or of a secret field: dropped). */
    private fun dropTapOn(ref: ElementRef) {
        val last = done.lastOrNull() ?: return
        if (last.op == SkillOp.Tap && last.target?.sameElement(ref) == true) done.removeAt(done.lastIndex)
    }

    private fun ElementRef.sameElement(o: ElementRef) =
        role == o.role && viewId == o.viewId && hint == o.hint && (viewId.isNotBlank() || hint.isNotBlank() || label == o.label)

    private fun isApp(pkg: String) = pkg.isNotBlank() && pkg != ownPkg && !ignorePkg(pkg)

    companion object {
        const val MAX_MS = 5 * 60_000L
        const val MAX_STEPS = 40
        const val SCROLL_MERGE_MS = 800L

        /** System chrome around apps: the launcher, System UI, keyboards. */
        fun isChrome(pkg: String): Boolean =
            pkg == "com.android.systemui" || pkg.contains("launcher") || pkg.contains("inputmethod") ||
                pkg.contains("honeyboard") || pkg.contains("keyboard")
    }
}
