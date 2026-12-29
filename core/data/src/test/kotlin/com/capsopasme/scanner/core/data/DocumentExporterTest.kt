package com.capsopasme.scanner.core.data

import android.app.Application
import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.model.TextLine
import com.capsopasme.scanner.core.vision.PageCopies
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class DocumentExporterTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var database: ScannerDatabase
    private lateinit var files: PageFiles
    private lateinit var exporter: DefaultDocumentExporter
    private val copies = FakeCopies()
    private val texts = FakeTexts()
    private val exports by lazy { File(folder.root, "exports") }
    private val clock = Clock.fixed(Instant.now(), ZoneOffset.UTC)

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder<ScannerDatabase>(ApplicationProvider.getApplicationContext<Application>())
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        files = PageFiles(File(folder.root, "pages"), File(folder.root, "captures"))
        exporter = DefaultDocumentExporter(database.documents(), files, copies, texts, exports, clock, Dispatchers.IO)
    }

    @After
    fun tearDown() = database.close()

    private suspend fun document(id: String, title: String) = database.documents().insert(DocumentEntity(id, title, 0, 0))

    private suspend fun page(id: String, documentId: String, width: Int = 210, height: Int = 297, isBilevel: Boolean = false) {
        val filter = if (isBilevel) PageFilter.BlackWhite else PageFilter.Original
        database.documents().append(PageEntity(id, documentId, 0, Quad.Full.encode(), width, height, 0, filter = filter.key), null)
        files.image(id, 0).apply { parentFile!!.mkdirs() }.outputStream().use {
            createBitmap(width, height).compress(Bitmap.CompressFormat.JPEG, 90, it)
        }
        if (isBilevel) files.bilevel(id, 0).writeBytes(Base64.getDecoder().decode(BILEVEL_PNG))
    }

    private fun File.content() = String(readBytes(), Charsets.ISO_8859_1)
    private fun String.count(part: String) = split(part).size - 1

    @Test
    fun `each document becomes one PDF named after it`() = runBlocking<Unit> {
        document("a", "Contract")
        page("a1", "a")
        page("a2", "a")
        document("b", "Contract")
        page("b1", "b")
        val pdfs = exporter.export(listOf("a", "b"), ExportOptions())
        assertThat(pdfs.map(File::getName)).containsExactly("Contract.pdf", "Contract (2).pdf").inOrder()
        assertThat(pdfs[0].content()).startsWith("%PDF-1.7")
        assertThat(pdfs[0].content()).contains("/Type/Pages/Count 2")
        assertThat(pdfs[1].content()).contains("/Type/Pages/Count 1")
        // Nothing but the results is left in the folder.
        assertThat(pdfs[0].parentFile!!.list()).hasLength(2)
    }

    @Test
    fun `pages lie on the chosen paper, turned the way they are`() = runBlocking<Unit> {
        document("a", "Mixed")
        page("a1", "a")
        page("a2", "a", width = 297, height = 210)
        val pdf = exporter.export(listOf("a"), ExportOptions(paper = PaperSize.Letter)).single().content()
        assertThat(pdf).contains("/MediaBox[0 0 612 792]")
        assertThat(pdf).contains("/MediaBox[0 0 792 612]")
    }

    @Test
    fun `only what is wanted smaller is made smaller`() = runBlocking<Unit> {
        document("a", "Pages")
        page("a1", "a")
        page("a2", "a", isBilevel = true)
        val high = exporter.export(listOf("a"), ExportOptions()).single()
        assertThat(copies.made).isEmpty()
        assertThat(high.content().count("/BitsPerComponent 1/Filter/FlateDecode")).isEqualTo(1)
        val small = exporter.export(listOf("a"), ExportOptions(quality = ExportQuality.Small)).single()
        // The black-and-white page stays as sharp as it was.
        assertThat(copies.made).containsExactly("a1 jpeg 1640 60")
        assertThat(small.content().count("/BitsPerComponent 1/Filter/FlateDecode")).isEqualTo(1)
        // A copy that is larger than the page is of no use to anyone.
        copies.size = 1_000_000
        val useless = exporter.export(listOf("a"), ExportOptions(quality = ExportQuality.Medium)).single()
        assertThat(useless.length()).isEqualTo(high.length())
    }

    @Test
    fun `text is read before it is written, and only if it is wanted`() = runBlocking<Unit> {
        document("a", "Text")
        page("a1", "a")
        texts.pages = mapOf("a1" to PageText(listOf(line("合同"))))
        val progress = CopyOnWriteArrayList<ExportProgress>()
        val with = exporter.export(listOf("a"), ExportOptions(), progress::add).single()
        assertThat(texts.wanted).containsExactly(setOf("a"))
        assertThat(with.content()).contains("/Subtype/CIDFontType2")
        assertThat(progress).containsExactly(
            ExportProgress(ExportProgress.Step.ReadingText, 0, 1),
            ExportProgress(ExportProgress.Step.WritingPages, 0, 1),
        ).inOrder()
        val without = exporter.export(listOf("a"), ExportOptions(withText = false)).single()
        assertThat(texts.wanted).hasSize(1)
        assertThat(without.content()).doesNotContain("/Font")
        exporter.export(listOf("a"), ExportOptions(format = ExportFormat.Jpeg))
        assertThat(texts.wanted).hasSize(1)
    }

    @Test
    fun `pages become pictures with numbers that sort well`() = runBlocking<Unit> {
        document("a", "Notes 1/2")
        repeat(3) { page("a$it", "a") }
        document("b", "Card")
        page("b1", "b", isBilevel = true)
        val jpegs = exporter.export(listOf("a", "b"), ExportOptions(format = ExportFormat.Jpeg))
        assertThat(jpegs.map(File::getName)).containsExactly("Notes 1 2 01.jpg", "Notes 1 2 02.jpg", "Notes 1 2 03.jpg", "Card.jpg").inOrder()
        assertThat(jpegs[0].readBytes()).isEqualTo(files.image("a0", 0).readBytes())
        assertThat(copies.made).isEmpty()
        val pngs = exporter.export(listOf("b", "a"), ExportOptions(format = ExportFormat.Png, quality = ExportQuality.Medium))
        assertThat(pngs.map(File::getName)).containsExactly("Card.png", "Notes 1 2 01.png", "Notes 1 2 02.png", "Notes 1 2 03.png").inOrder()
        assertThat(pngs[0].readBytes()).isEqualTo(files.bilevel("b1", 0).readBytes())
        assertThat(copies.made).containsExactly("a0 png 2340", "a1 png 2340", "a2 png 2340").inOrder()
    }

    @Test
    fun `the size is close to what comes out`() = runBlocking<Unit> {
        document("a", "Pages")
        repeat(5) { page("a$it", "a") }
        page("a5", "a", isBilevel = true)
        for (options in listOf(
            ExportOptions(), ExportOptions(quality = ExportQuality.Small), ExportOptions(ExportFormat.Jpeg),
            ExportOptions(ExportFormat.Png), ExportOptions(ExportFormat.Jpeg, quality = ExportQuality.Medium),
        )) {
            val estimate = exporter.estimateSize(listOf("a"), options)
            // The structure of a PDF, which is not counted, matters here only because the pages are so small.
            val actual = exporter.export(listOf("a"), options).sumOf(File::length) - if (options.format == ExportFormat.Pdf) 3_000 else 0
            assertThat(estimate.toDouble()).isWithin(1_500.0).of(actual.toDouble())
        }
        assertThat(exports.listFiles()!!.filter(File::isFile)).isEmpty()
    }

    @Test
    fun `files stay for a day, for the app they were given to`() = runBlocking<Unit> {
        document("a", "Pages")
        page("a1", "a")
        val first = exporter.export(listOf("a"), ExportOptions()).single()
        exporter.export(listOf("a"), ExportOptions())
        assertThat(first.exists()).isTrue()
        first.parentFile!!.setLastModified(clock.millis() - Duration.ofHours(25).toMillis())
        exporter.export(listOf("a"), ExportOptions())
        assertThat(first.exists()).isFalse()
    }

    @Test
    fun `failing or being cancelled leaves nothing behind`() = runBlocking<Unit> {
        document("a", "Pages")
        page("a1", "a")
        page("a2", "a")
        files.image("a2", 0).delete()
        assertThrows(IOException::class.java) { runBlocking { exporter.export(listOf("a"), ExportOptions()) } }
        assertThat(exports.list()).isEmpty()
        assertThrows(IOException::class.java) { runBlocking { exporter.export(listOf("gone"), ExportOptions()) } }
        copies.started = CompletableDeferred()
        val export = async { exporter.export(listOf("a"), ExportOptions(quality = ExportQuality.Small)) }
        copies.started!!.await()
        export.cancelAndJoin()
        assertThat(exports.list()).isEmpty()
    }

    @Test
    fun `file names stay within what file systems allow`() {
        assertThat(DefaultDocumentExporter.fileName("扫".repeat(200)).toByteArray().size).isAtMost(200)
        assertThat(DefaultDocumentExporter.fileName(" ../?? ")).isNotEmpty()
        assertThat(DefaultDocumentExporter.fileName("???")).isEqualTo("Scan")
        assertThat(DefaultDocumentExporter.fileName("合同 1/2: final?")).isEqualTo("合同 1 2 final")
        assertThat(DefaultDocumentExporter.fileName("扫描 12月28日 16:35")).isEqualTo("扫描 12月28日 16.35")
        // Never half a character.
        assertThat(DefaultDocumentExporter.fileName("a" + "😀".repeat(60)).last().isLowSurrogate()).isTrue()
    }

    private fun line(text: String) =
        TextLine(
            text, Quad(NormPoint(.1f, .1f), NormPoint(.5f, .1f), NormPoint(.5f, .15f), NormPoint(.1f, .15f)),
            stops = List(text.length + 1) { it / text.length.toFloat() },
        )

    private class FakeCopies : PageCopies {
        val made = CopyOnWriteArrayList<String>()
        var size = 100
        var started: CompletableDeferred<Unit>? = null

        override suspend fun jpeg(page: File, target: File, longSide: Int, quality: Int) =
            copy(page, target, "jpeg $longSide $quality")

        override suspend fun png(page: File, target: File, longSide: Int) = copy(page, target, "png $longSide")

        private suspend fun copy(page: File, target: File, how: String) {
            made += "${page.parentFile!!.name} $how"
            started?.let {
                it.complete(Unit)
                awaitCancellation()
            }
            // A JPEG may be followed by anything.
            target.writeBytes(tiny + ByteArray(size))
        }

        private val tiny = ByteArrayOutputStream().also { createBitmap(2, 3).compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    private class FakeTexts : PageTexts {
        var pages = emptyMap<String, PageText>()
        val wanted = CopyOnWriteArrayList<Set<String>>()
        override val unreadCount: Flow<Int> = flowOf(0)
        override fun ofDocument(documentId: String): Flow<Map<String, PageText>> = flowOf(pages)
        override fun find(words: List<String>): Flow<TextMatches> = flowOf(TextMatches())
        override fun setCameraOpen(isOpen: Boolean) = Unit
        override suspend fun keepReading() = Unit
        override suspend fun readNow(documentIds: Set<String>, onProgress: (done: Int, total: Int) -> Unit) {
            wanted += documentIds
            onProgress(0, 1)
        }
    }

    private companion object {
        /** 21 by 30 pixels, one bit each. */
        const val BILEVEL_PNG = "iVBORw0KGgoAAAANSUhEUgAAABUAAAAeAQAAAADrq2j4AAAAD0lEQVR4nGP4z/CDYQAwANLFOvO2bdgRAAAAAElFTkSuQmCC"
    }
}
