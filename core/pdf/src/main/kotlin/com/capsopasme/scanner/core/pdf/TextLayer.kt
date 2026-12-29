package com.capsopasme.scanner.core.pdf

import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.model.TextLine
import java.util.Locale
import kotlin.math.hypot

/**
 * Numbers for the characters of a document, in the order they first appear.
 *
 * PDF text consists of numbers, and what they stand for is listed in the font's `ToUnicode` map. Numbering
 * only the characters that are used keeps that map complete, short, and correct for every character there is,
 * including those that take two units in UTF-16.
 */
internal class CharacterNumbers {
    private val numbers = LinkedHashMap<Int, Int>()

    /** 0 is reserved for "no character". */
    val count: Int get() = numbers.size + 1

    /** Null for characters that cannot be written: broken ones, and those after the first 65,535. */
    fun of(codePoint: Int): Int? = when {
        codePoint in 0xD800..0xDFFF || Character.isISOControl(codePoint) -> null
        codePoint !in numbers && numbers.size == MAX -> null
        else -> numbers.getOrPut(codePoint) { numbers.size + 1 }
    }

    fun toUnicodeMap(): String = buildString {
        append("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n")
        append("/CIDSystemInfo <</Registry (Adobe) /Ordering (UCS) /Supplement 0>> def\n")
        append("/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n")
        append("1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n")
        for (part in numbers.entries.chunked(MAX_ENTRIES)) {
            append("${part.size} beginbfchar\n")
            for ((codePoint, number) in part) append("<${hex(number)}> <${Character.toChars(codePoint).joinToString("") { hex(it.code) }}>\n")
            append("endbfchar\n")
        }
        append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n")
    }

    companion object {
        private const val MAX = 0xFFFF
        private const val MAX_ENTRIES = 100
        fun hex(value: Int): String = String.format(Locale.ROOT, "%04X", value)
    }
}

/** Where the image of a page is on its sheet, in points from the bottom left. */
internal class Placement(val left: Double, val bottom: Double, val width: Double, val height: Double)

/**
 * Drawing instructions that put the text of a page over its image, exactly where it is printed, but without
 * drawing anything.
 */
internal class TextLayer(private val font: String, private val numbers: CharacterNumbers, private val num: (Double) -> String) {
    /** Empty when there is no text. */
    fun instructions(page: PageText, image: Placement): String {
        val lines = page.lines.mapNotNull { line(it, image) }
        // 3 Tr: neither fill nor outline the characters.
        return if (lines.isEmpty()) "" else lines.joinToString("\n", "BT\n3 Tr\n", "\nET")
    }

    private fun line(line: TextLine, image: Placement): String? {
        fun NormPoint.x() = image.left + x * image.width
        fun NormPoint.y() = image.bottom + (1 - y) * image.height
        val start = line.box.bottomLeft
        val end = line.box.bottomRight
        val length = hypot(end.x() - start.x(), end.y() - start.y())
        val size = hypot(line.box.topLeft.x() - start.x(), line.box.topLeft.y() - start.y())
        if (length < MIN_LENGTH || size < MIN_LENGTH) return null
        val cosine = (end.x() - start.x()) / length
        val sine = (end.y() - start.y()) / length
        // The baseline is a little above the lower edge of the line, as deep as the font goes below it.
        val depth = -GlyphlessFont.DESCENT / 1000.0 * size
        val x = start.x() - sine * depth
        val y = start.y() + cosine * depth
        val parts = StringBuilder()
        // Where the last part ended, in points along the line.
        var at = 0.0
        for (part in parts(line)) {
            val numbers = part.codePoints.mapNotNull(numbers::of)
            val width = (part.to - part.from) * length
            if (numbers.isEmpty() || width < MIN_LENGTH) continue
            val from = part.from * length
            // Characters are as wide as the font size, so this makes them fill the part exactly.
            val stretch = width / (numbers.size * size) * 100
            if (from - at > MIN_LENGTH || at - from > MIN_LENGTH || at == 0.0) {
                parts.append("${precise(cosine)} ${precise(sine)} ${precise(-sine)} ${precise(cosine)} ${num(x + cosine * from)} ${num(y + sine * from)} Tm ")
            }
            parts.append("${num(stretch)} Tz <${numbers.joinToString("", transform = CharacterNumbers::hex)}> Tj ")
            at = part.to * length
        }
        return if (parts.isEmpty()) null else "/$font ${num(size)} Tf $parts".trimEnd()
    }

    private class Part(val codePoints: List<Int>, val from: Float, val to: Float)

    /**
     * Cuts a line wherever the usual width of characters changes: between words and spaces, and between
     * Chinese and Latin text. Within a part, characters are about equally wide.
     */
    private fun parts(line: TextLine): List<Part> {
        val parts = ArrayList<Part>()
        var start = 0
        while (start < line.text.length) {
            val kind = Kind.of(line.text.codePointAt(start))
            var end = start
            val codePoints = ArrayList<Int>()
            while (end < line.text.length) {
                val codePoint = line.text.codePointAt(end)
                if (Kind.of(codePoint) != kind) break
                codePoints += codePoint
                end += Character.charCount(codePoint)
            }
            parts += Part(codePoints, line.stops[start], line.stops[end])
            start = end
        }
        return parts
    }

    private enum class Kind {
        Space, Narrow, Wide;

        companion object {
            fun of(codePoint: Int): Kind = when {
                Character.isSpaceChar(codePoint) -> Space
                Character.isIdeographic(codePoint) || codePoint in 0x3000..0x30FF || codePoint in 0xFF00..0xFF60 || codePoint in 0xAC00..0xD7AF -> Wide
                else -> Narrow
            }
        }
    }

    /** Directions need more digits than positions: an error here grows along the line. */
    private fun precise(value: Double) = String.format(Locale.ROOT, "%.5f", value).trimEnd('0').trimEnd('.').let { if (it == "-0") "0" else it }

    private companion object {
        const val MIN_LENGTH = .01
    }
}
