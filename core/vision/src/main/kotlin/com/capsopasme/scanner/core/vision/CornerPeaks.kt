package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Quad
import kotlin.math.hypot

/** Reads candidate corners, and the outlines they could form, from a [CornerHeatmap]. */
internal object CornerPeaks {
    private const val SIZE = CornerHeatmap.SIZE
    private const val THRESHOLD = 0.08f
    private const val RADIUS = 4
    private const val MIN_SEPARATION = 0.05f
    private const val MAX_PEAKS = 9

    fun find(map: CornerHeatmap): List<NormPoint> {
        val maxima = map.values.indices
            .filter { map.values[it] > THRESHOLD && isLocalMaximum(map.values, it) }
            .sortedByDescending { map.values[it] }
            .take(MAX_PEAKS * 2)
        val peaks = ArrayList<NormPoint>(MAX_PEAKS)
        for (index in maxima) {
            val peak = centroid(map.values, index)
            if (peaks.all { it.distanceTo(peak) > MIN_SEPARATION }) peaks += peak
            if (peaks.size == MAX_PEAKS) break
        }
        return peaks
    }

    /** Every way to join four of the [peaks] into an outline. */
    fun outlines(peaks: List<NormPoint>): Sequence<Quad> = sequence {
        val n = peaks.size
        for (a in 0 until n) for (b in a + 1 until n) for (c in b + 1 until n) for (d in c + 1 until n) {
            yield(Quad.ofUnordered(listOf(peaks[a], peaks[b], peaks[c], peaks[d])))
        }
    }

    private inline fun around(index: Int, visit: (cell: Int, x: Int, y: Int) -> Unit) {
        val x0 = index % SIZE
        val y0 = index / SIZE
        for (y in maxOf(0, y0 - RADIUS)..minOf(SIZE - 1, y0 + RADIUS)) {
            for (x in maxOf(0, x0 - RADIUS)..minOf(SIZE - 1, x0 + RADIUS)) visit(y * SIZE + x, x, y)
        }
    }

    private fun isLocalMaximum(values: FloatArray, index: Int): Boolean {
        val value = values[index]
        around(index) { cell, _, _ -> if (values[cell] > value) return false }
        return true
    }

    /** The weighted centre of a peak, which places a corner more finely than one cell. */
    private fun centroid(values: FloatArray, index: Int): NormPoint {
        val floor = values[index] / 2
        var sum = 0f
        var sumX = 0f
        var sumY = 0f
        around(index) { cell, x, y ->
            val weight = values[cell]
            if (weight >= floor) {
                sum += weight
                sumX += weight * x
                sumY += weight * y
            }
        }
        return NormPoint((sumX / sum + .5f) / SIZE, (sumY / sum + .5f) / SIZE)
    }
}

/** Rejects outlines that no flat sheet of paper could produce in a photo. */
internal object OutlineShape {
    private const val MIN_AREA = 0.04f

    /** Sine of the sharpest corner allowed, 30 degrees. */
    private const val MIN_CORNER_SINE = 0.5f
    private const val MIN_OPPOSITE_SIDE_RATIO = 0.35f

    /** [aspect] is the width of the image divided by its height. */
    fun isPlausible(quad: Quad, aspect: Float, minArea: Float = MIN_AREA): Boolean {
        if (quad.area < minArea) return false
        val length = FloatArray(Quad.CORNER_COUNT)
        for (i in length.indices) {
            val a = quad[i]
            val b = quad[(i + 1) % Quad.CORNER_COUNT]
            length[i] = hypot((b.x - a.x) * aspect, b.y - a.y)
            if (length[i] == 0f) return false
        }
        for (i in length.indices) {
            val a = quad[i]
            val b = quad[(i + 1) % Quad.CORNER_COUNT]
            val c = quad[(i + 2) % Quad.CORNER_COUNT]
            val cross = (b.x - a.x) * aspect * (c.y - b.y) - (b.y - a.y) * (c.x - b.x) * aspect
            if (cross / (length[i] * length[(i + 1) % Quad.CORNER_COUNT]) < MIN_CORNER_SINE) return false
        }
        return similar(length[0], length[2]) && similar(length[1], length[3])
    }

    private fun similar(a: Float, b: Float) = minOf(a, b) / maxOf(a, b) >= MIN_OPPOSITE_SIDE_RATIO
}
