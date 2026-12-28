package com.capsopasme.scanner.core.pdf

import com.google.common.truth.Truth.assertThat
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.time.ZoneId
import java.time.ZonedDateTime
import javax.imageio.ImageIO
import org.apache.pdfbox.Loader
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.rendering.PDFRenderer
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Every PDF made here is opened again with Apache PDFBox, an independent reader. */
class PdfWriterTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun jpeg(name: String, width: Int, height: Int, color: Color, type: Int = BufferedImage.TYPE_INT_RGB): File {
        val image = BufferedImage(width, height, type)
        image.createGraphics().apply {
            this.color = color
            fillRect(0, 0, width, height)
            dispose()
        }
        return folder.newFile(name).also { ImageIO.write(image, "jpg", it) }
    }

    private fun write(title: String = "Test", block: PdfWriter.() -> Unit): File {
        val file = folder.newFile("out.pdf")
        PdfWriter(file.outputStream().buffered()).use {
            it.block()
            it.finish(title, ZonedDateTime.of(2026, 12, 28, 22, 30, 5, 0, ZoneId.of("Asia/Shanghai")))
        }
        return file
    }

    @Test
    fun `each image becomes one page, in order`() {
        val red = jpeg("red.jpg", 2100, 2970, Color(200, 30, 30))
        val blue = jpeg("blue.jpg", 1600, 900, Color(30, 60, 200))
        val pdf = write { addJpegPage(red); addJpegPage(blue) }

        Loader.loadPDF(pdf).use { document ->
            assertThat(document.numberOfPages).isEqualTo(2)
            val renderer = PDFRenderer(document)
            val first = Color(renderer.renderImage(0).run { getRGB(width / 2, height / 2) })
            val second = Color(renderer.renderImage(1).run { getRGB(width / 2, height / 2) })
            assertThat(first.red).isGreaterThan(180)
            assertThat(first.blue).isLessThan(60)
            assertThat(second.blue).isGreaterThan(180)
            assertThat(second.red).isLessThan(60)
        }
    }

    @Test
    fun `images are embedded without being compressed again`() {
        val source = jpeg("page.jpg", 800, 1100, Color.LIGHT_GRAY)
        Loader.loadPDF(write { addJpegPage(source) }).use { document ->
            val resources = document.getPage(0).resources
            val image = resources.getXObject(COSName.getPDFName("Im0"))
            assertThat(image.cosObject.createRawInputStream().readBytes()).isEqualTo(source.readBytes())
        }
    }

    @Test
    fun `the cross-reference table points at every object`() {
        val pdf = write { addJpegPage(jpeg("a.jpg", 300, 400, Color.WHITE)) }
        val bytes = pdf.readBytes()
        val text = String(bytes, Charsets.ISO_8859_1)
        val table = text.substringAfterLast("startxref\n").substringBefore("\n").toInt()
        val lines = text.substring(table).lines()
        assertThat(lines[0]).isEqualTo("xref")
        val count = lines[1].substringAfter(' ').toInt()
        for (number in 1 until count) {
            val entry = lines[2 + number]
            assertThat(entry.length).isEqualTo(19) // 20 bytes with the line break, as the format demands
            assertThat(text.substring(entry.take(10).toInt())).startsWith("$number 0 obj\n")
        }
    }

    @Test
    fun `a Chinese title is stored correctly`() {
        val pdf = write(title = "合同 第1页 (副本)") { addJpegPage(jpeg("a.jpg", 300, 400, Color.WHITE)) }
        Loader.loadPDF(pdf).use { document ->
            assertThat(document.documentInformation.title).isEqualTo("合同 第1页 (副本)")
            assertThat(document.documentInformation.creationDate.toInstant().toString()).isEqualTo("2026-12-28T14:30:05Z")
        }
    }

    @Test
    fun `grey images use a grey colour space`() {
        val pdf = write { addJpegPage(jpeg("g.jpg", 300, 400, Color.GRAY, BufferedImage.TYPE_BYTE_GRAY)) }
        assertThat(String(pdf.readBytes(), Charsets.ISO_8859_1)).contains("/DeviceGray")
        Loader.loadPDF(pdf).use { assertThat(it.numberOfPages).isEqualTo(1) }
    }

    @Test
    fun `a file that is not a JPEG is refused`() {
        val text = folder.newFile("note.jpg").apply { writeText("hello") }
        assertThrows(IOException::class.java) { JpegHeader.read(text) }
    }

    @Test
    fun `a PDF without pages is refused`() {
        assertThrows(IllegalStateException::class.java) { PdfWriter(folder.newFile().outputStream()).finish("Empty") }
    }

    @Test
    fun `standard sheets are recognised and other shapes kept`() {
        assertThat(PdfPageSize.forImage(2100, 2970)).isEqualTo(PdfPageSize.A4)
        assertThat(PdfPageSize.forImage(1700, 2200)).isEqualTo(PdfPageSize.Letter)
        val landscape = PdfPageSize.forImage(2970, 2100)
        assertThat(landscape.width).isWithin(.01).of(PdfPageSize.A4.height)
        val receipt = PdfPageSize.forImage(500, 2000)
        assertThat(receipt.height / receipt.width).isWithin(.001).of(4.0)
    }
}
