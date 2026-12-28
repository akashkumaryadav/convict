/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.safety.SecretFields
import com.skynet.jarvis.ui.cursor.ActKind
import com.skynet.jarvis.ui.cursor.ActionVisualizer
import kotlinx.coroutines.delay

/**
 * Generic eyes and fingers for any app, on top of [JarvisAccessibilityService]:
 * a compact snapshot of the current window plus tap / type / submit / scroll / search operations.
 */
object Screen {
    class Capture(val snap: ScreenSnapshot, private val infos: List<AccessibilityNodeInfo>) {
        fun info(n: UiNode): AccessibilityNodeInfo = infos[n.i]
    }

    class Unavailable : IllegalStateException("Accessibility is off. Turn on Skynet in Settings → Accessibility.")

    /** FR-30: an attempt to type or tap into a password / OTP / PIN field. The step hands off to the user. */
    class SecretFieldRefused : IllegalStateException("That's a password, OTP or PIN field.")

    private fun refuseSecret(c: Capture, n: UiNode) {
        if (!n.secret) return
        Audit.record(Category.ACCESSIBILITY, "Refused to use a password / OTP / PIN field", c.snap.pkg, dedupeMs = 0)
        throw SecretFieldRefused()
    }

    fun service(): JarvisAccessibilityService = JarvisAccessibilityService.instance ?: throw Unavailable()

    val available: Boolean get() = JarvisAccessibilityService.instance != null

    /** Snapshot of the window in front. ~5–30 ms on typical screens; capped so huge trees stay cheap. */
    fun capture(maxNodes: Int = 160, maxVisit: Int = 2500): Capture? {
        val svc = JarvisAccessibilityService.instance ?: return null
        val root = svc.appRoot() ?: return null
        val t0 = SystemClock.elapsedRealtime()
        val nodes = ArrayList<UiNode>()
        val infos = ArrayList<AccessibilityNodeInfo>()
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Boolean>>()
        stack.addLast(root to false)
        val r = Rect()
        var visited = 0
        while (stack.isNotEmpty() && visited < maxVisit && nodes.size < maxNodes) {
            val (n, underClickable) = stack.removeLast()
            visited++
            if (!n.isVisibleToUser) continue
            val desc = n.contentDescription?.toString()?.trim().orEmpty()
            val hint = n.hintText?.toString()?.trim().orEmpty()
            val viewId = n.viewIdResourceName?.substringAfter(":id/").orEmpty()
            // FR-30: a password / OTP / PIN field's contents never leave this function.
            val secret = SecretFields.isSecret(n.isPassword, n.isEditable, hint, viewId, desc)
            val text = n.text?.toString()?.trim().orEmpty().let { if (secret) SecretFields.mask(it) else it }
            val clickable = n.isClickable && n.isEnabled
            if (clickable || n.isEditable || n.isScrollable || n.isCheckable || text.isNotEmpty() || desc.isNotEmpty()) {
                n.getBoundsInScreen(r)
                nodes += UiNode(
                    i = nodes.size, text = text.take(120), desc = desc.take(120), hint = hint.take(60),
                    viewId = viewId,
                    cls = n.className?.toString()?.substringAfterLast('.').orEmpty(),
                    l = r.left, t = r.top, r = r.right, b = r.bottom,
                    clickable = clickable, editable = n.isEditable, scrollable = n.isScrollable,
                    focused = n.isFocused, selected = n.isSelected || n.isChecked,
                    underClickable = underClickable && !clickable,
                    secret = secret,
                    checkable = n.isCheckable, enabled = n.isEnabled, password = n.isPassword, // WS3: pruner + secret fields
                )
                infos += n
            }
            for (k in n.childCount - 1 downTo 0) n.getChild(k)?.let { stack.addLast(it to (underClickable || clickable)) }
        }
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg == SYSTEM_UI) dropOwnNotifications(nodes, infos)
        val bounds = svc.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
        val snap = ScreenSnapshot(pkg, bounds.width(), bounds.height(), nodes)
        DebugLog.log("SCREEN", "snapshot ${snap.pkg}: ${nodes.size} elements / $visited nodes in ${SystemClock.elapsedRealtime() - t0} ms")
        return Capture(snap, infos)
    }

    private const val SYSTEM_UI = "com.android.systemui"

    /**
     * The notification shade is open: Skynet's own task notification ("Skynet · Working on: …",
     * which lists the step being done, e.g. Tap “send”) must never be read or tapped by the agent.
     * Drops every element inside that notification's row (re-indexed in place).
     */
    private fun dropOwnNotifications(nodes: ArrayList<UiNode>, infos: ArrayList<AccessibilityNodeInfo>) {
        val rows = nodes.filter { it.text.startsWith(OWN_NOTIFICATION_PREFIX) || it.desc.startsWith(OWN_NOTIFICATION_PREFIX) }
            .mapNotNull { n ->
                var cur: AccessibilityNodeInfo? = infos[n.i]
                var depth = 0
                while (cur != null && !cur.isClickable && depth < 10) { cur = cur.parent; depth++ }
                (cur ?: infos[n.i]).let { r -> Rect().also(r::getBoundsInScreen) }
            }
        if (rows.isEmpty()) return
        val keep = nodes.indices.filter { i -> val n = nodes[i]; rows.none { it.contains(n.l, n.t, n.r, n.b) } }
        val kn = keep.mapIndexed { k, i -> nodes[i].copy(i = k) }
        val ki = keep.map { infos[it] }
        DebugLog.log("SCREEN", "ignored Skynet's own notification (${nodes.size - kn.size} elements)")
        nodes.clear(); nodes.addAll(kn)
        infos.clear(); infos.addAll(ki)
    }

    /** Every task notification title starts with this (agent/TaskNotifier). */
    const val OWN_NOTIFICATION_PREFIX = "Skynet · "

    /** Polls until [pkg] is in front with some content, or the timeout passes. */
    suspend fun waitForApp(pkg: String, timeoutMs: Long = 5_000): Capture? {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            val c = capture()
            if (c != null && c.snap.pkg == pkg && c.snap.nodes.size >= 3) return c
            delay(120)
        }
        return capture()?.takeIf { it.snap.pkg == pkg }
    }

    /** Polls the screen until [pick] finds something. */
    suspend fun <T> waitFor(timeoutMs: Long, pick: (Capture) -> T?): Pair<Capture, T>? {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            val c = capture()
            if (c != null) pick(c)?.let { return c to it }
            if (SystemClock.uptimeMillis() >= end) return null
            delay(150)
        }
    }

    /** FR-31/32: the agent cursor and the takeover checkpoint, around every act below (set by the Graph). */
    @Volatile var visualizer: ActionVisualizer = ActionVisualizer.None

    private suspend inline fun acting(n: UiNode?, label: String, kind: ActKind, act: () -> Boolean): Boolean {
        visualizer.before(n?.let { Rect(it.l, it.t, it.r, it.b) }, label, kind)
        var ok = false
        try { ok = act() } finally { visualizer.after(ok) }
        return ok
    }

    /** Click via the accessibility action (node or clickable ancestor), else a synthetic tap at its centre. */
    suspend fun click(c: Capture, n: UiNode): Boolean {
        refuseSecret(c, n)
        val svc = service()
        val ok = acting(n, "Tapping “${n.label.ifBlank { n.viewId }.take(24)}”", ActKind.TAP) {
            svc.click(c.info(n)) || (n.area > 0 && svc.tapAt((n.l + n.r) / 2f, (n.t + n.b) / 2f))
        }
        Audit.record(Category.ACCESSIBILITY, "Tapped \"${n.label.ifBlank { n.viewId }.take(40)}\"", c.snap.pkg, dedupeMs = 0)
        DebugLog.log("SCREEN", "tap #${n.i} \"${n.label.take(40)}\" → $ok")
        return ok
    }

    /** Puts [text] into an editable node (focus, then ACTION_SET_TEXT). */
    suspend fun setText(c: Capture, n: UiNode, text: String): Boolean {
        refuseSecret(c, n)
        val info = c.info(n)
        val ok = acting(n, "Typing", ActKind.TYPE) {
            info.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            if (!info.isFocused) info.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
            info.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }
        // Typed text is private: log only a short preview.
        Audit.record(Category.ACCESSIBILITY, "Typed text", "${preview(text)} into ${c.snap.pkg}", dedupeMs = 0)
        DebugLog.log("SCREEN", "type ${preview(text)} into #${n.i} → $ok")
        return ok
    }

    /** Presses the keyboard's action key (Search / Go / Enter) on the field. */
    suspend fun submit(c: Capture, n: UiNode): Boolean {
        val ok = acting(n, "Pressing enter", ActKind.SUBMIT) { c.info(n).performAction(AccessibilityAction.ACTION_IME_ENTER.id) }
        DebugLog.log("SCREEN", "submit #${n.i} → $ok")
        return ok
    }

    fun preview(text: String) = AgentProtocol.preview(text)

    // --- High-level operations, each self-contained and safe to call from any app ---

    /** Taps what the user called [target] ("Subscriptions", "first video", "सर्च"). [goal] gates risky buttons. */
    suspend fun tap(target: String, goal: String = target, timeoutMs: Long = 2_500): TapResult {
        service()
        val hit = waitFor(timeoutMs) { ScreenMatcher.find(it.snap, target) } ?: return TapResult.NotFound
        val (cap, node) = hit
        val label = node.label.ifBlank { node.viewId }
        if (!Safety.allowed(label, goal)) {
            Audit.record(Category.ACCESSIBILITY, "Refused to press \"${label.take(40)}\"", "goal didn't ask for it", dedupeMs = 0)
            DebugLog.log("SCREEN", "refused risky \"$label\" for goal \"$goal\"")
            return TapResult.Refused(label)
        }
        return if (click(cap, node)) TapResult.Tapped(label) else TapResult.NotFound
    }

    sealed interface TapResult {
        data class Tapped(val label: String) : TapResult
        data class Refused(val label: String) : TapResult
        data object NotFound : TapResult
    }

    /** Types into the focused (or first) text field; [submit] presses the keyboard action key. */
    suspend fun type(text: String, submit: Boolean): Boolean {
        service()
        val (cap, field) = waitFor(1_500) { ScreenMatcher.typingTarget(it.snap) } ?: return false
        if (!setText(cap, field, text)) return false
        if (submit) { delay(120); submit(cap, field) }
        return true
    }

    /** direction: down (see more below) | up | left | right. Uses the list's scroll action, else a swipe. */
    suspend fun scroll(direction: String): Boolean {
        val svc = service()
        val dir = direction.lowercase()
        val cap = capture()
        val list = cap?.let { ScreenMatcher.mainScrollable(it.snap) }
        val kind = when (dir) { "up" -> ActKind.SCROLL_UP; "left" -> ActKind.SCROLL_LEFT; "right" -> ActKind.SCROLL_RIGHT; else -> ActKind.SCROLL_DOWN }
        return acting(list, "Scrolling $dir", kind) {
            val action = if (dir == "down") AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            if (list != null && (dir == "down" || dir == "up") && cap.info(list).performAction(action)) {
                Audit.record(Category.ACCESSIBILITY, "Scrolled $dir", cap.snap.pkg, dedupeMs = 2_000)
            } else when (dir) {
                "up" -> svc.swipe(0.5f, 0.30f, 0.5f, 0.75f, 300)
                "left" -> svc.swipe(0.85f, 0.5f, 0.15f, 0.5f, 250)
                "right" -> svc.swipe(0.15f, 0.5f, 0.85f, 0.5f, 250)
                else -> svc.swipe(0.5f, 0.75f, 0.5f, 0.30f, 300)
            }
            true
        }
    }

    /**
     * Uses the search box of whatever app is in front: an editable "Search…" field, or a search
     * icon that opens one; then types [query] and submits.
     */
    suspend fun searchHere(query: String): Boolean {
        service()
        val (cap, box) = waitFor(2_500) { ScreenMatcher.findSearchBox(it.snap) } ?: return false
        var fieldCap = cap
        val field: UiNode = when (box) {
            is SearchBox.Field -> box.node
            is SearchBox.Opener -> {
                click(cap, box.node)
                val (c2, f) = waitFor(2_000) { c -> c.snap.nodes.firstOrNull { it.editable && it.focused } ?: ScreenMatcher.typingTarget(c.snap) }
                    ?: return false
                fieldCap = c2
                f
            }
        }
        if (!setText(fieldCap, field, query)) return false
        delay(150)
        if (submit(fieldCap, field)) return true
        // No IME action: tap the first suggestion that matches the query.
        val sugg = waitFor(1_200) { c -> c.snap.nodes.firstOrNull { !it.editable && it.tappable && Fuzzy.score(query, it.label) >= 80 } }
        return sugg?.let { (c, n) -> click(c, n) } ?: false
    }

    /** Does the screen show [query] anywhere (to verify an intent-based search actually happened)? */
    fun shows(c: Capture, query: String): Boolean {
        val q = Translit.norm(query)
        if (q.isEmpty()) return false
        return c.snap.nodes.any { Translit.norm(it.text).contains(q) || Translit.norm(it.desc).contains(q) }
    }
}
