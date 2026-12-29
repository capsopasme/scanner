package com.capsopasme.scanner.core.pdf

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/**
 * A TrueType font whose characters are all blank and equally wide.
 *
 * Text that is only there to be searched and copied needs a font like any other, or some readers ignore it.
 * This one has everything they look for and takes less than a kilobyte, where a font that covers Chinese would
 * take megabytes.
 */
internal object GlyphlessFont {
    const val NAME = "Glyphless"

    /** Everything is measured in thousandths of the font size. Characters are as wide as they are high. */
    const val WIDTH = 1000
    const val ASCENT = 800
    const val DESCENT = -200

    val file: ByteArray by lazy(::build)

    private fun build(): ByteArray {
        val tables = sortedMapOf(
            "OS/2" to os2(),
            "cmap" to table {
                writeShort(0) // Version
                writeShort(1) // One map: Windows, Unicode
                writeShort(3)
                writeShort(1)
                writeInt(12)
                writeShort(4) // Format 4 with only its closing segment, so no character is mapped.
                writeShort(24)
                writeShort(0)
                writeShort(2)
                writeShort(2)
                writeShort(0)
                writeShort(0)
                writeShort(0xFFFF)
                writeShort(0)
                writeShort(0xFFFF)
                writeShort(1)
                writeShort(0)
            },
            "glyf" to glyph(),
            "head" to head(checksum = 0),
            "hhea" to table {
                writeInt(0x00010000)
                writeShort(ASCENT)
                writeShort(DESCENT)
                writeShort(0)
                writeShort(WIDTH)
                repeat(3) { writeShort(0) }
                writeShort(1)
                repeat(7) { writeShort(0) }
                writeShort(1) // One width for all glyphs
            },
            "hmtx" to table {
                writeShort(WIDTH)
                writeShort(0)
                writeShort(0)
            },
            // Where glyphs start, in units of two bytes. Glyph 0 is empty.
            "loca" to table {
                writeShort(0)
                writeShort(0)
                writeShort(glyph().size / 2)
            },
            "maxp" to table {
                writeInt(0x00010000)
                writeShort(GLYPHS)
                writeShort(3)
                writeShort(1)
                repeat(2) { writeShort(0) }
                writeShort(1)
                repeat(8) { writeShort(0) }
            },
            "name" to name(),
            "post" to table {
                writeInt(0x00030000) // Without names of glyphs
                repeat(7) { writeInt(0) }
            },
        )
        val font = assemble(tables)
        // The checksum of the whole font goes into its header.
        tables["head"] = head(checksum = 0xB1B0AFBA.toInt() - checksum(font))
        return assemble(tables, checksums = tables.mapValues { (name, data) -> checksum(if (name == "head") head(0) else data) })
    }

    private fun assemble(tables: Map<String, ByteArray>, checksums: Map<String, Int> = tables.mapValues { checksum(it.value) }) = table {
        writeInt(0x00010000)
        val powerOfTwo = Integer.highestOneBit(tables.size)
        writeShort(tables.size)
        writeShort(powerOfTwo * 16)
        writeShort(Integer.numberOfTrailingZeros(powerOfTwo))
        writeShort((tables.size - powerOfTwo) * 16)
        var offset = 12 + 16 * tables.size
        for ((name, data) in tables) {
            write(name.toByteArray(Charsets.US_ASCII))
            writeInt(checksums.getValue(name))
            writeInt(offset)
            writeInt(data.size)
            offset += padded(data.size)
        }
        for (data in tables.values) write(data.copyOf(padded(data.size)))
    }

    /**
     * A line from one corner to the other and back again. It encloses nothing, so there is nothing to see, but
     * it has a size. PDFium, which Chrome and many Android viewers are built on, passes over text without one.
     */
    private fun glyph() = table {
        writeShort(1)
        writeShort(0)
        writeShort(DESCENT)
        writeShort(WIDTH)
        writeShort(ASCENT)
        writeShort(2) // The last of three points
        writeShort(0)
        write(byteArrayOf(1, 1, 1))
        intArrayOf(0, WIDTH, -WIDTH, DESCENT, ASCENT - DESCENT, DESCENT - ASCENT).forEach(::writeShort)
        writeByte(0)
    }

    private fun head(checksum: Int) = table {
        writeInt(0x00010000)
        writeInt(0x00010000)
        writeInt(checksum)
        writeInt(0x5F0F3CF5)
        writeShort(0)
        writeShort(1000) // Units per em
        writeLong(0)
        writeLong(0)
        writeShort(0)
        writeShort(DESCENT)
        writeShort(WIDTH)
        writeShort(ASCENT)
        writeShort(0)
        writeShort(8)
        writeShort(2)
        writeShort(0)
        writeShort(0)
    }

    private fun os2() = table {
        writeShort(3)
        writeShort(WIDTH)
        writeShort(400)
        writeShort(5)
        writeShort(0) // May be embedded without restrictions
        repeat(11) { writeShort(0) }
        write(ByteArray(10))
        repeat(4) { writeInt(0) }
        write("NONE".toByteArray(Charsets.US_ASCII))
        writeShort(0x40)
        writeShort(0xFFFF)
        writeShort(0xFFFF)
        writeShort(ASCENT)
        writeShort(DESCENT)
        writeShort(0)
        writeShort(ASCENT)
        writeShort(-DESCENT)
        repeat(2) { writeInt(0) }
        repeat(5) { writeShort(0) }
    }

    /** Its family, style, full and PostScript names. */
    private fun name(): ByteArray {
        val entries = listOf(1 to NAME, 2 to "Regular", 4 to NAME, 6 to NAME).map { (id, text) -> id to text.toByteArray(Charsets.UTF_16BE) }
        return table {
            writeShort(0)
            writeShort(entries.size)
            writeShort(6 + 12 * entries.size)
            var offset = 0
            for ((id, text) in entries) {
                writeShort(3)
                writeShort(1)
                writeShort(0x409)
                writeShort(id)
                writeShort(text.size)
                writeShort(offset)
                offset += text.size
            }
            entries.forEach { write(it.second) }
        }
    }

    private fun checksum(data: ByteArray): Int {
        var sum = 0
        for (i in 0 until padded(data.size)) sum += ((data.getOrElse(i) { 0 }).toInt() and 0xFF) shl (24 - i % 4 * 8)
        return sum
    }

    private fun padded(size: Int) = (size + 3) / 4 * 4

    private inline fun table(write: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()

    private const val GLYPHS = 2
}
