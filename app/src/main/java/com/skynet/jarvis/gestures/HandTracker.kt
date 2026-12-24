/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.gestures

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.skynet.jarvis.audit.Audit
import com.skynet.jarvis.audit.Category
import com.skynet.jarvis.core.ResKind
import com.skynet.jarvis.core.Resources
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import java.util.concurrent.Executors

/**
 * Front camera → MediaPipe Hand Landmarker (21 points) → callback.
 * Battery saver: ~5 fps while no hand is visible (~3 fps after a minute), full rate once a hand appears.
 * Debug mode passes a [preview] surface to also show the camera feed (4:3, same as analysis,
 * so the landmark overlay lines up).
 *
 * FR-25: the open camera is a CAMERA handle in [Resources]. Gesture mode's handle is sticky (you
 * switched it on; a stop leaves it, the kill switch closes it); preview screens' handles are not.
 * FR-26: [degraded] caps the frame rate (~10 fps) while the power policy says so.
 */
class HandTracker(
    private val ctx: Context,
    private val owner: LifecycleOwner,
    private val preview: Preview.SurfaceProvider? = null,
    private val throttleIdle: Boolean = true,
    private val feature: String = "Gesture mode",
    private val sticky: Boolean = throttleIdle,
    private val onStatus: (String) -> Unit = {},
    private val onHand: (List<P>?, Long) -> Unit,
) {
    private val bound = mutableListOf<UseCase>()
    @Volatile private var closed = false
    /** Power policy: run at a lower frame rate (phone warm, battery saver, memory low). */
    @Volatile var degraded = false
    private val camera = Resources.slot(ResKind.CAMERA, feature)
    @Volatile var frames = 0L
        private set
    private val exec = Executors.newSingleThreadExecutor()
    private var landmarker: HandLandmarker? = null
    private var onGpu = false
    private var gpuFailures = 0
    private var provider: ProcessCameraProvider? = null
    private var frame = 0L
    @Volatile private var lastHandAt = 0L
    @Volatile var fps = 0f
        private set
    private var fpsWindowStart = 0L
    private var fpsFrames = 0

    private fun build(delegate: Delegate) = HandLandmarker.createFromOptions(
        ctx,
        HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(
                BaseOptions.builder().setModelAssetPath("hand_landmarker.task").setDelegate(delegate).build()
            )
            .setRunningMode(RunningMode.VIDEO)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.6f)
            .setMinHandPresenceConfidence(0.6f)
            .setMinTrackingConfidence(0.5f)
            .build()
    )

    /** @return false if the hand model couldn't be loaded. */
    fun start(): Boolean {
        landmarker = runCatching { build(Delegate.GPU).also { onGpu = true } }
            .recoverCatching { Log.w("Skynet", "GPU delegate failed, using CPU", it); onGpu = false; build(Delegate.CPU) }
            .getOrElse { Log.e("Skynet", "hand landmarker unavailable", it); return false }

        Audit.expect(Category.CAMERA, feature)
        camera.acquire(budgetMs = if (sticky) null else ResKind.CAMERA.budgetMs, sticky = sticky) {
            ContextCompat.getMainExecutor(ctx).execute { close() }
        }
        onStatus("Opening front camera…")
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            if (closed) return@addListener
            val p = future.get().also { provider = it }
            val fourByThree = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                .build()
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(fourByThree)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(exec, ::analyze)
            val cases = buildList {
                if (preview != null) add(Preview.Builder().setResolutionSelector(fourByThree).build().also { it.setSurfaceProvider(preview) })
                add(analysis)
            }
            runCatching {
                // Only our own use cases — never unbindAll(), which would kill another screen's camera.
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, *cases.toTypedArray())
                bound += cases
            }.onSuccess { onStatus("Camera on — waiting for frames…") }
             .onFailure { Log.e("Skynet", "camera bind failed", it); onStatus("Camera failed: ${it.message}") }
        }, ContextCompat.getMainExecutor(ctx))
        return true
    }

    private fun analyze(img: ImageProxy) {
        analyzeFrame(img)
        // Battery: while no hand is visible, park the analyzer thread after each frame. With
        // KEEP_ONLY_LATEST, frames that arrive meanwhile are dropped *before* CameraX converts them
        // to RGBA, so idle scanning costs ~5 fps (≈3 fps after a minute) of work, not 30.
        if (throttleIdle && !closed) {
            val sinceHand = SystemClock.uptimeMillis() - lastHandAt
            if (sinceHand > 2000) runCatching { Thread.sleep(if (sinceHand > 60_000) DEEP_IDLE_SLEEP_MS else IDLE_SLEEP_MS) }
            else if (degraded) runCatching { Thread.sleep(DEGRADED_SLEEP_MS) }
        }
    }

    private fun analyzeFrame(img: ImageProxy) {
        img.use {
            val lm = landmarker ?: return
            frame++
            frames++
            val now = SystemClock.uptimeMillis()

            val bitmap = frameBitmap(img)
            val opts = optionsFor(img.imageInfo.rotationDegrees)
            val result = try {
                lm.detectForVideo(BitmapImageBuilder(bitmap).build(), opts, now).also { gpuFailures = 0 }
            } catch (t: Throwable) {
                // Some GPU drivers reject the TFLite GL delegate at run time. After a few failed
                // frames, fall back to CPU so detection keeps working instead of silently failing.
                if (onGpu && ++gpuFailures >= 3) {
                    Log.w("Skynet", "GPU hand tracking failing, switching to CPU", t)
                    onGpu = false
                    try { lm.close() } catch (_: Throwable) {}
                    landmarker = runCatching { build(Delegate.CPU) }.getOrNull()
                }
                null
            }
            val rot = img.imageInfo.rotationDegrees
            lastRotation = rot
            // MediaPipe returns landmarks in the sensor's frame; turn them upright so "up" is up
            // (the S25 front camera reports 270°: without this, swipes and the knob read sideways).
            val hand = result?.landmarks()?.firstOrNull()?.map { upright(it.x(), it.y(), it.z(), rot) }
            if (hand != null) lastHandAt = now

            fpsFrames++
            if (now - fpsWindowStart >= 1000) {
                fps = fpsFrames * 1000f / (now - fpsWindowStart).coerceAtLeast(1)
                fpsFrames = 0; fpsWindowStart = now
            }
            onHand(hand, now)
        }
    }

    // Reused per frame (analysis thread only): avoids a ~1.2 MB bitmap allocation + GC churn every frame.
    private var reuse: Bitmap? = null
    private var opts: ImageProcessingOptions? = null
    private var optsRotation = -1

    private fun frameBitmap(img: ImageProxy): Bitmap {
        val plane = img.planes[0]
        // Fast path only for tightly packed RGBA rows; padded rows fall back to CameraX's converter.
        if (plane.pixelStride != 4 || plane.rowStride != img.width * 4) return img.toBitmap()
        val b = reuse?.takeIf { it.width == img.width && it.height == img.height }
            ?: Bitmap.createBitmap(img.width, img.height, Bitmap.Config.ARGB_8888).also { reuse = it }
        plane.buffer.rewind()
        b.copyPixelsFromBuffer(plane.buffer)
        return b
    }

    private fun optionsFor(rotation: Int): ImageProcessingOptions {
        opts?.takeIf { optsRotation == rotation }?.let { return it }
        return ImageProcessingOptions.builder().setRotationDegrees(rotation).build().also { opts = it; optsRotation = rotation }
    }

    fun lastHandSeenAt() = lastHandAt

    @Volatile var lastRotation = 0
        private set

    companion object {
        private const val IDLE_SLEEP_MS = 170L
        private const val DEEP_IDLE_SLEEP_MS = 300L
        /** Degraded mode with a hand in view: ≈10 fps instead of the full rate. */
        private const val DEGRADED_SLEEP_MS = 70L

        /** Rotate a normalized sensor-frame point clockwise by [deg] into the upright frame. */
        fun upright(x: Float, y: Float, z: Float, deg: Int): P = when (((deg % 360) + 360) % 360) {
            90 -> P(1f - y, x, z)
            180 -> P(1f - x, 1f - y, z)
            270 -> P(y, 1f - x, z)
            else -> P(x, y, z)
        }
    }

    /** Call on the main thread. */
    fun close() {
        if (closed) return
        closed = true
        runCatching { provider?.unbind(*bound.toTypedArray()) }
        bound.clear()
        camera.release()
        Audit.unexpect(Category.CAMERA, feature)
        exec.execute {
            // MediaPipe can throw from close() when its GPU graph already failed; an uncaught
            // throw here runs on a pool thread and would kill the whole app.
            try { landmarker?.close() } catch (t: Throwable) { Log.w("Skynet", "hand landmarker close failed", t) }
            landmarker = null
        }
        exec.shutdown()
    }
}
