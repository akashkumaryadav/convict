/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.vision

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.Display
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.skynet.jarvis.actions.JarvisAccessibilityService
import com.skynet.jarvis.brain.LlmBrain
import com.skynet.jarvis.core.DebugLog
import com.skynet.jarvis.core.Prefs
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * FR-38 on the phone: element crops from the accessibility service's screenshot.
 *
 * One screenshot per screen (the API is rate-limited), cropped in memory to each element's bounds; the
 * full frame is recycled at once and never leaves this class. FLAG_SECURE windows: on Android 14+ the
 * window screenshot reports them (ERROR_TAKE_SCREENSHOT_SECURE_WINDOW); older versions black them out,
 * so an all-black crop counts as secure too. Either way that app gets no crops for the rest of the session.
 *
 * NOTE: needs `android:canTakeScreenshot="true"` in res/xml/accessibility_config.xml, which this change
 * deliberately does NOT add (banking / UPI apps already flag Skynet's accessibility service; WS1 decides).
 * Without it every screenshot fails and this source returns no crops, so vision stays off.
 */
class AccessibilityCrops : CropSource<Bitmap> {
    private var frame: Bitmap? = null
    private var frameAt = 0L
    private var frameOffset = Rect()
    private val securePkgs = HashSet<String>()

    private fun pkg(): String = JarvisAccessibilityService.instance?.appRoot()?.packageName?.toString().orEmpty()

    override suspend fun secureWindow(): Boolean = synchronized(securePkgs) { pkg() in securePkgs }

    override suspend fun crop(l: Int, t: Int, r: Int, b: Int): Bitmap? {
        val full = frame() ?: return null
        val x = (l - frameOffset.left).coerceIn(0, full.width - 1)
        val y = (t - frameOffset.top).coerceIn(0, full.height - 1)
        val w = (r - l).coerceAtMost(full.width - x)
        val h = (b - t).coerceAtMost(full.height - y)
        if (w < 8 || h < 8) return null
        val c = Bitmap.createBitmap(full, x, y, w, h).copy(Bitmap.Config.ARGB_8888, false)
        if (allBlack(c)) { markSecure(); c.recycle(); return null }
        return c
    }

    override fun done() {
        frame?.recycle()
        frame = null
    }

    /** The current frame, re-taken when older than [FRAME_MS]. */
    private suspend fun frame(): Bitmap? {
        val now = SystemClock.uptimeMillis()
        frame?.let { if (now - frameAt < FRAME_MS && !it.isRecycled) return it }
        frame?.recycle(); frame = null
        val svc = JarvisAccessibilityService.instance ?: return null
        val shot = withTimeoutOrNull(1_500) { screenshot(svc) } ?: return null
        frame = shot
        frameAt = now
        return shot
    }

    private suspend fun screenshot(svc: AccessibilityService): Bitmap? = suspendCancellableCoroutine { cont ->
        val cb = object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                val hw = result.hardwareBuffer
                val bmp = Bitmap.wrapHardwareBuffer(hw, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                hw.close()
                if (cont.isActive) cont.resume(bmp)
            }

            override fun onFailure(errorCode: Int) {
                if (Build.VERSION.SDK_INT >= 34 && errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) markSecure()
                DebugLog.log("VISION", "screenshot failed ($errorCode)")
                if (cont.isActive) cont.resume(null)
            }
        }
        val window = if (Build.VERSION.SDK_INT >= 34) svc.windows.firstOrNull { it.isActive } else null
        if (window != null && Build.VERSION.SDK_INT >= 34) {
            window.getBoundsInScreen(frameOffset)
            svc.takeScreenshotOfWindow(window.id, svc.mainExecutor, cb)
        } else {
            frameOffset = Rect()
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, svc.mainExecutor, cb)
        }
    }

    private fun markSecure() {
        val p = pkg()
        if (p.isNotEmpty()) synchronized(securePkgs) { securePkgs += p }
        frame?.recycle(); frame = null
    }

    private fun allBlack(b: Bitmap): Boolean {
        val stepX = (b.width / 6).coerceAtLeast(1)
        val stepY = (b.height / 6).coerceAtLeast(1)
        var y = 0
        while (y < b.height) {
            var x = 0
            while (x < b.width) {
                if (b.getPixel(x, y) and 0x00FFFFFF != 0) return false
                x += stepX
            }
            y += stepY
        }
        return true
    }

    private companion object { const val FRAME_MS = 600L }
}

/** The installed Gemma 3n through [LlmBrain.describeImage]; available only when the owner turned it on. */
class LlmVisionModel(private val llm: LlmBrain, private val prefs: Prefs) : VisionModel<Bitmap> {
    override val available: Boolean
        get() = prefs.agentVision && VisionGate.isVisionModel(prefs.llmName) && llm.available

    override suspend fun describe(crop: Bitmap): String? = try {
        llm.describeImage(PROMPT, BitmapImageBuilder(crop).build())
    } finally {
        crop.recycle()
    }

    private companion object {
        const val PROMPT = "This is one button or icon from a phone app. Name it in 1 to 3 words (for example: search, like, share, menu). Reply with the name only."
    }
}
