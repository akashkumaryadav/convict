package com.skynet.jarvis.gestures

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import android.view.KeyEvent
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.core.JarvisApp
import com.skynet.jarvis.core.PendingActions
import kotlinx.coroutines.launch

/**
 * What each gesture does, depending on the app in front.
 * Convention: hand moves LEFT = "next / forward", hand moves RIGHT = "back / previous".
 * Edit the package sets below to taste.
 */
class GestureActions(private val ctx: Context) {
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val vibrator = ctx.getSystemService(VibratorManager::class.java).defaultVibrator

    private val verticalFeeds = setOf(
        "com.google.android.youtube", "com.instagram.android", "com.zhiliaoapp.musically",
        "in.mohalla.video", "com.eterno.shortvideos", "com.facebook.katana", "com.snapchat.android",
    )
    private val musicApps = setOf(
        "com.spotify.music", "com.google.android.apps.youtube.music", "com.jio.media.jiobeats",
        "com.bsbportal.music", "com.gaana", "com.amazon.mp3", "com.apple.android.music",
    )
    private val pagers = setOf(
        "com.sec.android.gallery3d", "com.google.android.apps.photos", "com.adobe.reader",
        "com.google.android.apps.docs", "com.amazon.kindle", "com.samsung.android.app.notes",
        "com.microsoft.office.officehubrow", "com.google.android.apps.books",
    )

    fun perform(g: Gesture) {
        when (g) {
            is Gesture.Knob -> audio.adjustSuggestedStreamVolume(
                if (g.step > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                AudioManager.USE_DEFAULT_STREAM_TYPE,
                AudioManager.FLAG_SHOW_UI,
            )
            is Gesture.Swipe -> swipe(g.dir)
            Gesture.Armed -> buzz(30)
            Gesture.ThumbsUp -> {
                buzz(60)
                PendingActions.takeLatest()?.let { job -> JarvisApp.graph.scope.launch { job() } }
            }
            Gesture.Exit -> {
                buzz(120)
                ctx.stopService(Intent(ctx, GestureService::class.java))
            }
        }
    }

    private fun swipe(dir: Dir) {
        val a11y = JarvisAccessibilityService.instance ?: return
        val next = dir == Dir.LEFT
        val pkg = a11y.foregroundPackage
        when (pkg) {
            in musicApps -> mediaKey(if (next) KeyEvent.KEYCODE_MEDIA_NEXT else KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            in verticalFeeds ->
                if (next) a11y.swipe(0.5f, 0.75f, 0.5f, 0.25f) else a11y.swipe(0.5f, 0.25f, 0.5f, 0.75f)
            in pagers ->
                if (next) a11y.swipe(0.85f, 0.5f, 0.15f, 0.5f) else a11y.swipe(0.15f, 0.5f, 0.85f, 0.5f)
            else ->
                if (next) a11y.swipe(0.85f, 0.5f, 0.15f, 0.5f) else a11y.back()
        }
        buzz(20)
    }

    private fun mediaKey(code: Int) {
        val t = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
    }

    private fun buzz(ms: Long) = vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
}
