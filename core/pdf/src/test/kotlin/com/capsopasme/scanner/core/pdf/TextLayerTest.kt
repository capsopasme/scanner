package com.capsopasme.scanner.core.pdf

import com.capsopasme.scanner.core.model.Lead
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.model.TextLine
import com.google.common.truth.Truth.assertThat
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import org.apache.fontbox.ttf.TTFParser
import org.apache.pdfbox.Loader
import org.apache.pdfbox.io.RandomAccessReadBuffer
import org.apache.pdfbox.pdmodel.font.PDType0Font
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The text must come out of the PDF as it went in, and be where it is printed. */
class TextLayerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val image by lazy {
        folder.newFile("page.jpg").also { file ->
            val white = BufferedImage(1000, 1414, BufferedImage.TYPE_INT_RGB)
            white.createGraphics().apply {
                color = Color.WHITE
                fillRect(0, 0, 1000, 1414)
                dispose()
            }
            ImageIO.write(white, "jpg", file)
        }
    }

    private fun box(x: Float, y: Float, width: Float, height: Float) =
        Quad(NormPoint(x, y), NormPoint(x + width, y), NormPoint(x + width, y + height), NormPoint(x, y + height))

    /** Characters of equal width. */
    private fun line(text: String, box: Quad, lead: Lead = Lead.NextRow) =
        TextLine(text, box, List(text.length + 1) { it / text.length.toFloat() }, lead)

    private fun pdf(vararg pages: PageText, size: PdfPageSize? = null): File = folder.newFile().also { file ->
        PdfWriter(file.outputStream()).use { pdf ->
            pages.forEach { pdf.addJpegPage(image, size, it) }
            pdf.finish("Test")
        }
    }

    private fun extract(file: File): String = Loader.loadPDF(file).use { PDFTextStripper().getText(it) }.trimEnd()

    @Test
    fun `every kind of character comes back`() {
        val lines = listOf(
            "租房合同（第3版）：甲方、乙方", "The tenant pays 1,250.50 € — on “time”.", "Résumé naïve Ærø ß",
            "𠮷野家 と 𩸽 🚗", "(a) <b> [c] {d} \\ / % # & '\"", "ひらがな カタカナ 한국어 Ελλάδα Привет",
        )
        val page = PageText(lines.mapIndexed { i, text -> line(text, box(.1f, .1f + i * .08f, .8f, .03f)) })
        assertThat(extract(pdf(page)).lines()).isEqualTo(lines)
    }

    @Test
    fun `several pages share one font, with all characters in it`() {
        // More different characters than fit into one block of the map.
        val pages = List(3) { p -> PageText(List(10) { l -> line(String(CharArray(30) { '\u4e00' + p * 300 + l * 30 + it }), box(.1f, .1f + l * .06f, .8f, .02f)) }) }
        val file = pdf(*pages.toTypedArray())
        assertThat(extract(file).filterNot(Char::isWhitespace)).isEqualTo(pages.joinToString("") { it.text }.filterNot(Char::isWhitespace))
        Loader.loadPDF(file).use { document ->
            val fonts = document.pages.map { page -> page.resources.getFont(page.resources.fontNames.single()) as PDType0Font }
            assertThat(fonts.map { it.cosObject }.toSet()).hasSize(1)
            assertThat(fonts.first().isEmbedded).isTrue()
        }
    }

    @Test
    fun `characters are where they are printed`() {
        val text = PageText(listOf(line("合同 deposit", box(.1f, .5f, .4f, .04f))))
        // On a wider sheet, the page is in the middle.
        val file = pdf(text, size = PdfPageSize(800.0, 707.0))
        val found = ArrayList<TextPosition>()
        Loader.loadPDF(file).use { document ->
            object : PDFTextStripper() {
                override fun processTextPosition(text: TextPosition) {
                    found += text
                }
            }.getText(document)
        }
        val left = 150 + .1f * 500
        val step = .4f * 500 / 10
        assertThat(found).hasSize(10)
        found.forEachIndexed { i, position ->
            assertThat(position.xDirAdj).isWithin(.1f).of(left + i * step)
            assertThat(position.widthDirAdj).isWithin(.1f).of(step)
            // The baseline is a fifth of the way up from the lower edge.
            assertThat(position.yDirAdj).isWithin(.1f).of((.54f - .008f) * 707)
        }
    }

    @Test
    fun `slanted, sideways and upside-down lines keep their direction`() {
        val slanted = Quad(NormPoint(.1f, .1f), NormPoint(.5f, .12f), NormPoint(.499f, .14f), NormPoint(.099f, .12f))
        val up = Quad(NormPoint(.8f, .6f), NormPoint(.8f, .3f), NormPoint(.84f, .3f), NormPoint(.84f, .6f))
        val upsideDown = Quad(NormPoint(.5f, .9f), NormPoint(.1f, .9f), NormPoint(.1f, .87f), NormPoint(.5f, .87f))
        val file = pdf(PageText(listOf(line("slanted", slanted), line("up", up), line("over", upsideDown))))
        val directions = LinkedHashMap<String, Float>()
        Loader.loadPDF(file).use { document ->
            object : PDFTextStripper() {
                override fun processTextPosition(text: TextPosition) {
                    directions.putIfAbsent(text.unicode, text.textMatrix.run { Math.toDegrees(kotlin.math.atan2(shearY, scaleX).toDouble()).toFloat() })
                }
            }.getText(document)
        }
        assertThat(directions.getValue("s")).isWithin(.1f).of(-Math.toDegrees(kotlin.math.atan2(.02 * 1414, .4 * 1000)).toFloat())
        assertThat(directions.getValue("u")).isWithin(.1f).of(90f)
        assertThat(kotlin.math.abs(directions.getValue("o"))).isWithin(.1f).of(180f)
    }

    @Test
    fun `nothing of it can be seen`() {
        val page = PageText(listOf(line("租房合同 with some text", box(.1f, .2f, .8f, .1f))))
        fun render(file: File) = Loader.loadPDF(file).use { PDFRenderer(it).renderImage(0) }
        val with = render(pdf(page))
        val without = render(pdf(PageText.Empty))
        for (y in 0 until with.height step 3) for (x in 0 until with.width step 3) assertThat(with.getRGB(x, y)).isEqualTo(without.getRGB(x, y))
    }

    @Test
    fun `the blank font is a complete TrueType font`() {
        assertThat(GlyphlessFont.file.size).isLessThan(1_000)
        val font = TTFParser().parse(RandomAccessReadBuffer(GlyphlessFont.file))
        assertThat(font.name).isEqualTo(GlyphlessFont.NAME)
        assertThat(font.unitsPerEm).isEqualTo(1000)
        assertThat(font.numberOfGlyphs).isEqualTo(2)
        assertThat(font.getAdvanceWidth(1)).isEqualTo(GlyphlessFont.WIDTH)
        assertThat(font.horizontalHeader.ascender.toInt()).isEqualTo(GlyphlessFont.ASCENT)
    }

    @Test
    fun `odd lines do no harm`() {
        val page = PageText(
            listOf(
                line("no width", box(.1f, .1f, 0f, .02f)),
                line("no height", box(.1f, .2f, .5f, 0f)),
                TextLine("", box(.1f, .3f, .5f, .02f), listOf(0f)),
                line("a\uD800\u0007b", box(.1f, .4f, .5f, .02f)),
                line("   ", box(.1f, .5f, .5f, .02f)),
            ),
        )
        assertThat(extract(pdf(page)).trim()).isEqualTo("ab")
    }
}
