package com.capsopasme.scanner.core.model

import kotlin.math.hypot

/** What comes between a line and the one before it when the text of a page is put together. */
enum class Lead(val separator: String) {
    /** Further to the right in the same row. */
    SameRow(" "),
    NextRow("\n"),
    NewParagraph("\n\n"),
}

/** Some text in one straight line, as it was found on a page. */
data class TextLine(
    val text: String,
    /**
     * Where it is. The top edge runs along the text from its start to its end, so for text that is
     * printed sideways it is not the edge nearest to the top of the page.
     */
    val box: Quad,
    /** Where each character begins, from 0 to 1 along the line, and last where the line ends. */
    val stops: List<Float>,
    val lead: Lead = Lead.NextRow,
) {
    init {
        require(stops.size == text.length + 1) { "Expected ${text.length + 1} stops but found ${stops.size}" }
    }

    /** The place of the characters from [start] until [end]. */
    fun place(start: Int, end: Int): Quad {
        val from = stops[start]
        val to = stops[end]
        return Quad(
            box.topLeft.lerp(box.topRight, from), box.topLeft.lerp(box.topRight, to),
            box.bottomLeft.lerp(box.bottomRight, to), box.bottomLeft.lerp(box.bottomRight, from),
        )
    }
}

/** Everything that was read on a page, in the order people would read it. */
data class PageText(val lines: List<TextLine>) {
    private val starts = IntArray(lines.size)

    /** All lines put together. */
    val text: String = buildString {
        lines.forEachIndexed { i, line ->
            if (i > 0) append(line.lead.separator)
            starts[i] = length
            append(line.text)
        }
    }

    /** The places on the page where the characters from [start] until [end] of [text] are, one for each line. */
    fun places(start: Int, end: Int): List<Quad> = lines.mapIndexedNotNull { i, line ->
        val from = (start - starts[i]).coerceIn(0, line.text.length)
        val to = (end - starts[i]).coerceIn(0, line.text.length)
        if (from < to) line.place(from, to) else null
    }

    private val folded by lazy { FoldedText(text) }

    /** The places of each time one of [words], which come from [searchWords], is on the page, in reading order. */
    fun find(words: List<String>): List<List<Quad>> =
        words.flatMap(folded::find).sortedBy(IntRange::first).map { places(it.first, it.last + 1) }

    /**
     * The position in [text] between two characters that is nearest to [point]. Distances are measured on a
     * page [width] wide and [height] high. Null when no line is within [reach].
     */
    fun positionAt(point: NormPoint, width: Float, height: Float, reach: Float = Float.MAX_VALUE): Int? {
        var best: Int? = null
        var nearest = reach
        lines.forEachIndexed { i, line ->
            val a = line.box.topLeft.lerp(line.box.bottomLeft, .5f)
            val b = line.box.topRight.lerp(line.box.bottomRight, .5f)
            val dx = (b.x - a.x) * width
            val dy = (b.y - a.y) * height
            val px = (point.x - a.x) * width
            val py = (point.y - a.y) * height
            val length = hypot(dx, dy).coerceAtLeast(1e-6f)
            val along = (px * dx + py * dy) / length
            val across = (px * dy - py * dx) / length
            val half = hypot((line.box.bottomLeft.x - line.box.topLeft.x) * width, (line.box.bottomLeft.y - line.box.topLeft.y) * height) / 2
            val distance = hypot(
                maxOf(-along, along - length, 0f),
                maxOf(kotlin.math.abs(across) - half, 0f),
            )
            // Inside of several, the one whose middle is nearest.
            val rank = distance + kotlin.math.abs(across) * TIE
            if (distance <= reach && (best == null || rank < nearest)) {
                nearest = rank
                val share = (along / length).coerceIn(0f, 1f)
                best = starts[i] + line.stops.indices.minBy { kotlin.math.abs(line.stops[it] - share) }
            }
        }
        return best
    }

    companion object {
        private const val TIE = .01f
        val Empty = PageText(emptyList())
    }
}
