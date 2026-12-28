package com.capsopasme.scanner.feature.scan

import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.vision.CameraFrame
import com.capsopasme.scanner.core.vision.LiveOutlineDetector
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Follows the page through the camera's frames.
 *
 * It runs on its own thread and only ever holds the newest frame, so however long detection takes,
 * the viewfinder never waits for it.
 */
internal class OutlineAnalyzer @Inject constructor(private val detector: LiveOutlineDetector) : ImageAnalysis.Analyzer {
    val throttle = AnalysisThrottle()

    private val tracker = OutlineTracker()
    private val scene = SceneChange()
    private var lastRunMs = 0L

    private val _outline = MutableStateFlow<Quad?>(null)

    /** The page in the viewfinder, or null when there is none. */
    val outline: StateFlow<Quad?> = _outline.asStateFlow()

    /** Stops detection while a photo is processed, which leaves the processor to that. */
    @Volatile
    var isPaused = false

    override fun analyze(image: ImageProxy) = image.use {
        val started = SystemClock.elapsedRealtime()
        if (isPaused || !throttle.isDue(started)) return@use
        val luma = image.planes[0]
        val changed = scene.hasChanged(luma.buffer, image.width, image.height, luma.rowStride)
        // Phone on a stand, page found: once a second is plenty.
        if (!changed && _outline.value != null && started - lastRunMs < STILL_INTERVAL_MS) return@use
        lastRunMs = started
        val detected = detector.detect(image.toCameraFrame())
        throttle.onFinished(started, SystemClock.elapsedRealtime())
        _outline.value = tracker.update(detected)
    }

    /** Forgets the page, for when the camera has been away. Call it on the thread that analyses frames. */
    fun reset() {
        tracker.reset()
        _outline.value = null
    }

    private fun ImageProxy.toCameraFrame(): CameraFrame {
        val (y, u, v) = planes
        return CameraFrame(
            width = width,
            height = height,
            y = y.buffer,
            yStride = y.rowStride,
            u = u.buffer,
            v = v.buffer,
            chromaStride = u.rowStride,
            chromaPixelStride = u.pixelStride,
            rotationDegrees = imageInfo.rotationDegrees,
        )
    }

    private companion object {
        const val STILL_INTERVAL_MS = 1000L
    }
}
