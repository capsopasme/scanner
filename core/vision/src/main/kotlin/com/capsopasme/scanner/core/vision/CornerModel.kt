package com.capsopasme.scanner.core.vision

import java.io.InputStream
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.dnn.Dnn
import org.opencv.dnn.Net

/**
 * How strongly each spot of an upright image looks like a page corner.
 *
 * The network reports the four corners separately, but on a page turned by about 45 degrees it can
 * no longer tell "top left" from "top right". Keeping only the strongest of the four per spot, and
 * sorting the corners afterwards, avoids that confusion.
 */
internal class CornerHeatmap(val values: FloatArray) {
    init {
        require(values.size == SIZE * SIZE)
    }

    /** Turns the map clockwise by [quarterTurns] times 90 degrees. */
    fun rotated(quarterTurns: Int): CornerHeatmap {
        val turns = Math.floorMod(quarterTurns, QUARTERS)
        if (turns == 0) return this
        val last = SIZE - 1
        return CornerHeatmap(
            FloatArray(SIZE * SIZE) { index ->
                val x = index % SIZE
                val y = index / SIZE
                when (turns) {
                    1 -> values[(last - x) * SIZE + y]
                    2 -> values[(last - y) * SIZE + last - x]
                    else -> values[x * SIZE + last - y]
                }
            },
        )
    }

    /** The strongest value within two cells of a normalised position, or 0 outside the image. */
    fun around(x: Float, y: Float): Float {
        val column = (x * SIZE).toInt()
        val row = (y * SIZE).toInt()
        if (x < 0 || y < 0 || column >= SIZE || row >= SIZE) return 0f
        var best = 0f
        for (r in maxOf(0, row - REACH)..minOf(SIZE - 1, row + REACH)) {
            for (c in maxOf(0, column - REACH)..minOf(SIZE - 1, column + REACH)) {
                best = maxOf(best, values[r * SIZE + c])
            }
        }
        return best
    }

    companion object {
        const val SIZE = 128
        private const val QUARTERS = 4
        private const val REACH = 2

        fun mean(maps: List<CornerHeatmap>): CornerHeatmap =
            maps.singleOrNull() ?: CornerHeatmap(FloatArray(SIZE * SIZE) { i -> maps.sumOf { it.values[i].toDouble() }.toFloat() / maps.size })

        fun max(maps: List<CornerHeatmap>): CornerHeatmap =
            maps.singleOrNull() ?: CornerHeatmap(FloatArray(SIZE * SIZE) { i -> maps.maxOf { it.values[i] } })
    }
}

/**
 * The DocAligner LCNet100 network, run by OpenCV's own inference engine.
 *
 * Live preview and still capture share one instance. OpenCV networks are not thread-safe, so calls
 * take turns.
 */
internal class CornerModel(private val open: () -> InputStream) {
    private val net: Net by lazy {
        OpenCv.ensureLoaded()
        val bytes = MatOfByte(*open().use { it.readBytes() })
        try {
            Dnn.readNetFromONNX(bytes)
        } finally {
            bytes.release()
        }
    }

    private val output = FloatArray(CHANNELS * CornerHeatmap.SIZE * CornerHeatmap.SIZE)

    /** [bgr] must be [INPUT_SIZE] pixels square. */
    @Synchronized
    fun run(bgr: Mat): CornerHeatmap = matScope {
        val blob = own(Dnn.blobFromImage(bgr, 1.0 / 255, Size(INPUT_SIZE, INPUT_SIZE), Scalar.all(0.0), false, false))
        net.setInput(blob)
        val cells = CornerHeatmap.SIZE * CornerHeatmap.SIZE
        own(net.forward()).let { own(it.reshape(1, 1)) }.get(0, 0, output)
        CornerHeatmap(
            FloatArray(cells) { i ->
                maxOf(output[i], output[cells + i], maxOf(output[2 * cells + i], output[3 * cells + i]))
            },
        )
    }

    companion object {
        const val INPUT_SIZE = 256.0
        const val ASSET = "models/docaligner_lcnet100.onnx"
        private const val CHANNELS = 4
    }
}
