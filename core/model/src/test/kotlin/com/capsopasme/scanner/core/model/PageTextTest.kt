package com.capsopasme.scanner.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PageTextTest {
    /** Characters of equal width, in a line [height] high that starts at [x], [y]. */
    private fun line(text: String, x: Float, y: Float, width: Float, height: Float = .1f, lead: Lead = Lead.NextRow) = TextLine(
        text,
        Quad(NormPoint(x, y), NormPoint(x + width, y), NormPoint(x + width, y + height), NormPoint(x, y + height)),
        List(text.length + 1) { it / text.length.toFloat() },
        lead,
    )

    private val page = PageText(
        listOf(
            line("租房合", 0f, 0f, .3f),
            line("同 Lease", .5f, .2f, .5f),
            line("Total", 0f, .4f, .5f, lead = Lead.NewParagraph),
            line("42", .8f, .4f, .2f, lead = Lead.SameRow),
        ),
    )

    private fun places(query: String) = page.find(searchWords(query)).flatten().map { "%.2f-%.2f @%.1f".format(it.topLeft.x, it.topRight.x, it.topLeft.y) }

    @Test
    fun linesArePutTogether() = assertThat(page.text).isEqualTo("租房合\n同 Lease\n\nTotal 42")

    @Test
    fun wordsAreFoundWhereTheyArePrinted() {
        assertThat(places("total")).containsExactly("0.00-0.50 @0.4")
        assertThat(places("ＬＥＡ")).containsExactly("0.64-0.86 @0.2")
        assertThat(places("nothing")).isEmpty()
        assertThat(page.find(searchWords("42 lease"))).hasSize(2)
        assertThat(places("42 lease").first()).isEqualTo(places("lease").single())
        assertThat(places(" ")).isEmpty()
    }

    @Test
    fun aWordThatGoesOnInTheNextLineIsFoundInBoth() {
        assertThat(places("合同")).containsExactly("0.20-0.30 @0.0", "0.50-0.57 @0.2")
    }

    @Test
    fun theNearestPositionIsFound() {
        fun at(x: Float, y: Float, reach: Float = Float.MAX_VALUE) = page.positionAt(NormPoint(x, y), 1000f, 1000f, reach)
        assertThat(at(0f, .05f)).isEqualTo(0)
        assertThat(at(.12f, .02f)).isEqualTo(1)
        assertThat(at(.4f, .05f)).isEqualTo(3) // Beyond the end of the first line.
        assertThat(at(.72f, .45f)).isEqualTo(page.text.indexOf("42"))
        assertThat(at(.99f, .99f)).isEqualTo(page.text.length)
        assertThat(at(.4f, .9f, reach = 100f)).isNull()
        assertThat(PageText.Empty.positionAt(NormPoint(0f, 0f), 1f, 1f)).isNull()
    }

    @Test
    fun partsOfATextHaveTheirPlaces() {
        assertThat(page.places(0, page.text.length)).hasSize(4)
        assertThat(page.places(3, 4)).isEmpty() // Only the line break.
    }
}
