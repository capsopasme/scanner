package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.Quad
import android.util.Log
import java.nio.ByteBuffer
import javax.inject.Inject
import org.opencv.core.Core
import org.opencv.core.CvException
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/**
 * A camera frame in YUV 4:2:0, exactly as the camera delivers it. The buffers are read in place,
 * so the frame must stay open until the call that uses it returns.
 */
class CameraFrame(
    val width: Int,
    val height: Int,
    val y: ByteBuffer,
    val yStride: Int,
    val u: ByteBuffer,
    val v: ByteBuffer,
    val chromaStride: Int,
    val chromaPixelStride: Int,
    /** Clockwise turn that makes the frame upright: 0, 90, 180 or 270. */
    val rotationDegrees: Int,
)

/** Finds the page in live camera frames. Not thread-safe: use it from one thread. */
interface LiveOutlineDetector {
    /** The page's outline in the upright frame, or null when no page stands out. */
    fun detect(frame: CameraFrame): Quad?
}

internal class DefaultLiveOutlineDetector @Inject constructor(private val model: CornerModel) : LiveOutlineDetector {
    private val finder = OutlineFinder(OutlineFinder.Profile.Live)

    /**
     * The network finds some pages only when the image is turned. One turn per frame costs nothing
     * extra: keep the turn that works, and try the next one after a miss.
     */
    private var view = 0

    override fun detect(frame: CameraFrame): Quad? = try {
        OpenCv.ensureLoaded()
        find(frame)
    } catch (e: CvException) {
        // One bad frame is not worth losing the camera over; the next one is a moment away.
        Log.w("LiveOutlineDetector", "Skipped a frame", e)
        null
    }

    private fun find(frame: CameraFrame): Quad? = matScope {
        val input = mat()
        toBgr(frame, Size(CornerModel.INPUT_SIZE, CornerModel.INPUT_SIZE), Imgproc.INTER_LINEAR, input)
        // The frame needs `upright` clockwise turns; the view adds some counter-clockwise ones.
        val upright = frame.rotationDegrees / DEGREES_PER_TURN
        val heatmap = model.run(own(turned(input, upright - view))).rotated(view)

        val scale = EDGE_SIZE / maxOf(frame.width, frame.height)
        val small = mat()
        toBgr(frame, Size(frame.width * scale, frame.height * scale), Imgproc.INTER_AREA, small)
        val outline = finder.find(own(turned(small, upright)), listOf(heatmap))

        if (outline == null || outline.score < MIN_SCORE) {
            view = (view + 1) % VIEWS
            null
        } else {
            outline.quad
        }
    }

    /** Shrinks the three planes first and converts afterwards, which touches far fewer pixels. */
    private fun toBgr(frame: CameraFrame, size: Size, interpolation: Int, target: Mat) = matScope {
        val luma = own(Mat(frame.height, frame.width, CvType.CV_8UC1, frame.y, frame.yStride.toLong()))
        val planes = List(PLANES) { mat() }
        Imgproc.resize(luma, planes[0], size, 0.0, 0.0, interpolation)
        // YCrCb order: V is red difference, U is blue difference.
        chroma(frame, frame.v, size, planes[1])
        chroma(frame, frame.u, size, planes[2])
        Core.merge(planes, target)
        Imgproc.cvtColor(target, target, Imgproc.COLOR_YCrCb2BGR)
    }

    private fun chroma(frame: CameraFrame, plane: ByteBuffer, size: Size, target: Mat) = matScope {
        // Interleaved planes end one byte short of a full last row, so that row is left out.
        val rows = frame.height / 2 - 1
        val type = if (frame.chromaPixelStride == 2) CvType.CV_8UC2 else CvType.CV_8UC1
        val source = own(Mat(rows, frame.width / 2, type, plane, frame.chromaStride.toLong()))
        val resized = mat()
        Imgproc.resize(source, resized, size, 0.0, 0.0, Imgproc.INTER_LINEAR)
        Core.extractChannel(resized, target, 0)
    }

    private companion object {
        const val EDGE_SIZE = 320.0
        const val MIN_SCORE = 4.8f
        const val VIEWS = 4
        const val PLANES = 3
        const val DEGREES_PER_TURN = 90
    }
}

/** A copy of [source] turned clockwise by [quarterTurns] times 90 degrees. */
internal fun turned(source: Mat, quarterTurns: Int): Mat {
    val target = Mat()
    when (Math.floorMod(quarterTurns, 4)) {
        0 -> source.copyTo(target)
        1 -> Core.rotate(source, target, Core.ROTATE_90_CLOCKWISE)
        2 -> Core.rotate(source, target, Core.ROTATE_180)
        else -> Core.rotate(source, target, Core.ROTATE_90_COUNTERCLOCKWISE)
    }
    return target
}
