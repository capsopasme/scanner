package com.capsopasme.scanner.core.data

import com.capsopasme.scanner.core.model.Lead
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.model.TextLine
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import kotlin.math.roundToInt

/**
 * How the text of a page is stored: its lines one after the other, with all positions as whole numbers.
 * About three times as large as the text alone.
 */
internal object PageTextCodec {
    fun encode(page: PageText): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeByte(VERSION)
            out.writeInt(page.lines.size)
            for (line in page.lines) {
                val text = line.text.toByteArray()
                out.writeInt(text.size)
                out.write(text)
                for (corner in line.box.corners) {
                    out.writeShort(corner.x.toFixed())
                    out.writeShort(corner.y.toFixed())
                }
                line.stops.forEach { out.writeShort(it.toFixed()) }
                out.writeByte(line.lead.ordinal)
            }
        }
        return bytes.toByteArray()
    }

    /** @throws IOException if [bytes] were not written by [encode]. */
    fun decode(bytes: ByteArray): PageText = DataInputStream(bytes.inputStream()).use { input ->
        if (input.readByte().toInt() != VERSION) throw IOException("Unknown version")
        PageText(
            List(input.readInt()) {
                val text = ByteArray(input.readInt()).also(input::readFully).toString(Charsets.UTF_8)
                val (a, b, c, d) = List(Quad.CORNER_COUNT) { NormPoint(input.readFixed(), input.readFixed()) }
                TextLine(text, Quad(a, b, c, d), List(text.length + 1) { input.readFixed() }, Lead.entries[input.readByte().toInt()])
            },
        )
    }

    // Boxes can reach a little beyond the page, so there is room for -1 to 2.
    private fun Float.toFixed(): Int = (this * SCALE).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())

    private fun DataInputStream.readFixed(): Float = readShort() / SCALE

    private const val VERSION = 1
    private const val SCALE = 16_000f
}
