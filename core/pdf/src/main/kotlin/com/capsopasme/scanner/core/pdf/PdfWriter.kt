package com.capsopasme.scanner.core.pdf

import com.capsopasme.scanner.core.model.PageText
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.DeflaterOutputStream
import kotlin.math.min

/**
 * Writes a PDF one page at a time, straight to [output].
 *
 * Images are copied in as they are, so nothing is decoded or compressed twice and memory use does not
 * grow with the number of pages. Text that comes with a page is put over its image invisibly, so that it can be
 * searched and copied. Call [finish] once, after the last page.
 */
class PdfWriter(output: OutputStream) : Closeable {
    private val out = CountingStream(output)

    /** Byte offset of each object; object numbers start at 1. */
    private val offsets = mutableListOf<Long>()
    private val pages = mutableListOf<Int>()
    private var finished = false

    private val catalog = reserve()
    private val pageTree = reserve()

    /** Only if there is text. Written at the end, once it is known which characters it needs. */
    private var font: Int? = null
    private val characters = CharacterNumbers()
    private val textLayer = TextLayer(FONT, characters, ::num)

    init {
        // The second line holds bytes above 127, which tells file-transfer tools the file is binary.
        out.write("%PDF-1.7\n%".toByteArray(Charsets.US_ASCII))
        out.write(byteArrayOf(0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))
    }

    /** Adds [jpeg] as a page of the given [size], as large as fits and centred. */
    fun addJpegPage(jpeg: File, size: PdfPageSize? = null, text: PageText = PageText.Empty) {
        check(!finished) { "The PDF is already finished" }
        val header = JpegHeader.read(jpeg)
        val colorSpace = when (header.components) {
            1 -> "/DeviceGray"
            3 -> "/DeviceRGB"
            else -> throw IllegalArgumentException("Unsupported JPEG with ${header.components} colour components")
        }
        addPage(
            header.width, header.height, size, text,
            "/ColorSpace$colorSpace/BitsPerComponent ${header.bitsPerComponent}/Filter/DCTDecode", jpeg.length(),
        ) { target -> jpeg.inputStream().use { it.copyTo(target) } }
    }

    /**
     * Adds [png], which must have one bit per pixel, as a page. Compared with a JPEG, black-and-white text
     * is sharper this way and takes a fraction of the space.
     *
     * @throws IOException if [png] is anything else.
     */
    fun addBilevelPage(png: File, size: PdfPageSize? = null, text: PageText = PageText.Empty) {
        check(!finished) { "The PDF is already finished" }
        val image = BilevelPng.read(png)
        addPage(
            image.width, image.height, size, text,
            "/ColorSpace/DeviceGray/BitsPerComponent 1/Filter/FlateDecode" +
                "/DecodeParms<</Predictor 15/Colors 1/BitsPerComponent 1/Columns ${image.width}>>",
            image.dataLength, image::copyDataTo,
        )
    }

    private fun addPage(
        pixelWidth: Int, pixelHeight: Int, size: PdfPageSize?, text: PageText, format: String, length: Long, copy: (OutputStream) -> Unit,
    ) {
        val page = size ?: PdfPageSize.forImage(pixelWidth, pixelHeight)
        val image = reserve()
        begin(image)
        text("<</Type/XObject/Subtype/Image/Width $pixelWidth/Height $pixelHeight$format/Length $length>>\nstream\n")
        copy(out)
        text("\nendstream\nendobj\n")

        val scale = min(page.width / pixelWidth, page.height / pixelHeight)
        val width = pixelWidth * scale
        val height = pixelHeight * scale
        val place = Placement((page.width - width) / 2, (page.height - height) / 2, width, height)
        val drawing = "q ${num(width)} 0 0 ${num(height)} ${num(place.left)} ${num(place.bottom)} cm /Im0 Do Q"
        val invisible = textLayer.instructions(text, place)
        val contents = reserve()
        begin(contents)
        if (invisible.isEmpty()) {
            text("<</Length ${drawing.length}>>\nstream\n$drawing\nendstream\nendobj\n")
        } else {
            compressed("$drawing\n$invisible".toByteArray(Charsets.US_ASCII))
        }

        val pageObject = reserve()
        begin(pageObject)
        text(
            "<</Type/Page/Parent $pageTree 0 R/MediaBox[0 0 ${num(page.width)} ${num(page.height)}]" +
                "/Resources<</XObject<</Im0 $image 0 R>>" + (if (invisible.isEmpty()) "" else "/Font<</$FONT ${font ?: reserve().also { font = it }} 0 R>>") +
                ">>/Contents $contents 0 R>>\nendobj\n",
        )
        pages += pageObject
    }

    fun finish(title: String, createdAt: ZonedDateTime = ZonedDateTime.now()) {
        check(!finished) { "The PDF is already finished" }
        check(pages.isNotEmpty()) { "A PDF needs at least one page" }
        finished = true

        begin(catalog)
        text("<</Type/Catalog/Pages $pageTree 0 R/ViewerPreferences<</DisplayDocTitle true>>>>\nendobj\n")
        begin(pageTree)
        text("<</Type/Pages/Count ${pages.size}/Kids[${pages.joinToString(" ") { "$it 0 R" }}]>>\nendobj\n")
        val info = reserve()
        begin(info)
        text("<</Title ${unicode(title)}/Producer(Scanner)/CreationDate(${pdfDate(createdAt)})>>\nendobj\n")

        font?.let(::writeFont)

        val table = out.count
        text("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { text(String.format(Locale.ROOT, "%010d 00000 n \n", it)) }
        text("trailer\n<</Size ${offsets.size + 1}/Root $catalog 0 R/Info $info 0 R>>\nstartxref\n$table\n%%EOF\n")
        out.flush()
    }

    override fun close() = out.close()

    /** Text without a visible font: the characters have numbers, a width, and a meaning, but no shape. */
    private fun writeFont(font: Int) {
        val descendant = reserve()
        val descriptor = reserve()
        val fontFile = reserve()
        val shapes = reserve()
        val meanings = reserve()
        val name = GlyphlessFont.NAME
        begin(font)
        text(
            "<</Type/Font/Subtype/Type0/BaseFont/$name/Encoding/Identity-H/DescendantFonts[$descendant 0 R]" +
                "/ToUnicode $meanings 0 R>>\nendobj\n",
        )
        begin(descendant)
        text(
            "<</Type/Font/Subtype/CIDFontType2/BaseFont/$name/CIDSystemInfo<</Registry(Adobe)/Ordering(Identity)/Supplement 0>>" +
                "/FontDescriptor $descriptor 0 R/DW ${GlyphlessFont.WIDTH}/CIDToGIDMap $shapes 0 R>>\nendobj\n",
        )
        begin(descriptor)
        text(
            "<</Type/FontDescriptor/FontName/$name/Flags 5/ItalicAngle 0/StemV 80/CapHeight ${GlyphlessFont.ASCENT}" +
                "/Ascent ${GlyphlessFont.ASCENT}/Descent ${GlyphlessFont.DESCENT}" +
                "/FontBBox[0 ${GlyphlessFont.DESCENT} ${GlyphlessFont.WIDTH} ${GlyphlessFont.ASCENT}]/FontFile2 $fontFile 0 R>>\nendobj\n",
        )
        begin(fontFile)
        compressed(GlyphlessFont.file, "/Length1 ${GlyphlessFont.file.size}")
        begin(shapes)
        // Every character looks like glyph 1, which is blank.
        compressed(ByteArray(2 * characters.count) { (it % 2).toByte() })
        begin(meanings)
        compressed(characters.toUnicodeMap().toByteArray(Charsets.US_ASCII))
    }

    /** The rest of an object that is a compressed stream. */
    private fun compressed(content: ByteArray, entries: String = "") {
        val bytes = ByteArrayOutputStream().also { target -> DeflaterOutputStream(target).use { it.write(content) } }
        text("<</Filter/FlateDecode$entries/Length ${bytes.size()}>>\nstream\n")
        bytes.writeTo(out)
        text("\nendstream\nendobj\n")
    }

    private fun reserve(): Int {
        offsets += 0L
        return offsets.size
    }

    private fun begin(number: Int) {
        offsets[number - 1] = out.count
        text("$number 0 obj\n")
    }

    private fun text(value: String) = out.write(value.toByteArray(Charsets.US_ASCII))

    /** PDF numbers never use exponents or a decimal comma. */
    private fun num(value: Double): String = String.format(Locale.ROOT, "%.3f", value).trimEnd('0').trimEnd('.')

    /** UTF-16 with a byte order mark: the one encoding every PDF version accepts for any script. */
    private fun unicode(value: String): String = buildString {
        append("<FEFF")
        value.toByteArray(Charsets.UTF_16BE).forEach { append(String.format(Locale.ROOT, "%02X", it)) }
        append('>')
    }

    private fun pdfDate(time: ZonedDateTime): String =
        time.withZoneSameInstant(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("'D:'yyyyMMddHHmmss'Z'", Locale.ROOT))

    private companion object {
        const val FONT = "F0"
    }

    private class CountingStream(private val target: OutputStream) : OutputStream() {
        var count = 0L
            private set

        override fun write(b: Int) {
            target.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            target.write(b, off, len)
            count += len
        }

        override fun flush() = target.flush()
        override fun close() = target.close()
    }
}
