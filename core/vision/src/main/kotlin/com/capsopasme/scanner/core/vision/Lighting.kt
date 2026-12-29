package com.capsopasme.scanner.core.vision

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/**
 * How a page was lit: the brightness and colour that blank paper has, or would have, at every spot.
 * Dividing by it removes shadows and colour casts, and leaves what is printed.
 *
 * The maps are small, because light changes slowly across a page.
 */
internal class Lighting private constructor(
    val width: Int,
    val height: Int,
    /** What blank paper looks like: blue, green and red from 0 to 255, spot by spot. */
    val white: FloatArray,
    /** The share of white that a reflection adds to paper and ink alike, or null when there is none. */
    val veil: FloatArray?,
    /** The colour of the paper where it is well lit: blue, green, red. */
    val paper: FloatArray,
    /** How bright the darkest ink is, compared with the paper around it. */
    val ink: Float,
) {
    companion object {
        /** Large enough for the edge of a hard shadow, small enough to take only milliseconds. */
        private const val MAP_SIZE = 384

        /** The size at which ink is still seen as single strokes. */
        private const val PROBE_SIZE = 1000

        /** The part of the brightest paper that sets the reference. */
        private const val BRIGHT_SHARE = .8

        /** An enclosed area has to be this much darker than its rim to count as printed. */
        private const val PRINTED_DEPTH = .08f

        /** Anything darker is ink, even at the edge of the page. */
        private const val DEEPEST_SHADOW = .15f

        /**
         * Daylight and lamps only differ along a line from blue to yellow. Shadows may shift this far
         * along it, but hardly at all towards green or magenta, which only print can do.
         */
        private val SHADOW_SHIFT = ln(1.75f)
        private const val PRINT_SHIFT = .10f

        /** With less paper in sight, the page is a picture, and its dark parts belong to it. */
        private const val PICTURE = .20f
        private const val DOCUMENT = .45f

        private const val MIN_INK = .05f
        private const val MAX_INK = .45f

        /** [page] is a flattened page in colour. */
        fun of(page: Mat): Lighting = matScope {
            val shrink = min(1.0, MAP_SIZE / maxOf(page.cols(), page.rows()).toDouble())
            val small = mat()
            Imgproc.resize(page, small, Size(), shrink, shrink, Imgproc.INTER_AREA)
            val width = small.cols()
            val height = small.rows()
            Imgproc.medianBlur(small, small, 3)
            // Text disappears; what is left is paper, and areas larger than letters.
            Imgproc.morphologyEx(small, small, Imgproc.MORPH_CLOSE, own(ellipse(maxOf(width, height) * 3 / 100)))
            val surface = mat()
            small.convertTo(surface, CvType.CV_32F, 1.0, 1.0)
            val colors = FloatArray(width * height * 3).also { surface.get(0, 0, it) }

            val paper = brightest(colors)
            val isPaper = findPaper(colors, paper, width, height)
            val mask = own(Mat(height, width, CvType.CV_32F)).apply { put(0, 0, isPaper) }
            Imgproc.erode(mask, mask, own(ellipse(5)))
            val share = Core.mean(mask).`val`[0].toFloat()

            val trust = smoothStep(PICTURE, DOCUMENT, share)
            val uniform = own(Mat(height, width, CvType.CV_32FC3, Scalar(paper[0].toDouble(), paper[1].toDouble(), paper[2].toDouble())))
            val white = if (trust == 0f) uniform else own(spread(surface, mask))
            Core.addWeighted(white, trust.toDouble(), uniform, 1.0 - trust, 0.0, white)
            Imgproc.GaussianBlur(white, white, Size(), maxOf(width, height) / 250.0)
            white.get(0, 0, colors)

            val probe = own(probe(page))
            val lit = Lighting(width, height, colors, null, paper, 0f)
            val brightness = own(Levels.evenGray(probe, lit))
            val ink = (percentile(brightness, .005) / 255 * .9).toFloat().coerceIn(MIN_INK, MAX_INK)
            val veil = if (trust > .5f) reflections(brightness, colors, isPaper, width, height, ink) else null
            Lighting(width, height, colors, veil, paper, ink)
        }

        /** The typical colour of the brightest fifth. */
        private fun brightest(colors: FloatArray): FloatArray {
            val brightness = FloatArray(colors.size / 3) { colors[it * 3] + colors[it * 3 + 1] + colors[it * 3 + 2] }
            val limit = brightness.sortedArray()[(brightness.size * BRIGHT_SHARE).toInt()]
            val chosen = brightness.indices.filter { brightness[it] >= limit }
            return FloatArray(3) { c ->
                FloatArray(chosen.size) { colors[chosen[it] * 3 + c] }.apply { sort() }[chosen.size / 2]
            }
        }

        /** 1 where the page is blank, in light or in shadow, and 0 where something is printed. */
        private fun findPaper(colors: FloatArray, paper: FloatArray, width: Int, height: Int): FloatArray {
            val blue = FloatArray(width * height) { colors[it * 3] / paper[0] }
            val green = FloatArray(width * height) { colors[it * 3 + 1] / paper[1] }
            val red = FloatArray(width * height) { colors[it * 3 + 2] / paper[2] }
            val brightness = FloatArray(width * height) { (blue[it] + green[it] + red[it]) / 3 }
            val levels = ByteArray(width * height) { min(255f, brightness[it] * LEVELS).toInt().toByte() }
            val filled = fillBasins(levels, width, height)
            return FloatArray(width * height) { i ->
                val depth = ((filled[i].toInt() and 0xFF) - (levels[i].toInt() and 0xFF)) / LEVELS
                val b = ln(blue[i])
                val g = ln(green[i])
                val r = ln(red[i])
                val isBlank = depth <= PRINTED_DEPTH * max(brightness[i], .3f) && brightness[i] > DEEPEST_SHADOW &&
                    abs(b - r) < SHADOW_SHIFT && abs(g - (b + r) / 2) < PRINT_SHIFT
                if (isBlank) 1f else 0f
            }
        }

        /** Leaves room above the reference, which is not quite the brightest spot. */
        private const val LEVELS = 200f

        /** Continues [colors] smoothly from where [mask] is 1 into the areas where it is 0. */
        private fun spread(colors: Mat, mask: Mat): Mat = matScope {
            val weights = mat()
            Core.merge(listOf(mask, mask, mask), weights)
            val known = mat()
            Core.multiply(colors, weights, known)
            val levels = mutableListOf(known to weights)
            // Each step looks twice as far, until even the largest gap is bridged.
            while (minOf(levels.last().second.cols(), levels.last().second.rows()) > 2) {
                val (value, weight) = levels.last()
                val halfValue = mat()
                val halfWeight = mat()
                Imgproc.pyrDown(value, halfValue)
                Imgproc.pyrDown(weight, halfWeight)
                levels += halfValue to halfWeight
            }
            val (value, weight) = levels.last()
            Core.max(weight, Scalar.all(1e-4), weight)
            var result = mat()
            Core.divide(value, weight, result)
            for ((finerValue, finerWeight) in levels.dropLast(1).reversed()) {
                val larger = mat()
                Imgproc.resize(result, larger, finerValue.size(), 0.0, 0.0, Imgproc.INTER_LINEAR)
                val missing = mat()
                Core.min(finerWeight, Scalar.all(1.0), missing)
                Core.subtract(own(Mat(missing.size(), missing.type(), Scalar.all(1.0))), missing, missing)
                Core.multiply(larger, missing, larger)
                result = mat()
                Core.add(finerValue, larger, result)
            }
            result.clone()
        }

        private fun probe(page: Mat): Mat {
            val shrink = min(1.0, PROBE_SIZE / maxOf(page.cols(), page.rows()).toDouble())
            // Single pixels, not averages: thin strokes must keep their full darkness.
            return Mat().also { Imgproc.resize(page, it, Size(), shrink, shrink, Imgproc.INTER_NEAREST) }
        }

        /**
         * A reflection adds light, so it greys the ink as much as it brightens the paper. Where the paper
         * is unusually bright and even the darkest strokes are not dark, that much was added.
         */
        private fun reflections(
            brightness: Mat, white: FloatArray, isPaper: FloatArray, width: Int, height: Int, ink: Float,
        ): FloatArray? = matScope {
            val light = FloatArray(width * height) { (white[it * 3] + white[it * 3 + 1] + white[it * 3 + 2]) / 3 }
            val onPaper = light.filterIndexed { i, _ -> isPaper[i] > 0 }.sorted()
            if (onPaper.size < 100) return@matScope null
            val usual = onPaper[onPaper.size * 6 / 10]
            val zone = FloatArray(light.size) { smoothStep(1.03f, 1.12f, light[it] / usual) * smoothStep(150f, 175f, light[it]) }
            if (zone.max() < .05f) return@matScope null

            val darkest = mat()
            Imgproc.erode(brightness, darkest, own(ellipse(PROBE_SIZE / 40)))
            // Without ink nearby there is nothing to judge by.
            val hasInk = mat()
            Imgproc.threshold(darkest, hasInk, .9 * 255, 1.0, Imgproc.THRESH_BINARY_INV)
            darkest.convertTo(darkest, CvType.CV_32F, 1 / 255.0)
            hasInk.convertTo(hasInk, CvType.CV_32F)
            Core.multiply(darkest, hasInk, darkest)
            val size = Size(width.toDouble(), height.toDouble())
            for (map in listOf(darkest, hasInk)) {
                Imgproc.resize(map, map, size, 0.0, 0.0, Imgproc.INTER_AREA)
                Imgproc.GaussianBlur(map, map, Size(), maxOf(width, height) / 96.0)
            }
            val sums = FloatArray(light.size).also { darkest.get(0, 0, it) }
            val weights = FloatArray(light.size).also { hasInk.get(0, 0, it) }
            FloatArray(light.size) { i ->
                val level = if (weights[i] > .05f) sums[i] / weights[i] else 0f
                zone[i] * (level - ink).coerceIn(0f, .85f)
            }
        }
    }
}

internal fun smoothStep(from: Float, to: Float, value: Float): Float {
    val t = ((value - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}
