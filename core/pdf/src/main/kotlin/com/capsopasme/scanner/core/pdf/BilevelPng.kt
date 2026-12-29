package com.capsopasme.scanner.core.pdf

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile

/**
 * A PNG with one bit per pixel.
 *
 * PNG and PDF compress pixels in the same way, down to the filter in front of each row, so the data can
 * be copied from one to the other without being unpacked.
 */
internal class BilevelPng private constructor(
    private val file: File,
    val width: Int,
    val height: Int,
    /** Where the pixels are: offset and length of each piece. */
    private val pieces: List<Pair<Long, Int>>,
) {
    val dataLength: Long get() = pieces.sumOf { it.second.toLong() }

    fun copyDataTo(output: OutputStream) = RandomAccessFile(file, "r").use { input ->
        val buffer = ByteArray(BUFFER)
        for ((offset, length) in pieces) {
            input.seek(offset)
            var left = length
            while (left > 0) {
                val count = input.read(buffer, 0, minOf(left, buffer.size))
                if (count < 0) throw EOFException("${file.name} is cut short")
                output.write(buffer, 0, count)
                left -= count
            }
        }
    }

    companion object {
        private const val BUFFER = 1 shl 16
        private const val SIGNATURE = -0x76afb1b8f2f5e5f6L // 89 50 4E 47 0D 0A 1A 0A
        private const val HEADER = 0x49484452
        private const val DATA = 0x49444154
        private const val END = 0x49454E44
        private const val HEADER_BYTES = 13
        private const val CHECKSUM_BYTES = 4

        /** @throws IOException if [file] is not such a PNG. */
        fun read(file: File): BilevelPng = try {
            DataInputStream(file.inputStream().buffered()).use { read(it, file) }
        } catch (e: EOFException) {
            throw IOException("${file.name} is cut short", e)
        }

        private fun read(input: DataInputStream, file: File): BilevelPng {
            if (input.readLong() != SIGNATURE) throw IOException("${file.name} is not a PNG")
            if (input.readInt() != HEADER_BYTES || input.readInt() != HEADER) throw IOException("${file.name} has no header")
            val width = input.readInt()
            val height = input.readInt()
            val bits = input.readUnsignedByte()
            val color = input.readUnsignedByte()
            input.skipFully(2)
            val interlacing = input.readUnsignedByte()
            if (bits != 1 || color != 0 || interlacing != 0) throw IOException("${file.name} is not black and white")
            input.skipFully(CHECKSUM_BYTES)

            val pieces = mutableListOf<Pair<Long, Int>>()
            var position = Long.SIZE_BYTES + 2L * Int.SIZE_BYTES + HEADER_BYTES + CHECKSUM_BYTES
            var length = input.readInt()
            var type = input.readInt()
            while (type != END) {
                position += 2 * Int.SIZE_BYTES
                if (type == DATA) pieces += position to length
                input.skipFully(length + CHECKSUM_BYTES)
                position += length + CHECKSUM_BYTES
                length = input.readInt()
                type = input.readInt()
            }
            if (pieces.isEmpty()) throw IOException("${file.name} has no pixels")
            return BilevelPng(file, width, height, pieces)
        }
    }
}

internal fun DataInputStream.skipFully(count: Int) {
    var left = count
    while (left > 0) {
        val skipped = skipBytes(left)
        if (skipped == 0) throw EOFException()
        left -= skipped
    }
}
