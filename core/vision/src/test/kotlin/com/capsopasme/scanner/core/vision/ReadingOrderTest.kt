package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.Lead
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ReadingOrderTest {
    private val names = ArrayList<String>()
    private val areas = ArrayList<Area>()

    /** Lines 30 high, one every 50 unless [step] says otherwise. */
    private fun column(name: String, x: Int, y: Int, width: Int, count: Int, step: Int = 50) = repeat(count) { i ->
        names += "$name${i + 1}"
        // The last line of a paragraph is short.
        areas += Area(x.toDouble(), y + i * step.toDouble(), x + if (i > 0 && i == count - 1) width * .4 else width.toDouble(), y + i * step + 30.0)
    }

    /** As it would be read, with "|" for "in the same row" and "/" for a new paragraph. */
    private fun read(): String {
        val shuffled = areas.indices.sortedBy { (it * 7919) % 101 }
        return ReadingOrder.of(shuffled.map(areas::get)).joinToString("") { (index, lead) ->
            when (lead) {
                Lead.SameRow -> "|"
                Lead.NextRow -> " "
                Lead.NewParagraph -> "/"
            } + names[shuffled[index]]
        }
    }

    @Test
    fun `lines are read from the top, with gaps between paragraphs`() {
        column("a", 100, 100, 800, 3)
        column("b", 100, 330, 800, 2)
        assertThat(read()).isEqualTo("/a1 a2 a3/b1 b2")
    }

    @Test
    fun `columns under a title are read one after the other`() {
        column("title", 100, 40, 1500, 1)
        column("a", 100, 100, 380, 6)
        column("b", 520, 100, 380, 6)
        column("foot", 100, 460, 800, 1)
        assertThat(read()).isEqualTo("/title1/a1 a2 a3 a4 a5 a6/b1 b2 b3 b4 b5 b6/foot1")
    }

    @Test
    fun `three columns`() {
        column("a", 0, 100, 280, 5)
        column("b", 320, 110, 280, 5)
        column("c", 640, 90, 280, 5)
        assertThat(read()).isEqualTo("/a1 a2 a3 a4 a5/b1 b2 b3 b4 b5/c1 c2 c3 c4 c5")
    }

    @Test
    fun `tables and receipts are read by their rows`() {
        for (row in 0 until 5) {
            names += listOf("name$row", "count$row", "price$row")
            val y = 100.0 + row * 50
            areas += listOf(Area(100.0, y, 330.0 + row * 9, y + 30), Area(500.0, y + 3, 520.0, y + 33), Area(700.0, y - 2, 780.0, y + 28))
        }
        assertThat(read()).startsWith("/name0|count0|price0 name1|count1|price1 name2")
    }

    @Test
    fun `a page without text`() = assertThat(ReadingOrder.of(emptyList())).isEmpty()
}
