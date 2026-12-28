/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.actions

import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.skynet.jarvis.agent.TaskOverlay
import com.skynet.jarvis.safety.BankingMode
import com.skynet.jarvis.safety.ProtectedApps
import kotlinx.coroutines.delay

/**
 * Skynet's hands: knows which app is in front, taps buttons in other apps,
 * performs Back/Recents and synthetic swipes. Enabling it also lets Skynet
 * open activities from the background (Android exempts bound accessibility services).
 */
class JarvisAccessibilityService : AccessibilityService() {

    @Volatile var foregroundPackage: String = ""
        private set

    override fun onServiceConnected() {
        instance = this
        // Know the app in front right away, not only after the next window change.
        rootInActiveWindow?.packageName?.toString()?.let { if (!isOverlayPackage(it)) foregroundPackage = it }
        com.skynet.jarvis.core.DebugLog.log("A11Y", "service connected")
        Audit.record(Category.ACCESSIBILITY, "Accessibility service connected", dedupeMs = 0)
        BankingMode.onServiceConnected()
        if (ProtectedApps.isProtected(foregroundPackage)) BankingMode.onProtectedForeground(foregroundPackage)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // FR-40 "watch me": one flag check when not recording (WS4).
        if (com.skynet.jarvis.skills.DemoSession.active) com.skynet.jarvis.skills.DemoSession.onEvent(this, event)
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val pkg = event.packageName?.toString() ?: return
                // Ignore the notification shade / keyboard popping over the real app, and our own task card.
                if (!isOverlayPackage(pkg) && !(pkg == packageName && !isAppWindow(event.windowId))) foregroundPackage = pkg
                // FR-28: a banking / UPI app came up (from the launcher, a notification…): step aside at once.
                if (ProtectedApps.isProtected(pkg)) BankingMode.onProtectedForeground(pkg)
            }
            // Keyboard up/down: keep the live task card above it (only while the card is shown).
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> if (TaskOverlay.showing) TaskOverlay.onWindowsChanged()
        }
    }

    /**
     * Root of the window the user is looking at: the active window, unless that is the
     * notification shade, the keyboard or Skynet's own task card — then the top application window underneath.
     */
    fun appRoot(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null && !isOverlayPackage(active.packageName?.toString().orEmpty()) && !isOwnOverlay(active)) return active
        return windows.asSequence()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }
            .mapNotNull { it.root }
            .firstOrNull { !isOwnOverlay(it) } ?: active?.takeUnless { isOwnOverlay(it) }
    }

    /** A node from one of Skynet's own overlay windows (the live task card): never read or tapped by the agent. */
    fun isOwnOverlay(node: AccessibilityNodeInfo): Boolean =
        node.packageName?.toString() == packageName && !isAppWindow(node.windowId)

    private fun isAppWindow(windowId: Int): Boolean =
        runCatching { windows.firstOrNull { it.id == windowId }?.type }.getOrNull()
            .let { it == null || it == AccessibilityWindowInfo.TYPE_APPLICATION }

    fun globalAction(action: Int, what: String): Boolean =
        performGlobalAction(action).also { Audit.record(Category.ACCESSIBILITY, what, dedupeMs = 2_000) }

    /** Synthetic tap at screen pixels (for elements that don't expose a click action, e.g. web/Compose content). */
    fun tapAt(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build()
        return dispatchPastCard(g, 60, covered = TaskOverlay.covers(x, y))
    }

    /**
     * Synthetic gestures must reach the app, never Skynet's own task card: if the card is in the way,
     * it is made touch-transparent for the gesture's duration first.
     */
    private fun dispatchPastCard(g: GestureDescription, durationMs: Long, covered: Boolean): Boolean {
        com.skynet.jarvis.ui.cursor.TouchWatch.own.dispatched(durationMs + PASS_THROUGH_LEAD_MS) // FR-32: not the user's touch
        if (!covered) return dispatchGesture(g, null, null)
        main.post {
            TaskOverlay.passThrough(durationMs + PASS_THROUGH_EXTRA_MS)
            main.postDelayed({ dispatchGesture(g, null, null) }, PASS_THROUGH_LEAD_MS)
        }
        return true
    }

    /** A prepared gesture (the air cursor's press / drag strokes), past the task card like every synthetic touch. */
    fun dispatch(g: GestureDescription, durationMs: Long): Boolean = dispatchPastCard(g, durationMs, covered = TaskOverlay.showing)

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        main.post { TaskOverlay.onServiceGone() }
        com.skynet.jarvis.core.DebugLog.log("A11Y", "service unbound")
        Audit.record(Category.ACCESSIBILITY, "Accessibility service disconnected", dedupeMs = 0)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        TaskOverlay.onServiceGone()
        super.onDestroy()
    }

    fun back() = performGlobalAction(GLOBAL_ACTION_BACK).also { Audit.record(Category.ACCESSIBILITY, "Pressed Back", dedupeMs = 2_000) }
    fun home() = performGlobalAction(GLOBAL_ACTION_HOME).also { Audit.record(Category.ACCESSIBILITY, "Pressed Home", dedupeMs = 2_000) }
    fun recents() = performGlobalAction(GLOBAL_ACTION_RECENTS).also { Audit.record(Category.ACCESSIBILITY, "Opened Recents", dedupeMs = 2_000) }

    /** Synthetic finger swipe in screen fractions (0..1). */
    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 220) {
        Audit.record(Category.ACCESSIBILITY, "Swiped the screen", dedupeMs = 2_000)
        val dm = resources.displayMetrics
        val path = Path().apply {
            moveTo(x1 * dm.widthPixels, y1 * dm.heightPixels)
            lineTo(x2 * dm.widthPixels, y2 * dm.heightPixels)
        }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        dispatchPastCard(g, durationMs, covered = TaskOverlay.showing)
    }

    /** Polls the active window until a matching button appears, then clicks it. */
    suspend fun clickWhenAvailable(
        packageName: String,
        viewIds: List<String>,
        descriptions: List<String>,
        timeoutMs: Long,
    ): Boolean {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            val root = rootInActiveWindow
            if (root != null && root.packageName?.toString() == packageName) {
                val node = viewIds.firstNotNullOfOrNull { id ->
                    root.findAccessibilityNodeInfosByViewId(id).firstOrNull()
                } ?: findByDescription(root, descriptions)
                if (node != null && click(node)) {
                    Audit.record(Category.ACCESSIBILITY, "Tapped a button", packageName, dedupeMs = 0)
                    return true
                }
            }
            delay(250)
        }
        return false
    }

    /** Clicks the node or its nearest clickable ancestor. */
    fun click(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        while (cur != null) {
            if (cur.isClickable && cur.isEnabled) return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            cur = cur.parent
        }
        return false
    }

    /**
     * First visible, enabled node in the app window whose content description or text equals one of
     * [labels] (ignoring case) — e.g. a browser's "Forward" button.
     */
    fun findLabelled(labels: List<String>): AccessibilityNodeInfo? {
        val root = appRoot() ?: return null
        val stack = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        var seen = 0
        while (stack.isNotEmpty() && seen++ < 2_000) {
            val n = stack.removeLast()
            val desc = n.contentDescription?.toString()
            val text = n.text?.toString()
            if (n.isVisibleToUser && n.isEnabled && labels.any { it.equals(desc, ignoreCase = true) || it.equals(text, ignoreCase = true) }) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let(stack::add)
        }
        return null
    }

    private fun findByDescription(root: AccessibilityNodeInfo, descriptions: List<String>): AccessibilityNodeInfo? {
        val stack = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            val desc = n.contentDescription?.toString()
            if (desc != null && descriptions.any { it.equals(desc, ignoreCase = true) }) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let(stack::add)
        }
        return null
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    companion object {
        private const val PASS_THROUGH_LEAD_MS = 48L
        private const val PASS_THROUGH_EXTRA_MS = 300L

        fun isOverlayPackage(pkg: String) =
            pkg == "com.android.systemui" || pkg.contains("inputmethod") || pkg.contains("honeyboard") || pkg.contains("keyboard")

        @Volatile var instance: JarvisAccessibilityService? = null
            private set
    }
}
