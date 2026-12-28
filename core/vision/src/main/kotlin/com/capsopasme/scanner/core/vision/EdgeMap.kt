package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Quad
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

/**
 * The colour edges of one image. It answers two questions about an outline: how much of it lies on
 * a real edge, and where the nearest edge is, so that the outline can be moved onto it.
 *
 * Buffers are kept between frames; the live preview would otherwise allocate megabytes per second.
 */
internal class EdgeMap {
    private var gradientX = ShortArray(0)
    private var gradientY = ShortArray(0)
    private var width = 0
    private var height = 0

    /** Share of each side that lies on an edge: over all four sides, and for the weakest one. */
    data class Support(val mean: Float, val weakest: Float)

    /** [lab] is a smoothed image in the Lab colour space. */
    fun load(lab: Mat) = matScope {
        width = lab.cols()
        height = lab.rows()
        val size = width * height * CHANNELS
        if (gradientX.size != size) {
            gradientX = ShortArray(size)
            gradientY = ShortArray(size)
        }
        val gradient = mat()
        Imgproc.Sobel(lab, gradient, CvType.CV_16S, 1, 0, 3)
        gradient.get(0, 0, gradientX)
        Imgproc.Sobel(lab, gradient, CvType.CV_16S, 0, 1, 3)
        gradient.get(0, 0, gradientY)
    }

    fun support(quad: Quad, reach: Int): Support {
        var sum = 0f
        var weakest = 1f
        for (i in 0 until Quad.CORNER_COUNT) {
            val side = Side(quad[i], quad[(i + 1) % Quad.CORNER_COUNT], SUPPORT_SAMPLES, SUPPORT_MARGIN)
            if (side.length < MIN_SIDE) return Support(0f, 0f)
            var score = 0f
            for (sample in 0 until SUPPORT_SAMPLES) {
                var strongest = 0f
                for (offset in -reach..reach) strongest = maxOf(strongest, side.strength(sample, offset))
                score += min(strongest / STRONG_EDGE, 1f)
            }
            score /= SUPPORT_SAMPLES
            sum += score
            weakest = min(weakest, score)
        }
        return Support(sum / Quad.CORNER_COUNT, weakest)
    }

    /**
     * Moves each side onto the edge beside it, searching [reach] pixels to either side, and returns
     * the corners where the moved sides cross. Sides without a clear edge stay where they are.
     */
    fun refine(quad: Quad, reach: Int): Quad {
        var current = quad
        var search = reach
        repeat(REFINE_PASSES) {
            val lines = List(Quad.CORNER_COUNT) { i ->
                fit(Side(current[i], current[(i + 1) % Quad.CORNER_COUNT], REFINE_SAMPLES, REFINE_MARGIN), search)
            }
            val corners = List(Quad.CORNER_COUNT) { i ->
                val crossing = lines[(i + Quad.CORNER_COUNT - 1) % Quad.CORNER_COUNT].cross(lines[i]) ?: return current
                NormPoint(crossing.first / width, crossing.second / height)
            }
            val moved = Quad(corners[0], corners[1], corners[2], corners[3])
            for (i in 0 until Quad.CORNER_COUNT) {
                val dx = (moved[i].x - current[i].x) * width
                val dy = (moved[i].y - current[i].y) * height
                if (hypot(dx, dy) > search * MAX_CORNER_SHIFT) return current
            }
            current = moved
            search = maxOf(MIN_REACH, search / 2)
        }
        return current
    }

    private class Line(val x: Float, val y: Float, val dx: Float, val dy: Float) {
        fun cross(other: Line): Pair<Float, Float>? {
            val determinant = dx * other.dy - dy * other.dx
            if (abs(determinant) < MIN_CROSSING_SINE) return null
            val t = ((other.x - x) * other.dy - (other.y - y) * other.dx) / determinant
            return x + t * dx to y + t * dy
        }
    }

    /** One side of an outline, with evenly spaced samples that stay clear of the corners. */
    private inner class Side(from: NormPoint, to: NormPoint, samples: Int, margin: Float) {
        private val startX = from.x * width
        private val startY = from.y * height
        val length = hypot(to.x * width - startX, to.y * height - startY)
        val dx = if (length > 0) (to.x * width - startX) / length else 0f
        val dy = if (length > 0) (to.y * height - startY) / length else 0f
        val firstX = startX + dx * length * margin
        val firstY = startY + dy * length * margin
        val step = length * (1 - 2 * margin) / (samples - 1)

        /** Edge strength across the side, [offset] pixels away from the given sample. */
        fun strength(sample: Int, offset: Int): Float {
            // Outlines are measured from the image's edge, so pixel 0 has its centre at 0.5.
            val x = (firstX + dx * step * sample - dy * offset - .5f).roundToInt()
            val y = (firstY + dy * step * sample + dx * offset - .5f).roundToInt()
            if (x < 0 || y < 0 || x >= width || y >= height) return 0f
            val cell = (y * width + x) * CHANNELS
            var strongest = 0f
            for (channel in 0 until CHANNELS) {
                strongest = maxOf(strongest, abs(gradientY[cell + channel] * dx - gradientX[cell + channel] * dy))
            }
            return strongest
        }

        /** The exact position of the edge around [offset], from a parabola through three strengths. */
        fun peakNear(sample: Int, offset: Int): Float {
            var centre = offset
            // Selection favours near edges, so the true peak may be a step further out.
            repeat(PEAK_CLIMB) {
                val here = strength(sample, centre)
                if (strength(sample, centre + 1) > here) centre++ else if (strength(sample, centre - 1) > here) centre--
            }
            val before = strength(sample, centre - 1)
            val here = strength(sample, centre)
            val after = strength(sample, centre + 1)
            val curvature = before - 2 * here + after
            if (curvature >= 0) return centre.toFloat()
            return centre + ((before - after) / (2 * curvature)).coerceIn(-.5f, .5f)
        }
    }

    /** Fits a line through the strongest edge next to each sample, ignoring samples that disagree. */
    private fun fit(side: Side, reach: Int): Line {
        val unchanged = Line(side.firstX, side.firstY, side.dx, side.dy)
        if (side.length < MIN_SIDE) return unchanged
        val along = FloatArray(REFINE_SAMPLES)
        val across = FloatArray(REFINE_SAMPLES)
        val weight = FloatArray(REFINE_SAMPLES)
        var count = 0
        for (sample in 0 until REFINE_SAMPLES) {
            var best = 0f
            var bestOffset = 0
            for (offset in -reach..reach) {
                // Prefer the nearer of two similar edges: printed frames often run along the paper's edge.
                val strength = side.strength(sample, offset) * (1 - DISTANCE_PENALTY * abs(offset) / reach)
                if (strength > best) {
                    best = strength
                    bestOffset = offset
                }
            }
            if (best > WEAK_EDGE) {
                along[count] = side.step * sample
                across[count] = side.peakNear(sample, bestOffset)
                weight[count] = best
                count++
            }
        }
        if (count < MIN_EDGE_SAMPLES) return unchanged

        var slope = 0f
        var intercept = 0f
        var bestVote = 0f
        val stride = maxOf(1, count / LINE_TRIALS)
        for (i in 0 until count step stride) {
            for (j in i + count / LINE_BASE until count step stride) {
                if (along[j] - along[i] < 1) continue
                val a = (across[j] - across[i]) / (along[j] - along[i])
                val b = across[i] - a * along[i]
                var vote = 0f
                for (k in 0 until count) if (abs(across[k] - a * along[k] - b) <= INLIER_DISTANCE) vote += weight[k]
                if (vote > bestVote) {
                    bestVote = vote
                    slope = a
                    intercept = b
                }
            }
        }

        // Weighted least squares over the samples that agree with the best line.
        var w = 0f
        var st = 0f
        var sd = 0f
        var stt = 0f
        var std = 0f
        var inliers = 0
        for (k in 0 until count) {
            if (abs(across[k] - slope * along[k] - intercept) > INLIER_DISTANCE) continue
            inliers++
            w += weight[k]
            st += weight[k] * along[k]
            sd += weight[k] * across[k]
            stt += weight[k] * along[k] * along[k]
            std += weight[k] * along[k] * across[k]
        }
        val spread = w * stt - st * st
        if (inliers < MIN_INLIERS || spread <= 0) return unchanged
        slope = (w * std - st * sd) / spread
        intercept = (sd - slope * st) / w

        val dx = side.dx - slope * side.dy
        val dy = side.dy + slope * side.dx
        val norm = hypot(dx, dy)
        return Line(
            side.firstX - intercept * side.dy,
            side.firstY + intercept * side.dx,
            dx / norm,
            dy / norm,
        )
    }

    private companion object {
        const val CHANNELS = 3

        /** Sobel responses are four times the change in level per pixel. */
        const val STRONG_EDGE = 56f
        const val WEAK_EDGE = 32f
        const val MIN_SIDE = 8f
        const val SUPPORT_SAMPLES = 48
        const val SUPPORT_MARGIN = 0.06f
        const val REFINE_SAMPLES = 64
        const val REFINE_MARGIN = 0.08f
        const val REFINE_PASSES = 2
        const val MIN_REACH = 2
        const val PEAK_CLIMB = 2
        const val MAX_CORNER_SHIFT = 2.5f
        const val MIN_CROSSING_SINE = 0.2f
        const val DISTANCE_PENALTY = 0.5f
        const val MIN_EDGE_SAMPLES = 16
        const val MIN_INLIERS = 26
        const val INLIER_DISTANCE = 1.25f
        const val LINE_TRIALS = 12
        const val LINE_BASE = 4
    }
}
