package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.Quad
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Pixel size of a flattened page. */
data class PageSize(val width: Int, val height: Int)

/**
 * Works out how large and how tall a page really is from its outline in a photo.
 *
 * Side lengths alone get this wrong: tilt the phone and an A4 sheet looks shorter than it is.
 * Knowing the lens's focal length, the vanishing points of the outline give back the true
 * proportions (Zhang and He, "Whiteboard scanning and image enhancement", 2007).
 */
internal object PageGeometry {
    /** Diagonal of a 35 mm film frame, in millimetres. */
    private const val FILM_DIAGONAL = 43.27

    /** A typical phone main camera, used when the photo does not say. */
    private const val TYPICAL_FOCAL_LENGTH = 25.0
    private val plausibleFocalLengths = 10.0..200.0

    private const val MAX_PIXELS = 12_000_000.0
    private const val MAX_SIDE = 4096.0
    private const val MIN_SIDE = 16

    private const val A4 = 1.41421
    private const val LETTER = 11 / 8.5
    private const val SNAP = 0.02

    /** Estimates may stray this far from the measured sides before they are distrusted. */
    private const val MAX_CORRECTION = 2.0

    fun size(outline: Quad, imageWidth: Int, imageHeight: Int, focalLength35mm: Double? = null): PageSize {
        val measuredWidth = max(side(outline, 0, 1, imageWidth, imageHeight), side(outline, 3, 2, imageWidth, imageHeight))
        val measuredHeight = max(side(outline, 0, 3, imageWidth, imageHeight), side(outline, 1, 2, imageWidth, imageHeight))
        val focal = (focalLength35mm?.takeIf { it in plausibleFocalLengths } ?: TYPICAL_FOCAL_LENGTH) /
            FILM_DIAGONAL * hypot(imageWidth.toDouble(), imageHeight.toDouble())

        val measured = measuredWidth / measuredHeight
        val estimate = trueRatio(outline, imageWidth, imageHeight, focal)
            ?.takeIf { max(it / measured, measured / it) <= MAX_CORRECTION }
        val ratio = snap(estimate ?: measured)

        // Keep the better-resolved side and derive the other, so no detail is thrown away.
        var width = max(measuredWidth, measuredHeight * ratio)
        var height = width / ratio
        val shrink = min(1.0, min(sqrt(MAX_PIXELS / (width * height)), MAX_SIDE / max(width, height)))
        width *= shrink
        height *= shrink
        return PageSize(max(MIN_SIDE, width.roundToInt()), max(MIN_SIDE, height.roundToInt()))
    }

    private fun side(quad: Quad, from: Int, to: Int, width: Int, height: Int): Double =
        hypot((quad[to].x - quad[from].x).toDouble() * width, (quad[to].y - quad[from].y).toDouble() * height)

    /** Width divided by height of the sheet itself, or null when the outline is degenerate. */
    private fun trueRatio(quad: Quad, width: Int, height: Int, focal: Double): Double? {
        fun point(index: Int) = doubleArrayOf((quad[index].x - .5) * width, (quad[index].y - .5) * height, 1.0)
        val m1 = point(0)
        val m2 = point(1)
        val m3 = point(3)
        val m4 = point(2)
        val m14 = cross(m1, m4)
        val denominator2 = dot(cross(m2, m4), m3)
        val denominator3 = dot(cross(m3, m4), m2)
        if (abs(denominator2) < 1e-6 || abs(denominator3) < 1e-6) return null
        val k2 = dot(m14, m3) / denominator2
        val k3 = dot(m14, m2) / denominator3
        fun length(k: Double, m: DoubleArray): Double {
            val x = (k * m[0] - m1[0]) / focal
            val y = (k * m[1] - m1[1]) / focal
            val z = k * m[2] - m1[2]
            return sqrt(x * x + y * y + z * z)
        }
        val ratio = length(k2, m2) / length(k3, m3)
        return ratio.takeIf { it.isFinite() && it > 0 }
    }

    /** Nearly-A4 is A4: rounding the proportions removes the last bit of measuring error. */
    private fun snap(ratio: Double): Double {
        val tall = max(ratio, 1 / ratio)
        val sheet = listOf(A4, LETTER).filter { abs(tall / it - 1) <= SNAP }.minByOrNull { abs(tall / it - 1) } ?: return ratio
        return if (ratio >= 1) sheet else 1 / sheet
    }

    private fun cross(a: DoubleArray, b: DoubleArray) =
        doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])

    private fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}
