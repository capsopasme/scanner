package com.capsopasme.scanner.core.data

import android.app.Application
import android.graphics.Bitmap
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.vision.PageProcessor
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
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
    private val outline = Quad(NormPoint(.1f, .1f), NormPoint(.9f, .1f), NormPoint(.9f, .9f), NormPoint(.1f, .9f))

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder<ScannerDatabase>(ApplicationProvider.getApplicationContext<Application>())
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        files = PageFiles(File(folder.root, "pages"), File(folder.root, "captures"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        repository = DefaultDocumentRepository(database.documents(), files, processor, clock, scope, Dispatchers.IO)
        exporter = DefaultDocumentExporter(database.documents(), files, File(folder.root, "exports"), clock, Dispatchers.IO)
    }

    @After
    fun tearDown() = database.close()

    private fun photo() = File(folder.root, "capture-${System.nanoTime()}.jpg").apply { writeText("photo") }

    @Test
    fun `the first photo creates a document and later ones extend it`() = runBlocking {
        val id = repository.addPage(photo(), null, null, "Contract")
        clock.advance()
        assertThat(repository.addPage(photo(), null, id, "ignored")).isEqualTo(id)

        val document = checkNotNull(repository.document(id).first())
        assertThat(document.title).isEqualTo("Contract")
        assertThat(document.pages).hasSize(2)
        assertThat(document.pages.map { it.original.readText() }).containsExactly("photo", "photo")
        assertThat(document.pages.all { it.image.exists() }).isTrue()
        assertThat(document.updatedAt).isGreaterThan(document.createdAt)
    }

    @Test
    fun `the list shows the latest document first, with its cover and page count`() = runBlocking {
        repository.documents.test {
            assertThat(awaitItem()).isEmpty()
            val first = repository.addPage(photo(), null, null, "First")
            clock.advance()
            val second = repository.addPage(photo(), null, null, "Second")
            clock.advance()
            repository.addPage(photo(), null, first, "")
            var list = awaitItem()
            while (list.size < 2 || list[0].id != first) list = awaitItem()
            assertThat(list.map { it.id }).containsExactly(first, second).inOrder()
            assertThat(list[0].pageCount).isEqualTo(2)
            assertThat(list[0].cover!!.exists()).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a page keeps the outline it was cropped with`() = runBlocking {
        val id = repository.addPage(photo(), outline, null, "Page")
        assertThat(repository.document(id).first()!!.pages.single().outline).isEqualTo(outline)
    }

    @Test
    fun `a failed scan leaves no document and no files`() {
        processor.failure = IOException("disk full")
        assertThrows(IOException::class.java) { runBlocking { repository.addPage(photo(), null, null, "Bad") } }
        runBlocking { assertThat(repository.documents.first()).isEmpty() }
        assertThat(File(folder.root, "pages").listFiles().orEmpty()).isEmpty()
    }

    @Test
    fun `leaving the camera while a page is processed still saves it`() = runBlocking {
        processor.gate = CompletableDeferred()
        val caller = launch(Dispatchers.Default) { repository.addPage(photo(), null, null, "Kept") }
        processor.started.await()
        caller.cancelAndJoin()
        processor.gate!!.complete(Unit)
        assertThat(repository.documents.first { it.isNotEmpty() }.single().title).isEqualTo("Kept")
    }

    @Test
    fun `deleting a document deletes its pages and files`() = runBlocking {
        val kept = repository.addPage(photo(), null, null, "Kept")
        val gone = repository.addPage(photo(), null, null, "Gone")
        repository.delete(gone)
        assertThat(repository.document(gone).first()).isNull()
        assertThat(repository.documents.first().single().id).isEqualTo(kept)
        assertThat(File(folder.root, "pages").list()).hasLength(1)
        assertThat(database.documents().pageIds()).hasSize(1)
    }

    @Test
    fun `clean-up removes old leftovers but spares saved and recent pages`() = runBlocking {
        repository.addPage(photo(), null, null, "Saved")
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
        val id = repository.addPage(photo(), null, null, "合同 1/2: final?")
        repository.addPage(photo(), null, id, "")
        val pdf = exporter.exportPdf(id)
        assertThat(pdf.name).isEqualTo("合同 1 2 final.pdf")
        val text = String(pdf.readBytes(), Charsets.ISO_8859_1)
        assertThat(text).startsWith("%PDF-1.7")
        assertThat(text).contains("/Type/Pages/Count 2")
    }

    @Test
    fun `file names stay within what file systems allow`() {
        assertThat(DefaultDocumentExporter.fileName("扫".repeat(200)).toByteArray().size).isAtMost(200)
        assertThat(DefaultDocumentExporter.fileName(" ../?? ")).isNotEmpty()
        assertThat(DefaultDocumentExporter.fileName("???")).isEqualTo("Scan")
        assertThat(DefaultDocumentExporter.fileName("扫描 12月28日 16:35")).isEqualTo("扫描 12月28日 16.35")
    }

    private class FakeProcessor : PageProcessor {
        var failure: IOException? = null
        var gate: CompletableDeferred<Unit>? = null
        var writeJpeg = false
        val started = CompletableDeferred<Unit>()

        override suspend fun process(photo: File, output: File, fallback: Quad?): ProcessedPage {
            started.complete(Unit)
            gate?.await()
            failure?.let { throw it }
            if (writeJpeg) {
                val bitmap = Bitmap.createBitmap(210, 297, Bitmap.Config.ARGB_8888)
                output.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            } else {
                output.writeText("page")
            }
            return ProcessedPage(fallback ?: Quad.Full, 210, 297, fallback != null)
        }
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
