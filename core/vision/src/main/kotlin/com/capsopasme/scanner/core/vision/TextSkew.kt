package com.capsopasme.scanner.core.vision

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/**
 * Finds out how far the lines on a page are from level.
 *
 * Seen along its lines, text is a row of dense bands with gaps in between; seen at any other angle the
 * bands blur into each other. So the page's ink is projected at many angles, and the angle with the
 * sharpest bands wins (Postl, 1986). Sideways pages work too, since both directions are tried.
 */
internal object TextSkew {
    /** [tilt] is how far to turn the page clockwise, in degrees. */
    class Estimate(
        val tilt: Float,
        /** How much sharper the bands are than at a typical wrong angle. */
        val confidence: Double,
    )

    /** Enough to turn a page without asking. Curved book pages, drawings and shadows stay below. */
    const val CERTAIN = 5.0

    /** Enough when the user has asked for it and sees the result. */
    const val LIKELY = 3.0

    /** Turning by less is not worth the thin blank wedges it leaves along the edges. */
    const val WORTH_TURNING = 0.5f

    /** The largest tilt that is looked for, in degrees. */
    const val REACH = 10.0

    /** The size pages are looked at. */
    const val LONG_SIDE = 1000

    /** [page] is in colour, flattened, about [LONG_SIDE] pixels long. Null when there is too little on it. */
    fun estimate(page: Mat): Estimate? {
        val ink = inkPoints(page) ?: return null
        val coarse = angles(0.0, REACH + 2, COARSE_STEP)
        val (sideways, energies) = listOf(false, true)
            .map { it to DoubleArray(coarse.size) { i -> ink.sharpness(coarse[i], it) } }
            .maxBy { (_, energies) -> energies.max() / median(energies) }
        val confidence = energies.max() / median(energies)
        val fine = angles(coarse[energies.indexOfMax()], FINE_REACH, FINE_STEP)
        val sharp = DoubleArray(fine.size) { ink.sharpness(fine[it], sideways) }
        val peak = sharp.indexOfMax()
        var angle = fine[peak]
        if (peak in 1..<sharp.lastIndex) {
            // The top of a parabola through the best angle and its neighbours.
            val bend = sharp[peak - 1] - 2 * sharp[peak] + sharp[peak + 1]
            if (bend < 0) angle += FINE_STEP / 2 * (sharp[peak - 1] - sharp[peak + 1]) / bend
        }
        if (abs(angle) > REACH) return null
        return Estimate(if (sideways) angle.toFloat() else -angle.toFloat(), confidence)
    }

    private class InkPoints(private val x: FloatArray, private val y: FloatArray, diagonal: Int) {
        private val half = diagonal / 2f + 2
        private val bands = FloatArray(diagonal + 6)

        fun sharpness(degrees: Double, sideways: Boolean): Double {
            val sine = sin(Math.toRadians(degrees)).toFloat()
            val cosine = cos(Math.toRadians(degrees)).toFloat()
            val along = if (sideways) y else x
            val across = if (sideways) x else y
            bands.fill(0f)
            for (i in along.indices) {
                val position = across[i] * cosine - along[i] * sine + half
                val band = position.toInt()
                val share = position - band
                bands[band] += 1 - share
                bands[band + 1] += share
            }
            var sum = 0.0
            for (i in 1 until bands.size) {
                val step = (bands[i] - bands[i - 1]).toDouble()
                sum += step * step
            }
            return sum
        }
    }

    private fun inkPoints(page: Mat): InkPoints? = matScope {
        val gray = mat()
        Imgproc.cvtColor(page, gray, Imgproc.COLOR_BGR2GRAY)
        val longSide = maxOf(page.cols(), page.rows())
        val paper = mat()
        Imgproc.morphologyEx(gray, paper, Imgproc.MORPH_CLOSE, own(ellipse(longSide / 40)))
        // How much darker than the paper around it, from 0 to 255.
        val depth = mat()
        Core.divide(gray, paper, depth, 255.0)
        Core.bitwise_not(depth, depth)
        val threshold = maxOf(MIN_DEPTH, STRONG_INK_SHARE * percentile(depth, .99))
        val ink = mat()
        Imgproc.threshold(depth, ink, threshold, 255.0, Imgproc.THRESH_BINARY)
        // Solid areas say nothing about the direction of lines, and neither does the edge of the page.
        val solid = mat()
        Imgproc.morphologyEx(ink, solid, Imgproc.MORPH_OPEN, own(ellipse(longSide / 60)))
        Imgproc.dilate(solid, solid, own(ellipse(longSide / 50)))
        ink.setTo(Scalar(0.0), solid)
        val margin = (longSide * MARGIN).toInt()
        if (minOf(ink.cols(), ink.rows()) <= 4 * margin) return@matScope null
        val inside = own(ink.submat(Rect(margin, margin, ink.cols() - 2 * margin, ink.rows() - 2 * margin)))
        val width = inside.cols()
        val height = inside.rows()
        val bytes = ByteArray(width * height)
        val row = ByteArray(width)
        for (y in 0 until height) {
            inside.get(y, 0, row)
            row.copyInto(bytes, y * width)
        }
        val count = bytes.count { it.toInt() != 0 }
        if (count < MIN_POINTS) return@matScope null
        val step = ceil(count / MAX_POINTS.toDouble()).toInt()
        val x = FloatArray((count + step - 1) / step)
        val y = FloatArray(x.size)
        var seen = 0
        for (i in bytes.indices) {
            if (bytes[i].toInt() == 0) continue
            if (seen % step == 0) {
                // Pixels sit on a grid, which would make level lines look sharper than they are. Moving
                // each by a fraction of a pixel, spread evenly, takes that advantage away.
                x[seen / step] = i % width - width / 2f + fraction(seen * .7548777)
                y[seen / step] = i / width - height / 2f + fraction(seen * .5698403)
            }
            seen++
        }
        InkPoints(x, y, ceil(hypot(width.toDouble(), height.toDouble())).toInt())
    }

    private fun fraction(value: Double): Float = (value - floor(value)).toFloat()

    private fun angles(centre: Double, reach: Double, step: Double): DoubleArray {
        val steps = (reach / step).toInt()
        return DoubleArray(2 * steps + 1) { centre + (it - steps) * step }
    }

    private fun median(values: DoubleArray): Double = values.sorted()[values.size / 2]

    private fun DoubleArray.indexOfMax(): Int = indices.maxBy { this[it] }

    private const val COARSE_STEP = 0.5
    private const val FINE_REACH = 0.6
    private const val FINE_STEP = 0.05
    private const val MIN_DEPTH = 0.12 * 255
    private const val STRONG_INK_SHARE = 0.4
    private const val MARGIN = 0.03
    private const val MIN_POINTS = 800
    private const val MAX_POINTS = 30_000
}

/** A round brush about [size] pixels wide. */
internal fun ellipse(size: Int): Mat {
    val odd = maxOf(3, size) or 1
    return Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(odd.toDouble(), odd.toDouble()))
}

/** The value of an 8-bit, one-channel image that [share] of its pixels stay at or below. */
internal fun percentile(image: Mat, share: Double): Double {
    val histogram = IntArray(256)
    val row = ByteArray(image.cols())
    for (y in 0 until image.rows()) {
        image.get(y, 0, row)
        for (value in row) histogram[value.toInt() and 0xFF]++
    }
    var left = (image.total() * share).toLong()
    for (value in histogram.indices) {
        left -= histogram[value]
        if (left < 0) return value.toDouble()
    }
    return 255.0
}
