package com.capsopasme.scanner.core.data

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.PageLook
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.vision.PageOutput
import com.capsopasme.scanner.core.vision.PageProcessor
import com.capsopasme.scanner.core.vision.PageSize
import com.capsopasme.scanner.core.vision.ProcessedPage
import com.capsopasme.scanner.core.vision.RenderedPage
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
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
import kotlinx.coroutines.withTimeout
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
    private lateinit var deletions: DefaultDeletions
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
        // Nothing can be undone here, so that what is deleted is gone. DeletionsTest is about undoing.
        deletions = DefaultDeletions(database.deletions(), files, { 0 }, clock, scope, Dispatchers.IO)
        exporter = DefaultDocumentExporter(database.documents(), files, File(folder.root, "exports"), clock, Dispatchers.IO)
    }

    @After
    fun tearDown() = database.close()

    private fun photo(content: String = "photo") =
        File(folder.root, "capture-${System.nanoTime()}.jpg").apply { writeText(content) }

    private suspend fun scan(
        documentId: String? = null, outline: Quad? = null, filter: PageFilter = PageFilter.Original,
    ): SavedPage = repository.startSession(documentId).add(photo(), outline, filter)

    private suspend fun deletePage(pageId: String) {
        deletions.deletePage(pageId)
        withTimeout(5_000) { while (File(folder.root, "pages/$pageId").exists()) delay(5) }
    }

    private suspend fun delete(documentId: String) {
        deletions.deleteDocuments(setOf(documentId))
        withTimeout(5_000) { while (documentId in database.deletions().documentsDeletedBefore(Long.MAX_VALUE)) delay(5) }
    }

    private suspend fun pagesOf(documentId: String) = repository.document(documentId).first()!!.pages

    @Test
    fun `the first photo creates a document and later ones extend it`() = runBlocking {
        val session = repository.startSession(null)
        val id = session.add(photo(), null, PageFilter.Original).documentId
        clock.advance()
        assertThat(session.add(photo(), null, PageFilter.Original).documentId).isEqualTo(id)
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
            async(start = CoroutineStart.UNDISPATCHED) { session.add(photo("$n"), null, PageFilter.Original) }
        }.awaitAll()
        assertThat(saved.map { it.documentId }.toSet()).hasSize(1)
        assertThat(pagesOf(saved[0].documentId).map { it.original.readText() }).isEqualTo((1..8).map { "$it" })
    }

    @Test
    fun `one bad photo does not stop the others`() = runBlocking {
        val session = repository.startSession(null)
        val first = session.import(Uri.parse("content://photos/1"), PageFilter.Magic)
        assertThrows(IOException::class.java) { runBlocking { session.import(Uri.parse("content://photos/broken"), PageFilter.Magic) } }
        session.import(Uri.parse("content://photos/2"), PageFilter.Magic)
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
        assertThat(pagesOf(marked.documentId).single().edit.outline).isEqualTo(outline)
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
        repository.setOutline(page.pageId, outline.copy(topLeft = NormPoint(.2f, .2f)))
        repository.setOutline(page.pageId, outline)
        val changed = repository.page(page.pageId)!!
        assertThat(changed.edit.outline).isEqualTo(outline)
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
    fun `a new page has the filter it was scanned with, and a retaken one keeps it`() = runBlocking {
        val page = scan(filter = PageFilter.Magic)
        assertThat(repository.page(page.pageId)!!.edit.look).isEqualTo(PageLook(PageFilter.Magic))
        repository.setEdit(page.pageId, PageEdit(Quad.Full, look = PageLook(PageFilter.Grayscale, 20, 30)))
        val retaken = repository.replacePage(page.pageId, photo(), null)
        // The fine-tuning was made for the old photo.
        assertThat(repository.page(retaken.pageId)!!.edit.look).isEqualTo(PageLook(PageFilter.Grayscale))
    }

    @Test
    fun `everything about a page is remembered`() = runBlocking {
        val page = scan()
        val edit = PageEdit(outline, quarterTurns = 3, tilt = -2.35f, look = PageLook(PageFilter.NoShadow, -15, 40))
        repository.setEdit(page.pageId, edit)
        assertThat(repository.page(page.pageId)!!.edit).isEqualTo(edit)
        assertThat(processor.rendered).containsExactly(edit to false)
        // Asking for the same again does no work.
        repository.setEdit(page.pageId, edit)
        assertThat(processor.rendered).hasSize(1)
    }

    @Test
    fun `new corners keep the look and the turns, and straighten the page anew`() = runBlocking {
        val page = scan()
        val before = PageEdit(Quad.Full, quarterTurns = 1, tilt = 4f, look = PageLook(PageFilter.Magic, 10))
        repository.setEdit(page.pageId, before)
        processor.findsTilt = -1.5f
        repository.setOutline(page.pageId, outline)
        assertThat(processor.rendered.last()).isEqualTo(before.copy(outline = outline) to true)
        assertThat(repository.page(page.pageId)!!.edit).isEqualTo(before.copy(outline = outline, tilt = -1.5f))
    }

    @Test
    fun `one look for all pages leaves their corners and turns alone`() = runBlocking {
        val session = repository.startSession(null)
        val pages = List(3) { session.add(photo("$it"), null, PageFilter.Original) }
        val turned = PageEdit(outline, quarterTurns = 2, tilt = 1f)
        repository.setEdit(pages[1].pageId, turned)
        val look = PageLook(PageFilter.BlackWhite, brightness = 5)
        val progress = mutableListOf<Pair<Int, Int>>()
        repository.setLook(pages[0].documentId, look) { done, total -> progress += done to total }
        assertThat(pagesOf(pages[0].documentId).map { it.edit })
            .containsExactly(PageEdit(Quad.Full, look = look), turned.copy(look = look), PageEdit(Quad.Full, look = look)).inOrder()
        assertThat(progress).containsExactly(0 to 3, 1 to 3, 2 to 3, 3 to 3).inOrder()
    }

    @Test
    fun `pages deleted while a document gets a new look are skipped`() = runBlocking {
        val session = repository.startSession(null)
        val pages = List(3) { session.add(photo("$it"), null, PageFilter.Original) }
        repository.setLook(pages[0].documentId, PageLook(PageFilter.Magic)) { done, _ ->
            if (done == 0) runBlocking { deletePage(pages[1].pageId) }
        }
        assertThat(pagesOf(pages[0].documentId).map { it.edit.look.filter }).containsExactly(PageFilter.Magic, PageFilter.Magic)

        processor.beforeRender = { deletePage(pages[2].pageId) }
        assertThrows(IOException::class.java) {
            runBlocking { repository.setEdit(pages[2].pageId, PageEdit(outline)) }
        }
        assertThat(File(folder.root, "pages").list()).hasLength(1)
    }

    @Test
    fun `changes made at the same time take turns`() = runBlocking {
        val page = scan()
        processor.beforeRender = { delay(5) }
        (1..6).map { n ->
            async(Dispatchers.Default) { repository.setEdit(page.pageId, PageEdit(outline, look = PageLook(brightness = n))) }
        }.awaitAll()
        val result = repository.page(page.pageId)!!
        // The file belongs to the settings that are stored with it.
        assertThat(result.image.readText()).isEqualTo("rendered ${result.edit.look.brightness}")
        assertThat(result.image.parentFile!!.list()).hasLength(2)
    }

    @Test
    fun `black-and-white pages have a second file, which goes when the filter does`() = runBlocking {
        val page = scan()
        assertThat(repository.page(page.pageId)!!.bilevel).isNull()
        repository.setEdit(page.pageId, PageEdit(Quad.Full, look = PageLook(PageFilter.BlackWhite)))
        val bilevel = repository.page(page.pageId)!!.bilevel!!
        assertThat(bilevel.exists()).isTrue()
        repository.setEdit(page.pageId, PageEdit(Quad.Full, look = PageLook(PageFilter.Magic)))
        assertThat(repository.page(page.pageId)!!.bilevel).isNull()
        assertThat(bilevel.exists()).isFalse()
        assertThat(bilevel.parentFile!!.list()).hasLength(2)
    }

    @Test
    fun `pages take the order they are given`() = runBlocking {
        val session = repository.startSession(null)
        val pages = List(4) { session.add(photo("$it"), null, PageFilter.Original) }
        val document = pages[0].documentId
        clock.advance()
        repository.reorderPages(document, listOf(3, 0, 2, 1).map { pages[it].pageId })
        assertThat(pagesOf(document).map { it.original.readText() }).containsExactly("3", "0", "2", "1").inOrder()
        assertThat(repository.document(document).first()!!.updatedAt).isEqualTo(clock.instant())
        assertThat(repository.documents.first().single().cover!!.parentFile!!.name).isEqualTo(pages[3].pageId)
        // New pages still go to the end.
        session.add(photo("new"), null, PageFilter.Original)
        assertThat(pagesOf(document).last().original.readText()).isEqualTo("new")
    }

    @Test
    fun `a new order leaves pages alone that it does not know`() = runBlocking {
        val session = repository.startSession(null)
        val pages = List(3) { session.add(photo("$it"), null, PageFilter.Original) }
        val seen = pages.map { it.pageId }
        // Arrives after the user has started to drag.
        session.add(photo("late"), null, PageFilter.Original)
        repository.reorderPages(pages[0].documentId, listOf("gone", seen[2], seen[0], seen[1], seen[2]))
        assertThat(pagesOf(pages[0].documentId).map { it.original.readText() }).containsExactly("2", "0", "1", "late").inOrder()
    }

    @Test
    fun `a document is renamed without moving up in the list`() = runBlocking {
        val id = scan().documentId
        val before = repository.document(id).first()!!
        clock.advance()
        repository.rename(id, "  租房合同 ")
        repository.rename(id, "   ")
        val after = repository.document(id).first()!!
        assertThat(after.title).isEqualTo("租房合同")
        assertThat(after.updatedAt).isEqualTo(before.updatedAt)
    }

    @Test
    fun `a retaken page keeps its place`() = runBlocking {
        val session = repository.startSession(null)
        val pages = listOf("1", "2", "3").map { session.add(photo(it), null, PageFilter.Original) }
        val retaken = repository.replacePage(pages[1].pageId, photo("2 again"), null)
        assertThat(retaken.documentId).isEqualTo(pages[0].documentId)
        assertThat(pagesOf(retaken.documentId).map { it.original.readText() }).containsExactly("1", "2 again", "3").inOrder()
        assertThat(File(folder.root, "pages").list()).hasLength(3)
        session.add(photo("4"), null, PageFilter.Original)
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
        val (first, second) = List(2) { session.add(photo(), null, PageFilter.Original) }
        deletePage(first.pageId)
        assertThat(pagesOf(first.documentId).single().id).isEqualTo(second.pageId)
        deletePage(second.pageId)
        assertThat(repository.documents.first()).isEmpty()
        assertThat(File(folder.root, "pages").list()).isEmpty()
    }

    @Test
    fun `a page whose document was deleted meanwhile is reported, not lost silently or crashed on`() = runBlocking {
        val session = repository.startSession(null)
        delete(session.add(photo(), null, PageFilter.Original).documentId)
        assertThrows(IOException::class.java) { runBlocking { session.add(photo(), null, PageFilter.Original) } }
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
        delete(gone)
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
    fun `black-and-white pages are exported with one bit per pixel`() = runBlocking {
        processor.writeJpeg = true
        val id = scan(filter = PageFilter.BlackWhite).documentId
        scan(documentId = id)
        val text = String(exporter.exportPdf(id).readBytes(), Charsets.ISO_8859_1)
        assertThat(Regex("/BitsPerComponent 1/Filter/FlateDecode").findAll(text).count()).isEqualTo(1)
        assertThat(Regex("/Filter/DCTDecode").findAll(text).count()).isEqualTo(1)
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

        var findsTilt = 0f
        var beforeRender: suspend () -> Unit = {}

        /** What was asked for, and whether the page was to be straightened. */
        val rendered = CopyOnWriteArrayList<Pair<PageEdit, Boolean>>()

        override suspend fun process(photo: File, output: PageOutput, fallback: Quad?, look: PageLook): ProcessedPage {
            started.complete(Unit)
            gate?.await()
            delay(delayMs)
            failure?.let { throw it }
            write(output, look, "page")
            val edit = PageEdit(fallback ?: finds ?: Quad.Full, look = look)
            return ProcessedPage(RenderedPage(edit, PageSize(210, 297)), outlineFound = finds != null && fallback == null)
        }

        override suspend fun render(photo: File, output: PageOutput, edit: PageEdit, straighten: Boolean): RenderedPage {
            rendered += edit to straighten
            beforeRender()
            failure?.let { throw it }
            if (!output.image.parentFile!!.exists()) throw IOException("no such folder")
            write(output, edit.look, "rendered ${edit.look.brightness}")
            return RenderedPage(if (straighten) edit.copy(tilt = findsTilt) else edit, PageSize(500, 700))
        }

        private fun write(output: PageOutput, look: PageLook, text: String) {
            if (look.filter == PageFilter.BlackWhite) output.bilevel.writeBytes(Base64.getDecoder().decode(BILEVEL_PNG))
            if (writeJpeg) {
                val bitmap = Bitmap.createBitmap(210, 297, Bitmap.Config.ARGB_8888)
                output.image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            } else {
                output.image.writeText(text)
            }
        }

        override suspend fun findOutline(photo: File): Quad? = finds
    }

    private companion object {
        /** 21 by 30 pixels, one bit each. */
        const val BILEVEL_PNG = "iVBORw0KGgoAAAANSUhEUgAAABUAAAAeAQAAAADrq2j4AAAAD0lEQVR4nGP4z/CDYQAwANLFOvO2bdgRAAAAAElFTkSuQmCC"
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
