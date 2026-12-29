package com.capsopasme.scanner.feature.scan

import android.content.Context
import android.os.PowerManager
import android.os.Process
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.TorchState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.asFlow
import com.capsopasme.scanner.core.data.CaptureFolder
import com.capsopasme.scanner.core.model.Quad
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.suspendCancellableCoroutine

/** The camera as the scan screen needs it. */
internal interface ScanCamera : AutoCloseable {
    val surfaceRequest: StateFlow<SurfaceRequest?>

    /** The page in the viewfinder, in upright coordinates. */
    val outline: StateFlow<Quad?>

    /** Whether the page lies still enough to be photographed without being asked. */
    val autoShutter: StateFlow<AutoShutter.State>

    /** Null until the camera is open. */
    val features: StateFlow<Features?>

    /** Keeps the camera open until cancelled. Throws [CameraUnavailable] if it cannot be opened. */
    suspend fun run(owner: LifecycleOwner)

    /** @throws IOException if no photo could be taken. */
    suspend fun takePhoto(): File

    fun setTorch(on: Boolean)

    /** Focuses and exposes for a point given in the coordinates of the camera's surface. */
    fun focusOn(x: Float, y: Float)

    /** Stops looking for pages, for as long as something more important is running. */
    fun setDetectionPaused(paused: Boolean)

    data class Features(
        val hasTorch: Boolean,
        val isTorchOn: Boolean,
        /** Page detection is off until the phone has cooled down. */
        val isTooHot: Boolean = false,
    )
}

internal class CameraUnavailable(cause: Throwable?) : Exception("No usable camera", cause)

internal class CameraXScanCamera @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:CaptureFolder private val folder: File,
    private val analyzer: OutlineAnalyzer,
) : ScanCamera {
    private val analysisThread = Executors.newSingleThreadExecutor { work ->
        Thread({
            Process.setThreadPriority(ANALYSIS_PRIORITY)
            work.run()
        }, "page-detection")
    }

    private val _surfaceRequest = MutableStateFlow<SurfaceRequest?>(null)
    override val surfaceRequest = _surfaceRequest.asStateFlow()
    override val outline get() = analyzer.outline
    override val autoShutter get() = analyzer.autoShutter

    private val _features = MutableStateFlow<ScanCamera.Features?>(null)
    override val features = _features.asStateFlow()

    private var camera: Camera? = null

    // All three streams use the sensor's own 4:3 shape and so show exactly the same scene, which
    // lets an outline found in one be drawn on, or cropped from, another.
    private val preview = Preview.Builder().setResolutionSelector(fourByThree()).build()
        .apply { setSurfaceProvider { _surfaceRequest.value = it } }

    private val capture = ImageCapture.Builder()
        .setResolutionSelector(fourByThree(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY))
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
        .setJpegQuality(JPEG_QUALITY)
        .build()

    private val analysis = ImageAnalysis.Builder()
        .setResolutionSelector(
            fourByThree(ResolutionStrategy(ANALYSIS_SIZE, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)),
        )
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .build()

    override suspend fun run(owner: LifecycleOwner) {
        val power = context.getSystemService(PowerManager::class.java)
        val heat = MutableStateFlow(Heat.Normal)
        val heatListener = PowerManager.OnThermalStatusChangedListener { heat.value = Heat.of(it) }
        val provider = try {
            ProcessCameraProvider.awaitInstance(context)
        } catch (e: IllegalStateException) {
            throw CameraUnavailable(e)
        }
        analysisThread.execute(analyzer::reset)
        analysis.setAnalyzer(analysisThread, analyzer)
        power.addThermalStatusListener(heatListener)
        try {
            val opened = try {
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture, analysis)
            } catch (e: IllegalArgumentException) {
                throw CameraUnavailable(e)
            }
            camera = opened
            // The light goes out by itself whenever the camera closes, so its state is always read back.
            combine(opened.cameraInfo.torchState.asFlow(), heat) { torch, heat ->
                analyzer.throttle.heat = heat
                ScanCamera.Features(opened.cameraInfo.hasFlashUnit(), torch == TorchState.ON, heat == Heat.Critical)
            }.collect { _features.value = it }
        } finally {
            power.removeThermalStatusListener(heatListener)
            analysis.clearAnalyzer()
            provider.unbind(preview, capture, analysis)
            camera = null
            _features.value = null
            _surfaceRequest.value = null
        }
    }

    override suspend fun takePhoto(): File {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create the capture folder")
        val file = File(folder, "${UUID.randomUUID()}.jpg")
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { file.delete() }
            capture.takePicture(
                ImageCapture.OutputFileOptions.Builder(file).build(),
                context.mainExecutor,
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                        // Cancelled while the photo was being written: nobody wants it any more.
                        analyzer.onPhotoTaken()
                        if (continuation.isActive) continuation.resume(file) else file.delete()
                    }

                    override fun onError(e: ImageCaptureException) {
                        file.delete()
                        continuation.resumeWithException(IOException("The photo could not be taken", e))
                    }
                },
            )
        }
    }

    override fun setTorch(on: Boolean) {
        camera?.cameraControl?.enableTorch(on)
    }

    override fun focusOn(x: Float, y: Float) {
        val surface = _surfaceRequest.value?.resolution ?: return
        val point = SurfaceOrientedMeteringPointFactory(surface.width.toFloat(), surface.height.toFloat()).createPoint(x, y)
        val action = FocusMeteringAction.Builder(point).setAutoCancelDuration(FOCUS_SECONDS, TimeUnit.SECONDS).build()
        camera?.cameraControl?.startFocusAndMetering(action)
    }

    override fun setDetectionPaused(paused: Boolean) {
        analyzer.isPaused = paused
    }

    override fun close() {
        // First, so that no frame is handed to a thread that has gone.
        analysis.clearAnalyzer()
        analysisThread.shutdown()
    }

    private companion object {
        /** Large enough that the network sees crisp edges after shrinking; see docs/detection.md. */
        val ANALYSIS_SIZE = Size(1024, 768)
        const val JPEG_QUALITY = 95
        const val FOCUS_SECONDS = 4L

        /** Below everything the user can see, above the group that only gets the slowest cores. */
        const val ANALYSIS_PRIORITY = Process.THREAD_PRIORITY_BACKGROUND + Process.THREAD_PRIORITY_MORE_FAVORABLE

        /** Without a [resolution], CameraX picks what suits the use: screen-sized for the preview. */
        fun fourByThree(resolution: ResolutionStrategy? = null) = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .apply { resolution?.let(::setResolutionStrategy) }
            .build()
    }
}
