package com.capsopasme.scanner.core.data

import android.app.Application
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.capsopasme.scanner.core.model.Lead
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.PageLook
import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.model.TextLine
import com.capsopasme.scanner.core.model.searchWords
import com.capsopasme.scanner.core.vision.TextRecognizer
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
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
class PageTextsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var database: ScannerDatabase
    private lateinit var files: PageFiles
    private val recognizer = FakeRecognizer()
    private val scope = CoroutineScope(Dispatchers.Default)
    private var isTooWarm = false
    private val texts by lazy { DefaultPageTexts(database.texts(), files, recognizer, { isTooWarm }, Dispatchers.IO) }

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder<ScannerDatabase>(ApplicationProvider.getApplicationContext<Application>())
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        files = PageFiles(File(folder.root, "pages"), File(folder.root, "captures"))
    }

    @After
    fun tearDown() {
        scope.cancel()
        database.close()
    }

    /** Adds a page to a document, which is made with the first one. */
    private suspend fun page(id: String, text: String, documentId: String = id.take(1), createdAt: Long = 0) {
        recognizer.texts["$id/page.jpg"] = text
        val page = PageEntity(id, documentId, 0, Quad.Full.encode(), 210, 297, createdAt)
        val new = DocumentEntity(documentId, "Title", 0, 0).takeIf { database.documents().get(documentId) == null }
        database.documents().append(page, new)
    }

    private fun startReading(): Job = scope.launch { texts.keepReading() }
    private suspend fun awaitAllRead() = withTimeout(5_000) { texts.unreadCount.first { it == 0 } }
    private suspend fun find(query: String) = texts.find(searchWords(query)).first()
    private suspend fun textOf(documentId: String) = texts.ofDocument(documentId).first().mapValues { it.value.text }

    @Test
    fun `all pages are read, the newest first`() = runBlocking<Unit> {
        page("a1", "one", createdAt = 1)
        page("a2", "two", createdAt = 2)
        page("b1", "three", createdAt = 3)
        assertThat(texts.unreadCount.first()).isEqualTo(3)
        startReading()
        awaitAllRead()
        assertThat(recognizer.read).containsExactly("b1/page.jpg", "a2/page.jpg", "a1/page.jpg").inOrder()
        assertThat(textOf("a")).containsExactly("a1", "one", "a2", "two")
        // And pages that come later.
        page("b2", "four")
        withTimeout(5_000) { texts.ofDocument("b").first { it.size == 2 } }
    }

    @Test
    fun `pages are found by all kinds of words`() = runBlocking<Unit> {
        page("a1", "甲方 租房合\n同 第三条")
        page("a2", "Rent: 1200 Euro")
        page("b1", "Résumé of theagreement")
        startReading()
        awaitAllRead()
        assertThat(find("合同").documentsByWord).containsExactly("合同", setOf("a"))
        assertThat(find("AGREEMENT").documentsByWord).containsExactly("agreement", setOf("b"))
        assertThat(find("resume 1200 nothing").documentsByWord)
            .containsExactly("resume", setOf("b"), "1200", setOf("a"), "nothing", emptySet<String>())
        assertThat(find("")).isEqualTo(TextMatches())
        // Neither of these means anything special.
        assertThat(find("% _ ' \" *").documentsByWord.values.toSet()).containsExactly(emptySet<String>())
    }

    @Test
    fun `the excerpt is from the page with the most words`() = runBlocking<Unit> {
        page("a1", "nothing here")
        page("a2", "the rent is due")
        page("a3", "deposit and\nrent")
        page("a4", "rent and deposit again")
        startReading()
        awaitAllRead()
        assertThat(find("rent deposit").excerpts).containsExactly("a", Excerpt("a3", 3, "deposit and rent"))
        // Deleted pages are neither found nor counted.
        database.deletions().deletePage("a1", 1)
        database.deletions().deletePage("a3", 1)
        assertThat(find("rent deposit").excerpts).containsExactly("a", Excerpt("a4", 2, "rent and deposit again"))
        database.deletions().deleteDocuments(listOf("a"), 1)
        assertThat(find("rent").documentsByWord).containsExactly("rent", emptySet<String>())
    }

    @Test
    fun `excerpts show what is around the word`() {
        val long = "word ".repeat(40) + "Target " + "word ".repeat(40)
        val excerpt = DefaultPageTexts.excerpt(long, listOf("target"))
        assertThat(excerpt).startsWith("…word word")
        assertThat(excerpt).contains("Target word")
        assertThat(excerpt).endsWith("…")
        assertThat(excerpt.length).isAtMost(95)
        assertThat(DefaultPageTexts.excerpt("一二三四五".repeat(20) + "合同", listOf("合同"))).endsWith("四五合同")
        assertThat(DefaultPageTexts.excerpt("a\n\nb", listOf("b"))).isEqualTo("a b")
        assertThat(DefaultPageTexts.excerpt("a", listOf("b"))).isEmpty()
    }

    @Test
    fun `a page that was cropped or turned is read again, one with another filter is not`() = runBlocking<Unit> {
        page("a1", "before")
        startReading()
        awaitAllRead()
        val dao = database.documents()
        dao.change(dao.page("a1")!!, PageEdit(Quad.Full, look = PageLook(PageFilter.Grayscale)), 210, 297, 1)
        assertThat(texts.unreadCount.first()).isEqualTo(0)
        assertThat(textOf("a")).containsExactly("a1", "before")

        recognizer.gate = Job()
        recognizer.texts["a1/page-2.jpg"] = "after"
        dao.change(dao.page("a1")!!, PageEdit(Quad.Full, quarterTurns = 1, look = PageLook(PageFilter.Grayscale)), 297, 210, 1)
        // The old text is still good for searching, but its places are wrong now.
        assertThat(textOf("a")).isEmpty()
        assertThat(find("before").documentsByWord).containsExactly("before", setOf("a"))
        recognizer.gate!!.cancel()
        awaitAllRead()
        assertThat(textOf("a")).containsExactly("a1", "after")
        assertThat(recognizer.read).containsExactly("a1/page.jpg", "a1/page-2.jpg").inOrder()
    }

    @Test
    fun `text of a page that is changed while it is being read is not kept`() = runBlocking<Unit> {
        page("a1", "before")
        recognizer.texts["a1/page-1.jpg"] = "after"
        recognizer.gate = Job()
        startReading()
        withTimeout(5_000) { while (recognizer.read.isEmpty()) delay(5) }
        val dao = database.documents()
        dao.change(dao.page("a1")!!, PageEdit(Quad.Full, quarterTurns = 1), 297, 210, 1)
        recognizer.gate!!.cancel()
        awaitAllRead()
        assertThat(textOf("a")).containsExactly("a1", "after")
    }

    @Test
    fun `a page that cannot be read does not stop the others`() = runBlocking<Unit> {
        page("a1", "good", createdAt = 1)
        page("a2", "bad", createdAt = 2)
        recognizer.texts.remove("a2/page.jpg")
        startReading()
        awaitAllRead()
        assertThat(textOf("a")).containsExactly("a1", "good")
        assertThat(recognizer.read).hasSize(2)
    }

    @Test
    fun `reading waits while the camera is open`() = runBlocking<Unit> {
        texts.setCameraOpen(true)
        page("a1", "text")
        startReading()
        delay(100)
        assertThat(recognizer.read).isEmpty()
        // In the middle of a page as well.
        recognizer.gate = Job()
        texts.setCameraOpen(false)
        withTimeout(5_000) { while (recognizer.read.isEmpty()) delay(5) }
        texts.setCameraOpen(true)
        recognizer.gate!!.cancel()
        delay(100)
        assertThat(texts.unreadCount.first()).isEqualTo(1)
        texts.setCameraOpen(false)
        awaitAllRead()
    }

    @Test
    fun `the camera finds everything ready`() = runBlocking<Unit> {
        startReading()
        texts.setCameraOpen(true)
        withTimeout(5_000) { while (!recognizer.isReady) delay(5) }
    }

    @Test
    fun `reading waits while the phone is warm`() = runBlocking<Unit> {
        isTooWarm = true
        page("a1", "text")
        startReading()
        delay(100)
        assertThat(recognizer.read).isEmpty()
    }

    @Test
    fun `what someone is waiting for is read first, even while the phone is warm`() = runBlocking<Unit> {
        isTooWarm = true
        page("a1", "one", createdAt = 1)
        page("a2", "two", createdAt = 2)
        page("b1", "three", createdAt = 3)
        startReading()
        val progress = CopyOnWriteArrayList<Pair<Int, Int>>()
        withTimeout(5_000) { texts.readNow(setOf("a")) { done, total -> progress += done to total } }
        assertThat(textOf("a")).containsExactly("a1", "one", "a2", "two")
        assertThat(progress.first()).isEqualTo(0 to 2)
        assertThat(progress.last()).isEqualTo(2 to 2)
        assertThat(recognizer.read).containsExactly("a2/page.jpg", "a1/page.jpg").inOrder()
        // Nothing left to wait for.
        withTimeout(5_000) { texts.readNow(setOf("a")) }
        delay(50)
        assertThat(texts.unreadCount.first()).isEqualTo(1)
    }

    @Test
    fun `waiting ends when a page cannot be read`() = runBlocking<Unit> {
        page("a1", "good")
        page("a2", "bad")
        recognizer.texts.remove("a2/page.jpg")
        startReading()
        withTimeout(5_000) { texts.readNow(setOf("a")) }
        assertThat(textOf("a")).containsExactly("a1", "good")
    }

    @Test
    fun `texts go with their pages`() = runBlocking<Unit> {
        page("a1", "text")
        startReading()
        awaitAllRead()
        database.deletions().deleteDocuments(listOf("a"), 1)
        database.deletions().remove(emptyList(), listOf("a"))
        assertThat(database.texts().lines(listOf("a1"))).isEmpty()
    }

    @Test
    fun `stored texts come back as they were`() {
        val box = Quad(NormPoint(-.0625f, .25f), NormPoint(1.0625f, .25f), NormPoint(1f, .5f), NormPoint(0f, .5f))
        val page = PageText(
            listOf(
                TextLine("合同 𠮷", box, listOf(0f, .125f, .25f, .5f, .5f, 1f)),
                TextLine("", Quad.Full, listOf(0f), Lead.SameRow),
                TextLine("é", Quad.Full, listOf(0f, 1f), Lead.NewParagraph),
            ),
        )
        val bytes = PageTextCodec.encode(page)
        assertThat(PageTextCodec.decode(bytes)).isEqualTo(page)
        assertThat(PageTextCodec.decode(PageTextCodec.encode(PageText.Empty))).isEqualTo(PageText.Empty)
        assertThrows(IOException::class.java) { PageTextCodec.decode(bytes.copyOf(bytes.size - 1)) }
        assertThrows(IOException::class.java) { PageTextCodec.decode(byteArrayOf(9)) }
    }

    private class FakeRecognizer : TextRecognizer {
        /** By the end of the path. */
        val texts = java.util.concurrent.ConcurrentHashMap<String, String>()
        val read = CopyOnWriteArrayList<String>()

        /** Reading stops in the middle until this is over. */
        var gate: Job? = null

        override suspend fun read(image: File, betweenLines: suspend () -> Unit): PageText {
            val path = "${image.parentFile!!.name}/${image.name}"
            read += path
            betweenLines()
            gate?.join()
            betweenLines()
            val text = texts[path] ?: throw IOException("No such page")
            return PageText(text.split("\n").map { line -> TextLine(line, Quad.Full, List(line.length + 1) { it / line.length.toFloat() }) })
        }

        @Volatile
        var isReady = false

        override suspend fun prepare() {
            isReady = true
        }

        override fun rest() {
            isReady = false
        }
    }
}
