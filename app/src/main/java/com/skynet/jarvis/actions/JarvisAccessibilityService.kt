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
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString() ?: return
            // Ignore the notification shade / keyboard popping over the real app.
            if (!isOverlayPackage(pkg)) foregroundPackage = pkg
        }
    }

    /**
     * Root of the window the user is looking at: the active window, unless that is the
     * notification shade or the keyboard — then the top application window underneath.
     */
    fun appRoot(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null && !isOverlayPackage(active.packageName?.toString().orEmpty())) return active
        return windows.asSequence()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }
            .mapNotNull { it.root }
            .firstOrNull() ?: active
    }

    fun globalAction(action: Int, what: String): Boolean =
        performGlobalAction(action).also { Audit.record(Category.ACCESSIBILITY, what, dedupeMs = 2_000) }

    /** Synthetic tap at screen pixels (for elements that don't expose a click action, e.g. web/Compose content). */
    fun tapAt(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        return dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build(),
            null, null,
        )
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        com.skynet.jarvis.core.DebugLog.log("A11Y", "service unbound")
        Audit.record(Category.ACCESSIBILITY, "Accessibility service disconnected", dedupeMs = 0)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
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
        dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
                .build(),
            null, null
        )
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

    companion object {
        fun isOverlayPackage(pkg: String) =
            pkg == "com.android.systemui" || pkg.contains("inputmethod") || pkg.contains("honeyboard") || pkg.contains("keyboard")

        @Volatile var instance: JarvisAccessibilityService? = null
            private set
    }
}
