package com.capsopasme.scanner.feature.scan

import java.nio.ByteBuffer
import kotlin.math.abs

/** Notices whether the picture has changed, from a coarse grid of brightness averages. */
internal class SceneChange {
    private val reference = IntArray(COLUMNS * ROWS)
    private val sample = IntArray(COLUMNS * ROWS)

    fun hasChanged(luma: ByteBuffer, width: Int, height: Int, rowStride: Int): Boolean {
        for (row in 0 until ROWS) {
            val y0 = (row * 2 + 1) * height / (ROWS * 2) - BLOCK / 2
            for (column in 0 until COLUMNS) {
                val x0 = (column * 2 + 1) * width / (COLUMNS * 2) - BLOCK / 2
                var sum = 0
                for (y in y0 until y0 + BLOCK) {
                    val start = y * rowStride + x0
                    for (x in start until start + BLOCK) sum += luma.get(x).toInt() and 0xFF
                }
                sample[row * COLUMNS + column] = sum
            }
        }
        var difference = 0L
        for (i in sample.indices) difference += abs(sample[i] - reference[i])
        if (difference < THRESHOLD * BLOCK * BLOCK * sample.size) return false
        sample.copyInto(reference)
        return true
    }

    private companion object {
        const val COLUMNS = 24
        const val ROWS = 24
        const val BLOCK = 4

        /** Average change in brightness, out of 255. Sensor noise alone stays below it. */
        const val THRESHOLD = 1.6
    }
}
