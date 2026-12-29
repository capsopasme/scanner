package com.capsopasme.scanner.core.data

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.vision.PageProcessor
import com.capsopasme.scanner.core.vision.PageSize
import com.capsopasme.scanner.core.vision.ProcessedPage
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
class DocumentRepositoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var database: ScannerDatabase
    private lateinit var files: PageFiles
    private lateinit var repository: DefaultDocumentRepository
    private lateinit var exporter: DefaultDocumentExporter
    private val clock = TestClock()
    private val processor = FakeProcessor()
    private val photos = PhotoReader { uri ->
        if (uri.path == "/broken") throw IOException("unreadable")
        photo("imported ${uri.lastPathSegment}")
    }
    private var titles = 0
    private val outline = Quad(NormPoint(.1f, .1f), NormPoint(.9f, .1f), NormPoint(.9f, .9f), NormPoint(.1f, .9f))

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder<ScannerDatabase>(ApplicationProvider.getApplicationContext<Application>())
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        files = PageFiles(File(folder.root, "pages"), File(folder.root, "captures"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        repository = DefaultDocumentRepository(
            database.documents(), files, processor, photos, { "Scan ${++titles}" }, clock, scope, Dispatchers.IO,
        )
        exporter = DefaultDocumentExporter(database.documents(), files, File(folder.root, "exports"), clock, Dispatchers.IO)
    }

    @After
    fun tearDown() = database.close()

    private fun photo(content: String = "photo") =
        File(folder.root, "capture-${System.nanoTime()}.jpg").apply { writeText(content) }

    private suspend fun scan(documentId: String? = null, outline: Quad? = null): SavedPage =
        repository.startSession(documentId).add(photo(), outline)

    private suspend fun pagesOf(documentId: String) = repository.document(documentId).first()!!.pages

    @Test
    fun `the first photo creates a document and later ones extend it`() = runBlocking {
        val session = repository.startSession(null)
        val id = session.add(photo(), null).documentId
        clock.advance()
        assertThat(session.add(photo(), null).documentId).isEqualTo(id)
        assertThat(scan(documentId = id).documentId).isEqualTo(id)

        val document = checkNotNull(repository.document(id).first())
        assertThat(document.title).isEqualTo("Scan 1")
        assertThat(document.pages.map { it.original.readText() }).containsExactly("photo", "photo", "photo")
        assertThat(document.pages.all { it.image.exists() && it.documentId == id }).isTrue()
        assertThat(document.updatedAt).isGreaterThan(document.createdAt)
    }

    @Test
    fun `photos taken faster than they are processed become pages in order`() = runBlocking {
        val session = repository.startSession(null)
        processor.delayMs = 15
        val saved = (1..8).map { n ->
            async(start = CoroutineStart.UNDISPATCHED) { session.add(photo("$n"), null) }
        }.awaitAll()
        assertThat(saved.map { it.documentId }.toSet()).hasSize(1)
        assertThat(pagesOf(saved[0].documentId).map { it.original.readText() }).isEqualTo((1..8).map { "$it" })
    }

    @Test
    fun `one bad photo does not stop the others`() = runBlocking {
        val session = repository.startSession(null)
        val first = session.import(Uri.parse("content://photos/1"))
        assertThrows(IOException::class.java) { runBlocking { session.import(Uri.parse("content://photos/broken")) } }
        session.import(Uri.parse("content://photos/2"))
        assertThat(pagesOf(first.documentId).map { it.original.readText() }).containsExactly("imported 1", "imported 2").inOrder()
    }

    @Test
    fun `the list shows the latest document first, with its cover and page count`() = runBlocking {
        repository.documents.test {
            assertThat(awaitItem()).isEmpty()
            val first = scan().documentId
            clock.advance()
            val second = scan().documentId
            clock.advance()
            scan(documentId = first)
            var list = awaitItem()
            while (list.size < 2 || list[0].id != first) list = awaitItem()
            assertThat(list.map { it.id }).containsExactly(first, second).inOrder()
            assertThat(list[0].pageCount).isEqualTo(2)
            assertThat(list[0].cover!!.exists()).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a page keeps its outline, and only a page found nowhere needs review`() = runBlocking {
        val marked = scan(outline = outline)
        assertThat(pagesOf(marked.documentId).single().outline).isEqualTo(outline)
        assertThat(marked.needsReview).isFalse()
        processor.finds = null
        assertThat(scan().needsReview).isTrue()
        assertThat(scan(outline = outline).needsReview).isFalse()
    }

    @Test
    fun `cropping again changes the page and replaces its image file`() = runBlocking {
        val page = scan()
        clock.advance()
        repository.setOutline(page.pageId, outline)
        repository.setOutline(page.pageId, outline)
        val changed = repository.page(page.pageId)!!
        assertThat(changed.outline).isEqualTo(outline)
        assertThat(changed.width).isEqualTo(500)
        assertThat(changed.image).isNotEqualTo(page.image)
        assertThat(changed.image.parentFile!!.list()).asList().containsExactly("original.jpg", changed.image.name)
        assertThat(repository.documents.first().single().cover).isEqualTo(changed.image)
        assertThat(repository.document(page.documentId).first()!!.updatedAt).isEqualTo(clock.instant())
    }

    @Test
    fun `a failed crop leaves the page as it was`() = runBlocking {
        val page = scan()
        processor.failure = IOException("disk full")
        assertThrows(IOException::class.java) { runBlocking { repository.setOutline(page.pageId, outline) } }
        assertThat(repository.page(page.pageId)!!.image).isEqualTo(page.image)
        assertThat(page.image.exists()).isTrue()
    }

    @Test
    fun `a retaken page keeps its place`() = runBlocking {
        val session = repository.startSession(null)
        val pages = listOf("1", "2", "3").map { session.add(photo(it), null) }
        val retaken = repository.replacePage(pages[1].pageId, photo("2 again"), null)
        assertThat(retaken.documentId).isEqualTo(pages[0].documentId)
        assertThat(pagesOf(retaken.documentId).map { it.original.readText() }).containsExactly("1", "2 again", "3").inOrder()
        assertThat(File(folder.root, "pages").list()).hasLength(3)
        session.add(photo("4"), null)
        assertThat(pagesOf(retaken.documentId).last().original.readText()).isEqualTo("4")
    }

    @Test
    fun `a failed retake keeps the old page`() = runBlocking {
        val page = scan()
        processor.failure = IOException("blurred")
        assertThrows(IOException::class.java) { runBlocking { repository.replacePage(page.pageId, photo(), null) } }
        assertThat(repository.page(page.pageId)).isNotNull()
        assertThat(page.image.exists()).isTrue()
        assertThat(File(folder.root, "pages").list()).hasLength(1)
    }

    @Test
    fun `deleting the last page deletes the document`() = runBlocking {
        val session = repository.startSession(null)
        val (first, second) = List(2) { session.add(photo(), null) }
        repository.deletePage(first.pageId)
        assertThat(pagesOf(first.documentId).single().id).isEqualTo(second.pageId)
        repository.deletePage(second.pageId)
        assertThat(repository.documents.first()).isEmpty()
        assertThat(File(folder.root, "pages").list()).isEmpty()
    }

    @Test
    fun `a page whose document was deleted meanwhile is reported, not lost silently or crashed on`() = runBlocking {
        val session = repository.startSession(null)
        repository.delete(session.add(photo(), null).documentId)
        assertThrows(IOException::class.java) { runBlocking { session.add(photo(), null) } }
        assertThat(File(folder.root, "pages").list()).isEmpty()
    }

    @Test
    fun `a failed scan leaves no document and no files`() {
        processor.failure = IOException("disk full")
        assertThrows(IOException::class.java) { runBlocking { scan() } }
        runBlocking { assertThat(repository.documents.first()).isEmpty() }
        assertThat(File(folder.root, "pages").listFiles().orEmpty()).isEmpty()
    }

    @Test
    fun `leaving the camera while a page is processed still saves it`() = runBlocking {
        processor.gate = CompletableDeferred()
        val caller = launch(Dispatchers.Default) { scan() }
        processor.started.await()
        caller.cancelAndJoin()
        processor.gate!!.complete(Unit)
        assertThat(repository.documents.first { it.isNotEmpty() }.single().title).isEqualTo("Scan 1")
    }

    @Test
    fun `deleting a document deletes its pages and files`() = runBlocking {
        val kept = scan().documentId
        val gone = scan().documentId
        repository.delete(gone)
        assertThat(repository.document(gone).first()).isNull()
        assertThat(repository.documents.first().single().id).isEqualTo(kept)
        assertThat(File(folder.root, "pages").list()).hasLength(1)
        assertThat(database.documents().pageIds()).hasSize(1)
    }

    @Test
    fun `clean-up removes old leftovers but spares saved and recent pages`() = runBlocking {
        scan()
        val old = File(folder.root, "pages/old").apply { mkdirs() }
        val recent = File(folder.root, "pages/recent").apply { mkdirs() }
        old.setLastModified(clock.millis() - 2 * 3_600_000)
        recent.setLastModified(clock.millis() - 1_000)
        val lostPhoto = File(folder.root, "captures/lost.jpg").apply { parentFile!!.mkdirs(); writeText("photo") }
        lostPhoto.setLastModified(clock.millis() - 2 * 3_600_000)
        repository.cleanUp()
        assertThat(lostPhoto.exists()).isFalse()
        assertThat(old.exists()).isFalse()
        assertThat(recent.exists()).isTrue()
        assertThat(File(folder.root, "pages").list()).hasLength(2)
    }

    @Test
    fun `a document is exported as one PDF named after it`() = runBlocking {
        processor.writeJpeg = true
        val id = scan().documentId
        scan(documentId = id)
        val pdf = exporter.exportPdf(id)
        assertThat(pdf.name).isEqualTo("Scan 1.pdf")
        val text = String(pdf.readBytes(), Charsets.ISO_8859_1)
        assertThat(text).startsWith("%PDF-1.7")
        assertThat(text).contains("/Type/Pages/Count 2")
    }

    @Test
    fun `file names stay within what file systems allow`() {
        assertThat(DefaultDocumentExporter.fileName("扫".repeat(200)).toByteArray().size).isAtMost(200)
        assertThat(DefaultDocumentExporter.fileName(" ../?? ")).isNotEmpty()
        assertThat(DefaultDocumentExporter.fileName("???")).isEqualTo("Scan")
        assertThat(DefaultDocumentExporter.fileName("合同 1/2: final?")).isEqualTo("合同 1 2 final")
        assertThat(DefaultDocumentExporter.fileName("扫描 12月28日 16:35")).isEqualTo("扫描 12月28日 16.35")
    }

    private class FakeProcessor : PageProcessor {
        var failure: IOException? = null
        var gate: CompletableDeferred<Unit>? = null
        var writeJpeg = false
        var delayMs = 0L
        var finds: Quad? = Quad.Full
        val started = CompletableDeferred<Unit>()

        override suspend fun process(photo: File, output: File, fallback: Quad?): ProcessedPage {
            started.complete(Unit)
            gate?.await()
            delay(delayMs)
            failure?.let { throw it }
            if (writeJpeg) {
                val bitmap = Bitmap.createBitmap(210, 297, Bitmap.Config.ARGB_8888)
                output.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            } else {
                output.writeText("page")
            }
            return ProcessedPage(fallback ?: finds ?: Quad.Full, 210, 297, outlineFound = finds != null && fallback == null)
        }

        override suspend fun crop(photo: File, output: File, outline: Quad): PageSize {
            failure?.let { throw it }
            output.writeText("cropped")
            return PageSize(500, 700)
        }

        override suspend fun findOutline(photo: File): Quad? = finds
    }

    private class TestClock : Clock() {
        private var now = Instant.parse("2026-12-28T12:00:00Z")
        fun advance() {
            now = now.plusSeconds(60)
        }

        override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
    }
}
