package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Quad
import java.nio.ByteBuffer
import kotlin.math.hypot
import kotlin.random.Random
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.geometry.Geometry
import org.opencv.imgproc.Imgproc

/** Draws photos of a printed A4 sheet lying on a desk, seen by a virtual camera. */
internal class Scene(val width: Int, val height: Int, private val desk: Scalar = LIGHT_GREY_DESK) {
    /** Pixels, the same scale a 25 mm-equivalent phone camera has. */
    private val focal = 25 / 43.27 * hypot(width.toDouble(), height.toDouble())

    class Shot(val image: Mat, val outline: Quad)

    /** Photographs the sheet after tilting it by [tiltDegrees] and turning it by [turnDegrees]. */
    fun shoot(tiltDegrees: Double = 18.0, turnDegrees: Double = 4.0, distance: Double = 1.75): Shot = matScope {
        val sheet = own(sheet())
        val tilt = Math.toRadians(tiltDegrees)
        val turn = Math.toRadians(turnDegrees)
        val corners = listOf(-.5 to -A4 / 2, .5 to -A4 / 2, .5 to A4 / 2, -.5 to A4 / 2).map { (x, y) ->
            val rx = x * Math.cos(turn) - y * Math.sin(turn)
            val ry = x * Math.sin(turn) + y * Math.cos(turn)
            val depth = distance + ry * Math.sin(tilt)
            Point(width / 2 + focal * rx / depth, height / 2 + focal * ry * Math.cos(tilt) / depth)
        }
        val from = own(points(Point(0.0, 0.0), Point(SHEET_WIDTH, 0.0), Point(SHEET_WIDTH, SHEET_HEIGHT), Point(0.0, SHEET_HEIGHT)))
        val to = own(points(*corners.toTypedArray()))
        val transform = own(Geometry.getPerspectiveTransform(from, to))
        val image = Mat(height, width, CvType.CV_8UC3, desk)
        grain(image)
        // Blend by coverage, so the paper's edge is as soft as in a real photo.
        val warped = mat()
        Imgproc.warpPerspective(sheet, warped, transform, image.size(), Imgproc.INTER_LINEAR, Core.BORDER_REPLICATE)
        val solid = own(Mat(sheet.size(), CvType.CV_32FC3, Scalar.all(1.0)))
        val coverage = mat()
        Imgproc.warpPerspective(solid, coverage, transform, image.size())
        warped.convertTo(warped, CvType.CV_32F)
        val background = mat()
        image.convertTo(background, CvType.CV_32F)
        Core.subtract(warped, background, warped)
        Core.multiply(warped, coverage, warped)
        Core.add(background, warped, background)
        background.convertTo(image, CvType.CV_8U)
        Imgproc.GaussianBlur(image, image, Size(3.0, 3.0), 0.0)
        val outline = Quad.ofUnordered(corners.map { NormPoint((it.x / width).toFloat(), (it.y / height).toFloat()) })
        Shot(image, outline)
    }

    fun emptyDesk(): Mat = Mat(height, width, CvType.CV_8UC3, desk).also(::grain)

    private fun grain(image: Mat) = matScope {
        // A fixed seed keeps every run identical.
        val random = Random(7)
        val coarse = own(Mat(24, 8, CvType.CV_8UC1))
        coarse.put(0, 0, ByteArray(24 * 8) { random.nextInt(0, 14).toByte() })
        val smooth = mat()
        Imgproc.resize(coarse, smooth, image.size(), 0.0, 0.0, Imgproc.INTER_CUBIC)
        Imgproc.cvtColor(smooth, smooth, Imgproc.COLOR_GRAY2BGR)
        Core.subtract(image, smooth, image)
    }

    private fun points(vararg points: Point) = org.opencv.core.MatOfPoint2f(*points)

    companion object {
        const val A4 = 1.41421
        const val SHEET_WIDTH = 1240.0
        const val SHEET_HEIGHT = 1754.0
        val LIGHT_GREY_DESK = Scalar(208.0, 206.0, 203.0)
        val WOOD_DESK = Scalar(62.0, 88.0, 124.0)

        /** A page of text-like bars with a coloured block near its top-left corner. */
        fun sheet(): Mat {
            val sheet = Mat(SHEET_HEIGHT.toInt(), SHEET_WIDTH.toInt(), CvType.CV_8UC3, Scalar(246.0, 249.0, 250.0))
            Imgproc.rectangle(sheet, Point(110.0, 110.0), Point(330.0, 230.0), Scalar(40.0, 60.0, 200.0), -1)
            val random = Random(3)
            for (line in 0 until 30) {
                var x = 110.0
                val y = 320.0 + line * 42
                while (x < 1080) {
                    val word = random.nextDouble(30.0, 130.0)
                    Imgproc.rectangle(sheet, Point(x, y), Point(minOf(x + word, 1130.0), y + 16), Scalar.all(45.0), -1)
                    x += word + 16
                }
            }
            return sheet
        }

        /**
         * Turns an upright image into the frame a camera would deliver: turned as the sensor sits in
         * a phone, in YUV with interleaved chroma and padded rows.
         */
        fun cameraFrame(upright: Mat, rotationDegrees: Int, padding: Int = 32): CameraFrame = matScope {
            val sensor = own(turned(upright, -rotationDegrees / 90))
            val ycrcb = mat()
            Imgproc.cvtColor(sensor, ycrcb, Imgproc.COLOR_BGR2YCrCb)
            val width = sensor.cols()
            val height = sensor.rows()
            val stride = width + padding
            val planes = ArrayList<Mat>()
            Core.split(ycrcb, planes)
            planes.forEach(::own)
            val y = ByteBuffer.allocateDirect(stride * height)
            val row = ByteArray(width)
            for (r in 0 until height) {
                planes[0].get(r, 0, row)
                y.position(r * stride)
                y.put(row)
            }
            // One allocation holds V and U in turn; both views end one byte short, as on a device.
            val chroma = ByteBuffer.allocateDirect(stride * height / 2)
            planes.drop(1).forEachIndexed { index, plane ->
                val half = mat()
                Imgproc.resize(plane, half, Size(width / 2.0, height / 2.0), 0.0, 0.0, Imgproc.INTER_AREA)
                val values = ByteArray(width / 2)
                for (r in 0 until height / 2) {
                    half.get(r, 0, values)
                    values.forEachIndexed { c, value -> chroma.put(r * stride + c * 2 + index, value) }
                }
            }
            val v = chroma.duplicate().apply { position(0); limit(capacity() - 1) }.slice()
            val u = chroma.duplicate().apply { position(1) }.slice()
            y.rewind()
            CameraFrame(width, height, y, stride, u, v, stride, 2, rotationDegrees)
        }
    }
}
