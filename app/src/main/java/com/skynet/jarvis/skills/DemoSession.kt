/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.agent.TaskTracker
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.ResKind
import com.skynet.jarvis.core.Resources
import com.skynet.jarvis.exec.AssistantState
import com.skynet.jarvis.os.UiNode
import kotlinx.coroutines.launch

/**
 * The Android side of "watch me" (FR-40): feeds accessibility events to [WatchMe] only while recording,
 * shows the [RecordingCard], and ends the recording on Stop (Resources.releaseAll), the kill switch,
 * a screen lock or after [DemoRecorder.MAX_MS].
 *
 * Zero cost when idle: the service doesn't even receive click / text / scroll events then (they are
 * added to its event mask only while recording, and removed after); [active] is the one flag the
 * service checks per event. No screenshots and no coordinates are read, only the element that fired.
 */
object DemoSession {
    /** The only thing the accessibility service checks per event. */
    @Volatile var active = false
        private set

    private var flow: WatchMe? = null
    private val main = Handler(Looper.getMainLooper())
    private var token: Long? = null
    private var savedMask: Int? = null
    private var lockReceiver: BroadcastReceiver? = null
    private val timeout = Runnable { flow?.stop(DemoRecorder.StopReason.TIMEOUT); ended("time limit") }

    val watchMe: WatchMe? get() = flow

    fun bind(library: SkillLibrary, ctx: Context) {
        if (flow != null) return
        val own = ctx.packageName
        val labels = com.skynet.jarvis.os.AppIndex.get(ctx)
        val f = WatchMe(library, DemoRecorder(clock = System::currentTimeMillis, ownPkg = own, appLabel = { runCatching { labels.label(it) }.getOrNull() }))
        flow = f
        RecordingCard.bind(f)
        // The card follows the flow; once it leaves RECORDING (done by voice, text or the card) the events stop.
        kotlinx.coroutines.MainScope().launch {
            f.state.collect { st ->
                if (st.phase != WatchMe.Phase.RECORDING && f.phase != WatchMe.Phase.RECORDING) ended(st.phase.name.lowercase())
                RecordingCard.render(st)
            }
        }
    }

    /** "watch me" (Action.WatchMe through the Coordinator). Returns what to say. */
    fun start(ctx: Context, lang: String): String {
        val f = flow ?: return "Skills aren't ready yet."
        val svc = JarvisAccessibilityService.instance
            ?: return com.skynet.jarvis.core.Lang.t(lang, "Turn on Skynet's accessibility first, then say “watch me”.", "पहले Skynet की एक्सेसिबिलिटी चालू करें।")
        if (active) stopNow(DemoRecorder.StopReason.CANCELLED)
        val reply = f.start(svc.foregroundPackage, lang)
        listen(svc, true)
        active = true
        token = Resources.acquire(ResKind.SCREEN_EVENTS, "watch me", budgetMs = DemoRecorder.MAX_MS + 10_000) {
            // Forced release: Stop, the kill switch, memory pressure.
            main.post { flow?.stop(DemoRecorder.StopReason.STOPPED); ended("stopped") }
        }
        lockReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { flow?.stop(DemoRecorder.StopReason.LOCKED); ended("screen locked") }
        }.also { ctx.applicationContext.registerReceiver(it, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED) }
        main.postDelayed(timeout, DemoRecorder.MAX_MS)
        Audit.record(Category.ACCESSIBILITY, "Started watching you (watch me)", "taps, typing and scrolls; no screenshots", dedupeMs = 0)
        DebugLog.log("SKILL", "watch me: recording")
        main.post { RecordingCard.show() }
        return reply
    }

    /** From [JarvisAccessibilityService.onAccessibilityEvent], only while [active]. */
    fun onEvent(svc: AccessibilityService, e: AccessibilityEvent) {
        val f = flow ?: return
        // Skynet's own actions (a command run meanwhile) are not your demonstration.
        if (TaskTracker.shared.assistant.value == AssistantState.WORKING) return
        val pkg = e.packageName?.toString() ?: return
        val ev = toDemo(svc, e, pkg) ?: return
        f.onEvent(ev)
    }

    /** Recording is over (done, stopped, timed out): release everything; the card follows [WatchMe.state]. */
    fun ended(why: String) {
        if (!active) return
        active = false
        main.removeCallbacks(timeout)
        JarvisAccessibilityService.instance?.let { listen(it, false) }
        lockReceiver?.let { r -> runCatching { com.skynet.jarvis.core.JarvisApp.instance.unregisterReceiver(r) } }
        lockReceiver = null
        token?.let(Resources::release)
        token = null
        DebugLog.log("SKILL", "watch me: recording ended ($why)")
    }

    fun stopNow(reason: DemoRecorder.StopReason) {
        flow?.stop(reason)
        ended(reason.name.lowercase())
    }

    /** Adds the click / text / scroll events to the service's mask while recording, and takes them off after. */
    private fun listen(svc: AccessibilityService, on: Boolean) {
        runCatching {
            val info = svc.serviceInfo ?: return
            if (on) {
                savedMask = info.eventTypes
                info.eventTypes = info.eventTypes or EVENTS
            } else {
                info.eventTypes = savedMask ?: (info.eventTypes and EVENTS.inv())
                savedMask = null
            }
            svc.serviceInfo = info
        }.onFailure { DebugLog.log("SKILL", "event mask: ${it.message}") }
    }

    private const val EVENTS = AccessibilityEvent.TYPE_VIEW_CLICKED or AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED or
        AccessibilityEvent.TYPE_VIEW_SCROLLED

    private fun toDemo(svc: AccessibilityService, e: AccessibilityEvent, pkg: String): DemoEvent? {
        val at = System.currentTimeMillis()
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return DemoEvent.Window(pkg, at)
        val b = svc.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
        val src = e.source
        val node = nodeOf(src, e)
        return when (e.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> DemoEvent.Click(pkg, at, node, b.width(), b.height())
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                // Password fields report masked text; SecretField drops them anyway. Never logged.
                val text = if (node.password) "" else e.text?.joinToString("")?.takeIf { it.isNotEmpty() } ?: src?.text?.toString().orEmpty()
                DemoEvent.TextChanged(pkg, at, node, text, b.width(), b.height())
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> DemoEvent.Scrolled(pkg, at, node, e.scrollDeltaX, e.scrollDeltaY, b.width(), b.height())
            else -> null
        }
    }

    /** Just the element that fired the event, as a [UiNode] (same model as a screen snapshot). */
    private fun nodeOf(n: AccessibilityNodeInfo?, e: AccessibilityEvent): UiNode {
        val r = Rect()
        n?.getBoundsInScreen(r)
        val editable = n?.isEditable == true || e.className?.toString()?.endsWith("EditText") == true
        return UiNode(
            i = 0,
            text = if (editable) "" else (n?.text ?: e.text?.joinToString(" "))?.toString()?.trim().orEmpty().take(120),
            desc = (n?.contentDescription ?: e.contentDescription)?.toString()?.trim().orEmpty().take(120),
            hint = n?.hintText?.toString()?.trim().orEmpty().take(60),
            viewId = n?.viewIdResourceName?.substringAfter(":id/").orEmpty(),
            cls = (n?.className ?: e.className)?.toString()?.substringAfterLast('.').orEmpty(),
            l = r.left, t = r.top, r = r.right, b = r.bottom,
            clickable = n?.isClickable == true, editable = editable, scrollable = n?.isScrollable == true,
            password = e.isPassword || n?.isPassword == true,
        )
    }
}
