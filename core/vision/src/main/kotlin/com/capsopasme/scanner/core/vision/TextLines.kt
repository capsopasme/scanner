package com.capsopasme.scanner.core.vision

import kotlin.math.hypot
import kotlin.math.roundToInt
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.dnn.Dnn
import org.opencv.dnn.Image2BlobParams
import org.opencv.geometry.Geometry
import org.opencv.imgproc.Imgproc

/** A line of text on an image, in pixels, clockwise from where reading starts. */
internal class LineBox(val corners: List<Point>) {
    /** Along the text. */
    val length: Double = maxOf(corners[0].to(corners[1]), corners[3].to(corners[2]))
    val height: Double = maxOf(corners[0].to(corners[3]), corners[1].to(corners[2]))
    val isTall: Boolean get() = height > TALL * length
    val isWide: Boolean get() = length > TALL * height

    /** The same place, read the way it would be after turning the image clockwise [quarterTurns] times. */
    fun turned(quarterTurns: Int): LineBox = LineBox(List(4) { corners[Math.floorMod(it - quarterTurns, 4)] })

    private fun Point.to(other: Point) = hypot(x - other.x, y - other.y)

    companion object {
        private const val TALL = 1.5

        /**
         * Sorts the corners of a rectangle clockwise, beginning with its top side: the one that is closest
         * to running from left to right. Going by which corners are furthest to the left would mix up the
         * ends of a narrow box that is a little slanted.
         */
        fun uprightCorners(corners: List<Point>): List<Point> {
            val (a, b, c) = corners
            val isClockwise = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x) > 0
            val clockwise = if (isClockwise) corners else corners.reversed()
            val top = (0..3).maxBy { i ->
                val from = clockwise[i]
                val to = clockwise[(i + 1) % 4]
                (to.x - from.x) / hypot(to.x - from.x, to.y - from.y).coerceAtLeast(1e-9)
            }
            return List(4) { clockwise[(top + it) % 4] }
        }
    }
}

/** Finds lines of text, following the steps PaddleOCR uses with this network. */
internal class LineFinder(private val models: TextModels) {
    /** Looks at [image] at a size of at most [longSide] pixels. Boxes are in pixels of [image] itself. */
    fun find(image: Mat, longSide: Int): List<LineBox> = matScope {
        val scale = minOf(1.0, longSide / maxOf(image.cols(), image.rows()).toDouble())
        val size = Size(multipleOf32(image.cols() * scale), multipleOf32(image.rows() * scale))
        val small = mat()
        Imgproc.resize(image, small, size, 0.0, 0.0, Imgproc.INTER_AREA)
        val input = own(Dnn.blobFromImageWithParams(small, Image2BlobParams(SCALE, size, MEAN)))
        val likely = own(own(models.findText(input)).reshape(1, size.height.toInt()))
        val text = mat()
        Core.compare(likely, Scalar(TEXT), text, Core.CMP_GT)
        val outlines = ArrayList<MatOfPoint>()
        Imgproc.findContours(text, outlines, mat(), Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
        outlines.forEach(::own)
        val toX = image.cols() / size.width
        val toY = image.rows() / size.height
        outlines.mapNotNull { outline ->
            if (outline.total() < 3 || likelihood(likely, outline) < LINE) null else box(outline)
        }.map { corners -> LineBox(corners.map { Point(it.x * toX, it.y * toY) }) }
    }

    private fun multipleOf32(length: Double) = maxOf(32, (length / 32).roundToInt() * 32).toDouble()

    private fun likelihood(likely: Mat, outline: MatOfPoint): Double = matScope {
        val area = Geometry.boundingRect(outline)
        val inside = own(Mat.zeros(area.height, area.width, CvType.CV_8UC1))
        Imgproc.fillPoly(inside, listOf(outline), Scalar(1.0), Imgproc.LINE_8, 0, Point(-area.x.toDouble(), -area.y.toDouble()))
        Core.mean(own(likely.submat(Rect(area.x, area.y, area.width, area.height))), inside).`val`[0]
    }

    /** The network marks only the core of each line. This gives back what it leaves out around it. */
    private fun box(outline: MatOfPoint): List<Point>? = matScope {
        val points = own(MatOfPoint2f(*outline.toArray()))
        val box = Geometry.minAreaRect(points)
        if (minOf(box.size.width, box.size.height) < MIN_CORE) return@matScope null
        val margin = Geometry.contourArea(outline) * MARGIN / Geometry.arcLength(points, true)
        box.size = Size(box.size.width + 2 * margin, box.size.height + 2 * margin)
        LineBox.uprightCorners(arrayOfNulls<Point>(4).also(box::points).requireNoNulls().asList())
    }

    private companion object {
        val MEAN = Scalar(123.675, 116.28, 103.53)
        val SCALE = Scalar(1 / 58.395, 1 / 57.12, 1 / 57.375)
        const val TEXT = 0.2
        const val LINE = 0.45
        const val MARGIN = 1.4
        const val MIN_CORE = 2.0
    }
}

/** What the network read in a line. */
internal class LineText(
    val text: String,
    /** See `TextLine.stops`. */
    val stops: List<Float>,
    /** The average certainty about its characters, from 0 to 1. */
    val confidence: Double,
) {
    companion object {
        val Nothing = LineText("", listOf(0f), 0.0)
    }
}

/** Reads one line of text at a time. */
internal class LineReader(private val models: TextModels) {
    fun read(image: Mat, box: LineBox): LineText = matScope {
        val steps = (box.length / box.height * HEIGHT / STEP).roundToInt().coerceIn(MIN_STEPS, MAX_STEPS)
        val line = own(cutOut(image, box, Size(steps * STEP, HEIGHT)))
        val input = own(Dnn.blobFromImage(line, 1 / 127.5, line.size(), Scalar.all(127.5), false, false))
        val output = own(models.readLine(input))
        decode(own(output.reshape(1, output.size(1))))
    }

    /** Straightens the line out to [size]. */
    private fun cutOut(image: Mat, box: LineBox, size: Size): Mat = matScope {
        // Shrinking a lot in one step would skip pixels, so large text is cut out as it is first.
        val isLarge = box.height > 1.5 * size.height
        val cut = if (isLarge) Size(maxOf(1.0, box.length.roundToInt().toDouble()), box.height.roundToInt().toDouble()) else size
        val to = MatOfPoint2f(Point(0.0, 0.0), Point(cut.width, 0.0), Point(cut.width, cut.height), Point(0.0, cut.height))
        val transform = own(Geometry.getPerspectiveTransform(own(MatOfPoint2f(*box.corners.toTypedArray())), own(to)))
        val line = Mat()
        Imgproc.warpPerspective(image, line, transform, cut, Imgproc.INTER_CUBIC, Core.BORDER_REPLICATE)
        if (isLarge) Imgproc.resize(line, line, size, 0.0, 0.0, Imgproc.INTER_AREA)
        line
    }

    /**
     * At each step along the line, the network names one character or none. Steps in a row that name the same
     * one belong to a single character.
     */
    private fun decode(likely: Mat): LineText = matScope {
        val count = likely.rows()
        val classes = IntArray(count)
        val certainty = FloatArray(count)
        val best = mat()
        Core.reduceArgMax(likely, best, 1)
        best.get(0, 0, classes)
        val highest = mat()
        Core.reduce(likely, highest, 1, Core.REDUCE_MAX)
        highest.get(0, 0, certainty)

        val characters = ArrayList<Int>()
        val middles = ArrayList<Float>()
        var total = 0.0
        var step = 0
        while (step < count) {
            var end = step + 1
            while (end < count && classes[end] == classes[step]) end++
            if (classes[step] != 0) {
                characters += models.alphabet[classes[step]]
                middles += (step + end) / 2f / count
                total += certainty[step]
            }
            step = end
        }
        if (characters.all { Character.isSpaceChar(it) }) return@matScope LineText.Nothing
        while (Character.isSpaceChar(characters.last())) {
            characters.removeAt(characters.lastIndex)
            middles.removeAt(middles.lastIndex)
        }
        while (Character.isSpaceChar(characters.first())) {
            characters.removeAt(0)
            middles.removeAt(0)
        }
        val text = StringBuilder()
        val stops = ArrayList<Float>()
        characters.forEachIndexed { i, character ->
            val start = when {
                i > 0 -> (middles[i - 1] + middles[i]) / 2
                characters.size > 1 -> maxOf(0f, middles[0] - (middles[1] - middles[0]) / 2)
                else -> 0f
            }
            // A character that takes two places in a Java string gets the same start for both.
            repeat(Character.charCount(character)) { stops += start }
            text.appendCodePoint(character)
        }
        stops += if (middles.size > 1) minOf(1f, middles.last() + (middles.last() - middles[middles.size - 2]) / 2) else 1f
        LineText(text.toString(), stops, total / characters.size)
    }

    private companion object {
        /** The network was trained on lines this high. */
        const val HEIGHT = 48.0

        /** It moves on by this many pixels at each step. */
        const val STEP = 8.0
        const val MIN_STEPS = 6
        const val MAX_STEPS = 500
    }
}
