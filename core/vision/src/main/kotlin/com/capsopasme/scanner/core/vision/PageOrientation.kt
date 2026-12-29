package com.capsopasme.scanner.core.vision

import kotlin.math.abs
import org.opencv.core.Mat
import org.opencv.core.Point

/**
 * Finds out which way up a page is, by trying to read it. Text that is upside down makes little sense to
 * the network, and it says so.
 */
internal class PageOrientation(models: TextModels) {
    private val finder = LineFinder(models)
    private val reader = LineReader(models)

    /** How many quarter turns clockwise make the text on [page] upright. 0 when in doubt. */
    fun quarterTurns(page: Mat): Int {
        val boxes = finder.find(page, FINDING_SIZE)
        val isSideways = boxes.filter(LineBox::isTall).sumOf(LineBox::height) > boxes.filter(LineBox::isWide).sumOf(LineBox::length)
        val samples = boxes.filter { if (isSideways) it.isTall else it.isWide }
            .sortedByDescending { maxOf(it.length, it.height) }
            .filter { maxOf(it.length, it.height) < MAX_LENGTH * minOf(it.length, it.height) }
            .take(SAMPLES)
        if (samples.isEmpty()) return 0
        // Nearly all pages are upright, and two lines are enough to see that.
        if (!isSideways && samples.size > QUICK_SAMPLES && legibility(page, samples.take(QUICK_SAMPLES), 0) >= CLEARLY_LEGIBLE) return 0
        val likely = if (isSideways) 3 else 0
        val first = legibility(page, samples, likely)
        val other = (likely + 2) % 4
        val second = legibility(page, samples, other)
        if (maxOf(first, second) < LEGIBLE || abs(first - second) < DIFFERENCE) return 0
        val turns = if (first > second) likely else other
        return if (isWrittenDownwards(page, samples.map { it.turned(turns) })) (turns + 1) % 4 else turns
    }

    private fun legibility(page: Mat, samples: List<LineBox>, turns: Int): Double {
        val read = samples.map { reader.read(page, it.turned(turns)) }
        val characters = read.sumOf { it.text.length }
        return if (characters == 0) 0.0 else read.sumOf { it.confidence * it.text.length } / characters
    }

    /**
     * Whether [lines], which can be read as they are, are columns of Chinese or Japanese: their characters
     * then lie on their side. That shows when they are read one by one.
     */
    private fun isWrittenDownwards(page: Mat, lines: List<LineBox>): Boolean {
        val characters = lines.take(COLUMN_SAMPLES).flatMap { line ->
            val read = reader.read(page, line)
            read.text.indices.filter { Character.isIdeographic(read.text[it].code) }.spread(COLUMN_CHARACTERS)
                .map { i -> line.part(read.stops[i], read.stops[i + 1]) }
        }
        if (characters.size < COLUMN_CHARACTERS) return false
        fun legibility(turns: Int) = characters.map { reader.read(page, it.turned(turns)).confidence }.average()
        // On ordinary pages the difference is .4 and more. In columns there is next to none, because the
        // network has seen characters on their side in training.
        return legibility(0) - legibility(1) < UPRIGHT_DIFFERENCE
    }

    /** At most [count] of these, evenly spread. */
    private fun List<Int>.spread(count: Int) = if (size <= count) this else List(count) { this[it * size / count] }

    private fun LineBox.part(from: Float, to: Float): LineBox {
        fun between(a: Point, b: Point, share: Float) = Point(a.x + (b.x - a.x) * share, a.y + (b.y - a.y) * share)
        val (a, b, c, d) = corners
        return LineBox(listOf(between(a, b, from), between(a, b, to), between(d, c, to), between(d, c, from)))
    }

    companion object {
        /** Enough to read small print. */
        const val LONG_SIDE = 2000

        /** Enough to see where it is. */
        private const val FINDING_SIZE = 960
        private const val SAMPLES = 6
        private const val QUICK_SAMPLES = 2
        private const val MAX_LENGTH = 30
        private const val LEGIBLE = .74
        private const val CLEARLY_LEGIBLE = .95
        private const val DIFFERENCE = .08
        private const val UPRIGHT_DIFFERENCE = .2
        private const val COLUMN_SAMPLES = 4
        private const val COLUMN_CHARACTERS = 4
    }
}
