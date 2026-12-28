package com.capsopasme.scanner.core.pdf

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException

/** The facts a PDF needs about a JPEG in order to embed it unchanged. */
data class JpegHeader(val width: Int, val height: Int, val components: Int, val bitsPerComponent: Int) {
    companion object {
        private const val MARKER_PREFIX = 0xFF
        private const val START_OF_IMAGE = 0xD8
        private const val START_OF_SCAN = 0xDA
        private const val END_OF_IMAGE = 0xD9
        private const val LENGTH_BYTES = 2

        /** Baseline, extended and progressive frames: the kinds every PDF reader can decode. */
        private val supportedFrames = 0xC0..0xC2

        /** Markers that stand alone, without a length field. */
        private val standalone = (0xD0..0xD7).toSet() + 0x01

        fun read(file: File): JpegHeader = DataInputStream(file.inputStream().buffered()).use { read(it, file.name) }

        private fun read(input: DataInputStream, name: String): JpegHeader {
            try {
                if (input.readUnsignedByte() != MARKER_PREFIX || input.readUnsignedByte() != START_OF_IMAGE) {
                    throw IOException("$name is not a JPEG")
                }
                while (true) {
                    val marker = input.nextMarker()
                    if (marker in standalone) continue
                    if (marker == START_OF_SCAN || marker == END_OF_IMAGE) break
                    val length = input.readUnsignedShort() - LENGTH_BYTES
                    if (marker in supportedFrames) {
                        val bits = input.readUnsignedByte()
                        val height = input.readUnsignedShort()
                        val width = input.readUnsignedShort()
                        return JpegHeader(width, height, input.readUnsignedByte(), bits)
                    }
                    input.skipFully(length)
                }
            } catch (e: EOFException) {
                throw IOException("$name is cut short", e)
            }
            throw IOException("$name has no frame a PDF can hold")
        }

        private fun DataInputStream.nextMarker(): Int {
            if (readUnsignedByte() != MARKER_PREFIX) throw IOException("Damaged JPEG: marker expected")
            var marker = readUnsignedByte()
            while (marker == MARKER_PREFIX) marker = readUnsignedByte()
            return marker
        }

        private fun DataInputStream.skipFully(count: Int) {
            var left = count
            while (left > 0) {
                val skipped = skipBytes(left)
                if (skipped == 0) throw EOFException()
                left -= skipped
            }
        }
    }
}
