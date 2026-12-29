package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.Quad
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.geometry.Geometry
import org.opencv.imgproc.Imgproc

/** Lays a page out flat: perspective, straightening and quarter turns in one step, so it is resampled only once. */
internal object PageWarp {
    /** The size of a page of [flat] size once it has been turned as [edit] says. */
    fun turned(flat: PageSize, edit: PageEdit): PageSize =
        if (edit.quarterTurns % 2 == 0) flat else PageSize(flat.height, flat.width)

    fun flatten(image: Mat, edit: PageEdit, flat: PageSize): Mat = matScope {
        val size = turned(flat, edit)
        val turn = turn(edit, flat)
        // Outlines describe the edges of pixels, while OpenCV measures from their centres.
        val transform = shift(-.5, -.5) * turn * perspective(image, edit.outline, flat) * shift(.5, .5)
        val page = Mat()
        Imgproc.warpPerspective(
            image, page, own(transform.toMat()), Size(size.width.toDouble(), size.height.toDouble()),
            Imgproc.INTER_CUBIC, Core.BORDER_REPLICATE,
        )
        if (edit.tilt != 0f) coverSurroundings(page, turn, flat)
        page
    }

    private fun MatScope.perspective(image: Mat, outline: Quad, flat: PageSize): Matrix {
        val from = outline.corners.map { Point(it.x * image.cols().toDouble(), it.y * image.rows().toDouble()) }
        val to = corners(flat)
        val transform = own(
            Geometry.getPerspectiveTransform(own(MatOfPoint2f(*from.toTypedArray())), own(MatOfPoint2f(*to.toTypedArray()))),
        )
        return Matrix(*DoubleArray(9).also { transform.get(0, 0, it) })
    }

    private fun turn(edit: PageEdit, flat: PageSize): Matrix {
        val size = turned(flat, edit)
        val quarter = when (edit.quarterTurns) {
            0 -> Matrix.Identity
            1 -> Matrix(0.0, -1.0, size.width.toDouble(), 1.0, 0.0, 0.0, 0.0, 0.0, 1.0)
            2 -> Matrix(-1.0, 0.0, size.width.toDouble(), 0.0, -1.0, size.height.toDouble(), 0.0, 0.0, 1.0)
            else -> Matrix(0.0, 1.0, 0.0, -1.0, 0.0, size.height.toDouble(), 0.0, 0.0, 1.0)
        }
        if (edit.tilt == 0f) return quarter
        val angle = Math.toRadians(edit.tilt.toDouble())
        val rotation = Matrix(cos(angle), -sin(angle), 0.0, sin(angle), cos(angle), 0.0, 0.0, 0.0, 1.0)
        val x = flat.width / 2.0
        val y = flat.height / 2.0
        return quarter * shift(x, y) * rotation * shift(-x, -y)
    }

    /**
     * Straightening a page brings a sliver of the desk into view along its edges. This paints it in the
     * colour of the paper.
     */
    private fun coverSurroundings(page: Mat, turn: Matrix, flat: PageSize) = matScope {
        val color = paperColor(page)
        val outline = corners(flat).map(turn::map)
        val far = hypot(page.cols().toDouble(), page.rows().toDouble())
        for (i in outline.indices) {
            val a = outline[i]
            val b = outline[(i + 1) % outline.size]
            val length = hypot(b.x - a.x, b.y - a.y)
            val along = Point((b.x - a.x) / length * far, (b.y - a.y) / length * far)
            // The outline runs clockwise, so what lies to its left is outside.
            val out = Point(along.y, -along.x)
            // One pixel further in, where the edge of the paper is still mixed with the desk.
            val inset = Point(-out.x / far, -out.y / far)
            val strip = listOf(
                Point(a.x - along.x, a.y - along.y), Point(b.x + along.x, b.y + along.y),
                Point(b.x + along.x + out.x, b.y + along.y + out.y), Point(a.x - along.x + out.x, a.y - along.y + out.y),
            ).map { Point(it.x + inset.x, it.y + inset.y) }
            Imgproc.fillConvexPoly(page, own(MatOfPoint(*strip.toTypedArray())), color, Imgproc.LINE_AA)
        }
    }

    /** The usual colour of the brighter half of a page: its paper, however much is printed on it. */
    fun paperColor(page: Mat): Scalar = matScope {
        val small = mat()
        Imgproc.resize(page, small, Size(PAPER_SAMPLE, PAPER_SAMPLE), 0.0, 0.0, Imgproc.INTER_AREA)
        val channels = small.channels()
        val bytes = ByteArray(small.total().toInt() * channels).also { small.get(0, 0, it) }
        val pixels = List(bytes.size / channels) { i -> IntArray(channels) { c -> bytes[i * channels + c].toInt() and 0xFF } }
            .sortedBy(IntArray::sum)
        val paper = pixels[pixels.size * 3 / 4]
        if (channels == 1) Scalar(paper[0].toDouble()) else Scalar(paper[0].toDouble(), paper[1].toDouble(), paper[2].toDouble())
    }

    private fun corners(size: PageSize): List<Point> {
        val right = size.width.toDouble()
        val bottom = size.height.toDouble()
        return listOf(Point(0.0, 0.0), Point(right, 0.0), Point(right, bottom), Point(0.0, bottom))
    }

    private fun shift(x: Double, y: Double) = Matrix(1.0, 0.0, x, 0.0, 1.0, y, 0.0, 0.0, 1.0)

    private const val PAPER_SAMPLE = 64.0

    /** Three by three, row by row. */
    private class Matrix(private vararg val values: Double) {
        operator fun times(other: Matrix) = Matrix(
            *DoubleArray(9) { i -> (0..2).sumOf { values[i / 3 * 3 + it] * other.values[it * 3 + i % 3] } },
        )

        fun map(point: Point): Point {
            val w = values[6] * point.x + values[7] * point.y + values[8]
            return Point(
                (values[0] * point.x + values[1] * point.y + values[2]) / w,
                (values[3] * point.x + values[4] * point.y + values[5]) / w,
            )
        }

        fun toMat(): Mat = Mat(3, 3, CvType.CV_64F).apply { put(0, 0, *values) }

        companion object {
            val Identity = Matrix(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
        }
    }
}
