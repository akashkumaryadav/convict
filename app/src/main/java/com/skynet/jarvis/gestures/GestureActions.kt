/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import android.view.KeyEvent
import android.widget.Toast
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.core.PendingActions
import com.skynet.jarvis.agent.TaskTracker
import com.skynet.jarvis.exec.Request
import com.skynet.jarvis.exec.Source
import kotlinx.coroutines.launch

/**
 * What a gesture will do, before doing it — lets Debug mode show it without performing (dry run).
 * @param scope where the mapping came from (this app / global / default)
 */
data class GesturePlan(
    val description: String,
    val target: GestureTarget? = null,
    val scope: MapScope? = null,
    val drivesOtherApp: Boolean = false,
    val run: () -> Unit,
)

/**
 * Turns recognised gestures into actions using the user's [GestureMap]: per-app override → global →
 * built-in default. Call [perform]/[plan] on the main thread; everything here is in-memory and
 * non-blocking (commands run on the app scope).
 *
 * Swipe defaults follow how you see your hand move: LEFT = back / previous, RIGHT = forward / next.
 */
class GestureActions(
    private val ctx: Context,
    private val onDisarm: () -> Unit = {},
    /** FR-34: start the air cursor (only gesture mode can; elsewhere, e.g. the editor's Test, nothing). */
    private val onAirCursor: () -> Unit = {},
) {
    private val app = ctx.applicationContext
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val vibrator = ctx.getSystemService(VibratorManager::class.java).defaultVibrator
    private val main = Handler(Looper.getMainLooper())
    private val lastCommandAt = HashMap<String, Long>()

    init { GestureMap.load(ctx) }

    private var lastA11yWarn = 0L

    fun foregroundApp(): String = JarvisAccessibilityService.instance?.foregroundPackage?.ifBlank { null } ?: "unknown"

    private fun scopePkg(pkg: String): String? = pkg.takeIf { it != "unknown" && it.isNotBlank() }

    fun perform(g: Gesture, pkg: String = foregroundApp()) {
        val plan = plan(g, pkg)
        val name = if (g is Gesture.Custom) "Recorded “${g.name}”" else g.kind?.label ?: "Armed"
        DebugLog.log("GESTURE", "$name in $pkg → ${plan.description}${plan.scope?.let { " [${it.name.lowercase()}]" } ?: ""}")
        val screenTarget = plan.drivesOtherApp || plan.target?.type?.let { it.screen && it != TargetType.COMMAND } == true
        if (screenTarget && JarvisAccessibilityService.instance == null && com.skynet.jarvis.safety.BankingMode.holdingOff) {
            // FR-28: stepped aside for a banking app. Say why once; voice keeps working for non-screen commands.
            com.skynet.jarvis.safety.BankingMode.takePauseNotice()?.let(::toast)
        } else if (plan.drivesOtherApp && JarvisAccessibilityService.instance == null) {
            val a11y = com.skynet.jarvis.actions.A11y
            if (a11y.canSelfHeal(ctx)) a11y.selfHeal(ctx)
            val now = System.currentTimeMillis()
            if (now - lastA11yWarn > 10 * 60_000) {
                lastA11yWarn = now
                com.skynet.jarvis.core.Notifications.info(ctx, "Gestures need accessibility: " + a11y.explain(ctx))
            }
        }
        if (plan.drivesOtherApp) {
            Audit.record(Category.ACCESSIBILITY, "Gesture: $name → ${plan.description}", pkg, source = "GestureActions", dedupeMs = 1_500)
        }
        if (g is Gesture.Circle) tick() // a light click per dial step, like a detent
        when (plan.target?.type) {
            // Command phrases are submitted to the Coordinator (full checks); confirm / cancel are controls.
            TargetType.COMMAND, TargetType.CONFIRM_PENDING, TargetType.CANCEL_PENDING -> plan.run()
            // Built-ins are latency-critical: the Coordinator's fast path (logged, stoppable, no card).
            else -> JarvisApp.graph.coordinator.fast(Source.GESTURE, plan.description, plan.run)
        }
    }

    fun plan(g: Gesture, pkg: String = foregroundApp()): GesturePlan {
        if (g is Gesture.Custom) return planCustom(g.id, pkg)
        val kind = g.kind ?: return GesturePlan("Armed (short buzz)") { buzz(30) }
        return plan(kind, pkg)
    }

    fun plan(kind: GestureKind, pkg: String = foregroundApp()): GesturePlan {
        val r = GestureMap.resolve(kind, scopePkg(pkg))
        return planFor(r.target, pkg).copy(target = r.target, scope = r.scope)
    }

    /** A recorded gesture: per-app override → global → nothing. */
    fun planCustom(id: String, pkg: String = foregroundApp()): GesturePlan {
        val r = GestureMap.resolveCustom(id, scopePkg(pkg))
        return planFor(r.target, pkg).copy(target = r.target, scope = r.scope)
    }

    /** The plan for one target in one app, ignoring the map (the editor's "Test"). */
    fun planFor(t: GestureTarget, pkg: String = foregroundApp()): GesturePlan {
        val a11y = JarvisAccessibilityService.instance
        if (t.type.screen && t.type != TargetType.COMMAND && a11y == null) {
            return GesturePlan("${t.label} — needs Accessibility for Skynet (off)") {}
        }
        return when (t.type) {
            TargetType.NONE -> GesturePlan("Nothing (not mapped)") {}
            TargetType.SMART_NEXT -> smart(true, pkg, a11y!!)
            TargetType.SMART_PREVIOUS -> smart(false, pkg, a11y!!)
            TargetType.BACK -> screen("Back") { a11y!!.back() }
            TargetType.FORWARD -> forward(pkg, a11y!!)
            TargetType.HOME -> screen("Home") { a11y!!.home() }
            TargetType.RECENTS -> screen("Recent apps") { a11y!!.recents() }
            TargetType.NOTIFICATIONS -> screen("Notification shade") { a11y!!.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) }
            TargetType.QUICK_SETTINGS -> screen("Quick settings") { a11y!!.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS) }
            TargetType.SCROLL_DOWN -> screen("Scroll down (swipe screen up)") { a11y!!.swipe(0.5f, 0.75f, 0.5f, 0.25f) }
            TargetType.SCROLL_UP -> screen("Scroll up (swipe screen down)") { a11y!!.swipe(0.5f, 0.25f, 0.5f, 0.75f) }
            TargetType.SWIPE_SCREEN_LEFT -> screen("Swipe screen left") { a11y!!.swipe(0.85f, 0.5f, 0.15f, 0.5f) }
            TargetType.SWIPE_SCREEN_RIGHT -> screen("Swipe screen right") { a11y!!.swipe(0.15f, 0.5f, 0.85f, 0.5f) }
            TargetType.SCREENSHOT -> screen("Screenshot", buzzMs = 40) { a11y!!.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT) }
            TargetType.LOCK_SCREEN -> screen("Lock screen", buzzMs = 60) { a11y!!.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) }
            TargetType.VOLUME_UP -> GesturePlan("Volume up") { volume(AudioManager.ADJUST_RAISE) }
            TargetType.VOLUME_DOWN -> GesturePlan("Volume down") { volume(AudioManager.ADJUST_LOWER) }
            TargetType.MUTE_TOGGLE -> GesturePlan("Mute / unmute") { volume(AudioManager.ADJUST_TOGGLE_MUTE); buzz(30) }
            TargetType.MEDIA_PLAY_PAUSE -> GesturePlan("Play / pause media") { mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); buzz(25) }
            TargetType.MEDIA_NEXT -> GesturePlan("Next track") { mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT); buzz(20) }
            TargetType.MEDIA_PREVIOUS -> GesturePlan("Previous track") { mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS); buzz(20) }
            TargetType.CONFIRM_PENDING -> GesturePlan("Confirm latest pending action") {
                buzz(60)
                if (answerOpenQuestion(true)) return@GesturePlan
                val job = PendingActions.takeLatest()
                if (job == null) DebugLog.log("GESTURE", "confirm: nothing pending")
                else JarvisApp.graph.scope.launch { job() }
            }
            TargetType.CANCEL_PENDING -> GesturePlan("Cancel latest pending action, or stop everything") {
                vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 20, 70, 20), -1))
                when {
                    answerOpenQuestion(false) -> Unit
                    PendingActions.takeLatest() != null -> DebugLog.log("GESTURE", "pending action cancelled")
                    else -> DebugLog.log("GESTURE", "nothing pending → stop everything (${JarvisApp.graph.coordinator.stopAll()} cancelled)")
                }
            }
            TargetType.DISARM -> GesturePlan("Disarm (hold open palm to re-arm)") { onDisarm(); buzz(15) }
            TargetType.AIR_CURSOR -> screen("Air cursor (☝ moves · pinch taps · ✌ scrolls · ✊ exits)", buzzMs = 40) { onAirCursor() }
            TargetType.STOP_GESTURES -> GesturePlan("Exit gesture mode") {
                buzz(120)
                ctx.stopService(Intent(ctx, GestureService::class.java))
            }
            TargetType.COMMAND -> commandPlan(t.command.orEmpty())
        }
    }

    private fun screen(desc: String, buzzMs: Long = 20, block: () -> Unit) =
        GesturePlan(desc, drivesOtherApp = true) { block(); buzz(buzzMs) }

    private fun smart(next: Boolean, pkg: String, a11y: JarvisAccessibilityService): GesturePlan = when (pkg) {
        in musicApps -> GesturePlan(if (next) "Next track" else "Previous track") {
            mediaKey(if (next) KeyEvent.KEYCODE_MEDIA_NEXT else KeyEvent.KEYCODE_MEDIA_PREVIOUS); buzz(20)
        }
        in verticalFeeds -> screen(if (next) "Next video (swipe up)" else "Previous video (swipe down)") {
            if (next) a11y.swipe(0.5f, 0.75f, 0.5f, 0.25f) else a11y.swipe(0.5f, 0.25f, 0.5f, 0.75f)
        }
        in pagers -> screen(if (next) "Next page / photo" else "Previous page / photo") {
            if (next) a11y.swipe(0.85f, 0.5f, 0.15f, 0.5f) else a11y.swipe(0.15f, 0.5f, 0.85f, 0.5f)
        }
        else -> screen(if (next) "Swipe screen left (next)" else "Back") {
            if (next) a11y.swipe(0.85f, 0.5f, 0.15f, 0.5f) else a11y.back()
        }
    }

    /**
     * Android has no global "forward". In a browser: tap its Forward button (toolbar, or inside the
     * ⋮ menu). Elsewhere: the smart "next" (track / reel / page / swipe).
     */
    private fun forward(pkg: String, a11y: JarvisAccessibilityService): GesturePlan =
        if (pkg in browsers) screen("Browser forward") { browserForward(a11y) } else smart(true, pkg, a11y)

    private fun browserForward(a11y: JarvisAccessibilityService) {
        a11y.findLabelled(FORWARD_LABELS)?.let { if (a11y.click(it)) return }
        val menu = a11y.findLabelled(MENU_LABELS)
        if (menu == null || !a11y.click(menu)) { DebugLog.log("GESTURE", "forward: no Forward button or menu found"); return }
        main.postDelayed({
            val fwd = a11y.findLabelled(FORWARD_LABELS)
            if (fwd == null || !a11y.click(fwd)) {
                DebugLog.log("GESTURE", "forward: nothing to go forward to")
                a11y.back() // close the menu we opened
            }
        }, 350)
    }

    private fun commandPlan(text: String): GesturePlan {
        if (text.isBlank()) return GesturePlan("Command (empty — edit the mapping)") {}
        val known = GestureCommands.cached(text)
        val desc = when {
            known == null -> "Run “$text”"
            GestureCommands.outbound(known) -> "Ask first: ${known.description ?: text}"
            else -> known.description ?: "Run “$text”"
        }
        return GesturePlan(desc, drivesOtherApp = true) { runCommand(text) }
    }

    /** 👍 / 👎 answers the task card's open "Shall I?" question, if there is one. */
    private fun answerOpenQuestion(yes: Boolean): Boolean {
        val c = TaskTracker.shared.current?.confirmation ?: return false
        val won = TaskTracker.shared.resolve(c.id, yes)
        DebugLog.log("GESTURE", "${if (yes) "👍" else "👎"} answered \"${c.question}\" → ${if (won) "done" else "stale"}")
        return won
    }

    /**
     * Runs a phrase through the Coordinator like a voice command. Anything outbound or destructive is
     * never run silently: the task card / notification asks first (👍 also confirms, 👎 declines).
     */
    private fun runCommand(text: String) {
        val now = SystemClock.uptimeMillis()
        val k = text.lowercase()
        if (now - (lastCommandAt[k] ?: 0L) < COMMAND_DEBOUNCE_MS) return // knob steps / repeats don't spam
        lastCommandAt[k] = now
        buzz(25)
        val graph = JarvisApp.graph
        graph.scope.launch {
            val a = runCatching { GestureCommands.analyze(text) }.getOrElse {
                DebugLog.log("GESTURE", "command \"$text\" failed: ${it.message}"); return@launch
            }
            val rule = a.rule
            if (rule == null) {
                DebugLog.log("GESTURE", "command \"$text\" not understood (${a.source})")
                toast("Gesture command not understood: “$text”")
                return@launch
            }
            val r = graph.coordinator.run(Request(
                Source.GESTURE, rule, a.lang, id = "gesture:$k:${now / COMMAND_DEBOUNCE_MS}",
                title = a.description ?: text, summary = "Gesture asks: ${a.description ?: text}",
            ))
            DebugLog.log("GESTURE", "command \"$text\" → ${r.status}: ${r.reply} (${a.source})")
        }
    }

    private fun toast(t: String) = main.post { Toast.makeText(app, t, Toast.LENGTH_SHORT).show() }

    private fun volume(direction: Int) = audio.adjustSuggestedStreamVolume(
        direction, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI,
    )

    private fun mediaKey(code: Int) {
        val t = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
    }

    private fun tick() = vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))

    private fun buzz(ms: Long) = vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))

    companion object {
        private const val COMMAND_DEBOUNCE_MS = 1_000L

        val verticalFeeds = setOf(
            "com.google.android.youtube", "com.instagram.android", "com.zhiliaoapp.musically",
            "in.mohalla.video", "com.eterno.shortvideos", "com.facebook.katana", "com.snapchat.android",
        )
        val musicApps = setOf(
            "com.spotify.music", "com.google.android.apps.youtube.music", "com.jio.media.jiobeats",
            "com.bsbportal.music", "com.gaana", "com.amazon.mp3", "com.apple.android.music",
        )
        val browsers = setOf(
            "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.sec.android.app.sbrowser",
            "com.sec.android.app.sbrowser.beta", "org.mozilla.firefox", "org.mozilla.firefox_beta",
            "com.microsoft.emmx", "com.brave.browser", "com.opera.browser", "com.duckduckgo.mobile.android",
        )
        private val FORWARD_LABELS = listOf("Forward", "Go forward")
        private val MENU_LABELS = listOf(
            "More options", "Customize and control Google Chrome", "Open menu", "Menu", "Main menu", "Tools", "Settings and more",
        )
        val pagers = setOf(
            "com.sec.android.gallery3d", "com.google.android.apps.photos", "com.adobe.reader",
            "com.google.android.apps.docs", "com.amazon.kindle", "com.samsung.android.app.notes",
            "com.microsoft.office.officehubrow", "com.google.android.apps.books",
        )
    }
}
