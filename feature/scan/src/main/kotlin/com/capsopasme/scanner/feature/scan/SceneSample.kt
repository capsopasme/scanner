package com.capsopasme.scanner.feature.scan

import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * What the camera sees, reduced to 16 by 12 averages: enough to tell a new page from the same one.
 *
 * Brightness is evened out, so the camera adjusting its exposure does not count as a change.
 */
internal class SceneSample(private val cells: FloatArray) {
    private val mean = maxOf(cells.average().toFloat(), 1f)

    /** Average difference between two scenes, on the brightness scale of 0 to 255. */
    fun difference(other: SceneSample): Float {
        val evenOut = mean / other.mean
        var sum = 0f
        for (i in cells.indices) sum += abs(cells[i] - other.cells[i] * evenOut)
        return sum / cells.size
    }

    companion object {
        private const val COLUMNS = 16
        private const val ROWS = 12

        /** Every fourth pixel in each direction is plenty for an average. */
        private const val STEP = 4

        fun of(luma: ByteBuffer, width: Int, height: Int, rowStride: Int): SceneSample {
            val cells = FloatArray(COLUMNS * ROWS)
            for (row in 0 until ROWS) for (column in 0 until COLUMNS) {
                var sum = 0
                var count = 0
                for (y in row * height / ROWS until (row + 1) * height / ROWS step STEP) {
                    val start = y * rowStride
                    for (x in column * width / COLUMNS until (column + 1) * width / COLUMNS step STEP) {
                        sum += luma.get(start + x).toInt() and 0xFF
                        count++
                    }
                }
                cells[row * COLUMNS + column] = sum.toFloat() / count
            }
            return SceneSample(cells)
        }
    }
}
