package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.Lead
import kotlin.math.abs

/** The space a line of text takes up on an upright page. */
internal class Area(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val width: Double get() = right - left
    val height: Double get() = bottom - top
    val middle: Double get() = (top + bottom) / 2

    companion object {
        fun of(box: LineBox) = Area(
            box.corners.minOf { it.x }, box.corners.minOf { it.y }, box.corners.maxOf { it.x }, box.corners.maxOf { it.y },
        )
    }
}

/**
 * Puts lines in the order people read them: row by row from the top, except that columns of running text are
 * read one after the other. Short entries next to each other, as in tables, forms and receipts, stay in
 * their rows.
 */
internal object ReadingOrder {
    /** A line's place in the order, and how it follows the one before. */
    data class Entry(val index: Int, val lead: Lead)

    fun of(areas: List<Area>): List<Entry> {
        if (areas.isEmpty()) return emptyList()
        val lineHeight = areas.map(Area::height).sorted()[areas.size / 2]
        val order = ArrayList<Entry>(areas.size)
        for (block in blocks(areas.withIndex().map { Item(it.index, it.value) }, lineHeight)) addRows(block, order)
        return order
    }

    private class Item(val index: Int, val area: Area)

    /** Splits the page wherever a gap runs down between two columns of text. */
    private fun blocks(items: List<Item>, lineHeight: Double): List<List<Item>> {
        val gap = widestGap(items, lineHeight) ?: return listOf(items)
        val (above, rest) = items.partition { it.area.middle < gap.top }
        val (below, beside) = rest.partition { it.area.middle > gap.bottom }
        val (left, right) = beside.partition { it.area.right <= gap.x + 1 }
        return listOf(above, left, right, below).filter { it.isNotEmpty() }.flatMap { blocks(it, lineHeight) }
    }

    /** A gap at [x], from [top] to [bottom]. */
    private class Gap(val x: Double, val top: Double, val bottom: Double)

    private fun widestGap(items: List<Item>, lineHeight: Double): Gap? {
        if (items.size < 2 * MIN_ROWS) return null
        val width = GAP * lineHeight
        var best: Gap? = null
        // A gap between columns begins where some line ends.
        for (x in items.map { it.area.right }.distinct()) {
            val inTheWay = items.filter { it.area.left < x + width && it.area.right > x + 1 }.sortedBy { it.area.top }
            val edges = listOf(Double.NEGATIVE_INFINITY) + inTheWay.map { it.area.bottom }.runningReduce(::maxOf)
            for (i in edges.indices) {
                val top = edges[i]
                val bottom = inTheWay.getOrNull(i)?.area?.top ?: Double.POSITIVE_INFINITY
                if (bottom - top < MIN_ROWS * lineHeight) continue
                val beside = items.filter { it.area.middle in top..bottom }
                val (left, right) = beside.partition { it.area.right <= x + 1 }
                if (!isColumn(left) || !isColumn(right)) continue
                val from = maxOf(left.minOf { it.area.top }, right.minOf { it.area.top })
                val to = minOf(left.maxOf { it.area.bottom }, right.maxOf { it.area.bottom })
                if (best == null || to - from > best.bottom - best.top) best = Gap(x, top, bottom)
            }
        }
        return best
    }

    /** Whether these lines are running text: several of them, long, and most of them about equally so. */
    private fun isColumn(items: List<Item>): Boolean {
        val rows = rows(items)
        if (rows.size < MIN_ROWS) return false
        val left = items.minOf { it.area.left }
        val right = items.maxOf { it.area.right }
        val full = rows.count { row ->
            val length = row.sumOf { it.area.width }
            length > FULL_ROW * (right - left) && length > LONG_ROW * row.maxOf { it.area.height }
        }
        return full >= rows.size * FULL_ROWS
    }

    private fun rows(items: List<Item>): List<List<Item>> {
        val rows = ArrayList<ArrayList<Item>>()
        for (item in items.sortedBy { it.area.middle }) {
            val row = rows.lastOrNull()
            val fits = row != null && row.any { other ->
                abs(other.area.middle - item.area.middle) < SAME_ROW * minOf(other.area.height, item.area.height)
            } && row.none { other -> overlap(other.area, item.area) > SAME_ROW * minOf(other.area.width, item.area.width) }
            if (fits) row.add(item) else rows += arrayListOf(item)
        }
        return rows.onEach { row -> row.sortBy { it.area.left } }
    }

    private fun overlap(a: Area, b: Area) = minOf(a.right, b.right) - maxOf(a.left, b.left)

    private fun addRows(items: List<Item>, order: MutableList<Entry>) {
        var bottom = Double.NaN
        for (row in rows(items)) {
            val top = row.minOf { it.area.top }
            val height = row.maxOf { it.area.height }
            val lead = if (bottom.isNaN() || top - bottom > PARAGRAPH * height) Lead.NewParagraph else Lead.NextRow
            row.forEachIndexed { i, item -> order += Entry(item.index, if (i == 0) lead else Lead.SameRow) }
            bottom = row.maxOf { it.area.bottom }
        }
    }

    /** All of these are in line heights, or shares of a length. */
    private const val GAP = .6
    private const val MIN_ROWS = 3
    private const val FULL_ROW = .6
    private const val LONG_ROW = 6
    private const val FULL_ROWS = .5
    private const val SAME_ROW = .5
    private const val PARAGRAPH = .9
}
