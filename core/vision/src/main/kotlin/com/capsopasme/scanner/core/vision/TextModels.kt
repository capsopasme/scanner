package com.capsopasme.scanner.core.vision

import java.io.InputStream
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.dnn.Dnn
import org.opencv.dnn.Net

/** Reads a network in ONNX format. The stream is closed. */
internal fun readNetwork(source: InputStream): Net = matScope {
    // Copied piece by piece: as one array, a large model would take a good part of the Java heap.
    val bytes = source.use {
        val content = own(Mat(it.available(), 1, CvType.CV_8UC1))
        val piece = ByteArray(PIECE)
        var at = 0
        while (true) {
            val count = it.read(piece)
            if (count < 0) break
            check(at + count <= content.rows()) { "The model is longer than announced" }
            content.put(at, 0, if (count == PIECE) piece else piece.copyOf(count))
            at += count
        }
        check(at == content.rows()) { "The model is cut short" }
        content
    }
    Dnn.readNetFromONNX(own(MatOfByte(bytes)))
}

private const val PIECE = 1 shl 16

/**
 * The two PP-OCRv6 networks: one marks where text is, the other reads one line of it. OpenCV networks are
 * not thread-safe, so calls take turns, one line at a time.
 *
 * Both hold on to a lot of memory once they have been used, so they are loaded when needed and let go
 * again with [release].
 */
internal class TextModels(private val open: (asset: String) -> InputStream) {
    private var finder: Net? = null
    private var reader: Net? = null

    /** The characters the reading network can tell apart, by class. Class 0 means "nothing". */
    val alphabet: IntArray by lazy {
        val characters = open(ALPHABET).use { it.readBytes() }.toString(Charsets.UTF_8)
        intArrayOf(0) + characters.codePoints().toArray() + intArrayOf(' '.code)
    }

    /** For an image in OpenCV's input format, how likely each of its pixels belongs to text. */
    @Synchronized
    fun findText(input: Mat): Mat {
        val net = finder ?: load(FINDER).also { finder = it }
        net.setInput(input)
        return net.forward()
    }

    /** For the image of a line, how likely each class is at each step along it. */
    @Synchronized
    fun readLine(input: Mat): Mat {
        val net = reader ?: load(READER).also { reader = it }
        net.setInput(input)
        return net.forward()
    }

    @Synchronized
    fun prepare() {
        finder = finder ?: load(FINDER)
        reader = reader ?: load(READER)
        alphabet
    }

    private fun load(asset: String): Net {
        OpenCv.ensureLoaded()
        return readNetwork(open(asset))
    }

    fun release() {
        synchronized(this) {
            if (finder == null && reader == null) return
            finder = null
            reader = null
        }
        // OpenCV frees a network when its Java object is collected, which would not happen soon by itself:
        // to the collector, these objects look tiny.
        Runtime.getRuntime().gc()
    }

    companion object {
        const val FINDER = "models/ppocrv6_small_det.onnx"
        const val READER = "models/ppocrv6_small_rec.onnx"
        const val ALPHABET = "models/ppocrv6_small_rec.txt"
    }
}
