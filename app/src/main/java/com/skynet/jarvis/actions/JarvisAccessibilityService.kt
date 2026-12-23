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
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString() ?: return
            // Ignore the notification shade / keyboard popping over the real app.
            if (pkg != "com.android.systemui" && !pkg.contains("inputmethod") && !pkg.contains("honeyboard")) {
                foregroundPackage = pkg
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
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

    private fun click(node: AccessibilityNodeInfo): Boolean {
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
        @Volatile var instance: JarvisAccessibilityService? = null
            private set
    }
}
