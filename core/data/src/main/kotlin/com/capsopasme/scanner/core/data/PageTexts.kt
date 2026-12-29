package com.capsopasme.scanner.core.data

import android.content.Context
import android.os.PowerManager
import android.util.Log
import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Transaction
import com.capsopasme.scanner.core.model.FoldedText
import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.vision.TextRecognizer
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A part of a page's text that shows why the page was found. */
data class Excerpt(val pageId: String, /** Counted from 1. */ val pageNumber: Int, val text: String)

/** Where the words of a search are in the text of pages. */
data class TextMatches(
    /** For each word, the documents with a page that has it. */
    val documentsByWord: Map<String, Set<String>> = emptyMap(),
    /** For each of these documents, the page with most of the words. */
    val excerpts: Map<String, Excerpt> = emptyMap(),
)

/** What is printed on the pages. It is read in the background, and page by page, so it can take a while. */
interface PageTexts {
    /** How many pages still have to be read. */
    val unreadCount: Flow<Int>

    /**
     * The text on the pages of a document, by the page's id. Pages that have not been read yet, or have been
     * changed since, are not in it.
     */
    fun ofDocument(documentId: String): Flow<Map<String, PageText>>

    /** Looks for all [words], which come from `searchWords`. */
    fun find(words: List<String>): Flow<TextMatches>

    /** Reading waits while the camera is open. The two together would make the picture stutter and the phone warm. */
    fun setCameraOpen(isOpen: Boolean)

    /** Reads the pages of these documents before any others, and returns when all that can be read have been. */
    suspend fun readNow(documentIds: Set<String>, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> })

    /** Reads all pages that have not been read, and new ones as they come. Never returns. Call once when the app starts. */
    suspend fun keepReading()
}

@Entity(
    tableName = "page_texts",
    foreignKeys = [
        ForeignKey(entity = PageEntity::class, parentColumns = ["id"], childColumns = ["page_id"], onDelete = ForeignKey.CASCADE),
    ],
)
internal class PageTextEntity(
    @PrimaryKey @ColumnInfo(name = "page_id") val pageId: String,
    /** The revision of the page that was read. */
    val revision: Int,
    /** See [PageTextCodec]. */
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val lines: ByteArray,
    /** What searches look at. See [FoldedText]. */
    val folded: String,
)

internal data class UnreadPage(val id: String, @ColumnInfo(name = "document_id") val documentId: String, val revision: Int)

internal class PageLines(@ColumnInfo(name = "page_id") val pageId: String, val lines: ByteArray)

internal data class FoundPage(
    @ColumnInfo(name = "document_id") val documentId: String,
    @ColumnInfo(name = "page_id") val pageId: String,
    val number: Int,
)

@Dao
internal interface PageTextDao {
    /** The newest first: those are the ones people look at. */
    @Query(
        """
        SELECT p.id, p.document_id, p.revision FROM pages p
        JOIN documents d ON d.id = p.document_id
        LEFT JOIN page_texts t ON t.page_id = p.id
        WHERE p.deleted_at IS NULL AND d.deleted_at IS NULL AND (t.revision IS NULL OR t.revision != p.revision)
        ORDER BY p.created_at DESC
        """,
    )
    fun unread(): Flow<List<UnreadPage>>

    @Query("SELECT revision FROM pages WHERE id = :pageId")
    suspend fun revision(pageId: String): Int?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(text: PageTextEntity)

    /** Does nothing when the page has been changed or deleted meanwhile. */
    @Transaction
    suspend fun save(text: PageTextEntity) {
        if (revision(text.pageId) == text.revision) insert(text)
    }

    @Query(
        """
        SELECT t.page_id, t.lines FROM page_texts t JOIN pages p ON p.id = t.page_id AND p.revision = t.revision
        WHERE p.document_id = :documentId AND p.deleted_at IS NULL
        """,
    )
    fun ofDocument(documentId: String): Flow<List<PageLines>>

    /**
     * Compares with every page there is. An index would only help with whole words or their beginnings, while
     * two characters in the middle of a Chinese sentence, or a word that was read together with the one
     * before it, have to be found too. See docs/text.md for how long this takes.
     */
    @Query(
        """
        SELECT p.document_id, t.page_id,
            (SELECT COUNT(*) FROM pages o WHERE o.document_id = p.document_id AND o.deleted_at IS NULL
                AND o.position <= p.position) AS number
        FROM page_texts t
        JOIN pages p ON p.id = t.page_id
        JOIN documents d ON d.id = p.document_id
        WHERE instr(t.folded, :word) > 0 AND p.deleted_at IS NULL AND d.deleted_at IS NULL
        ORDER BY p.position
        """,
    )
    fun find(word: String): Flow<List<FoundPage>>

    @Query("SELECT page_id, lines FROM page_texts WHERE page_id IN (:pageIds)")
    suspend fun lines(pageIds: List<String>): List<PageLines>
}

/** Whether the phone is too warm for work that can wait. */
internal fun interface Warmth {
    fun isTooWarm(): Boolean
}

internal class ThermalWarmth @Inject constructor(@ApplicationContext context: Context) : Warmth {
    private val power = context.getSystemService(PowerManager::class.java)

    override fun isTooWarm(): Boolean = power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
}

@Singleton
internal class DefaultPageTexts @Inject constructor(
    private val dao: PageTextDao,
    private val files: PageFiles,
    private val recognizer: TextRecognizer,
    private val warmth: Warmth,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : PageTexts {
    private val isCameraOpen = MutableStateFlow(false)

    /** Pages that could not be read. They are tried again when the app is started next. */
    private val unreadable = MutableStateFlow(emptySet<UnreadPage>())

    private val waiting: Flow<List<UnreadPage>> = combine(dao.unread(), unreadable) { pages, unreadable -> pages - unreadable }

    override val unreadCount: Flow<Int> = waiting.map { it.size }.distinctUntilChanged()

    override fun ofDocument(documentId: String): Flow<Map<String, PageText>> =
        dao.ofDocument(documentId).map { pages -> pages.associate { it.pageId to decode(it) } }.flowOn(io)

    override fun find(words: List<String>): Flow<TextMatches> {
        if (words.isEmpty()) return flowOf(TextMatches())
        return combine(words.map(dao::find)) { it.toList() }.conflate().map { found -> matches(words, found) }.flowOn(io)
    }

    private suspend fun matches(words: List<String>, found: List<List<FoundPage>>): TextMatches {
        val best = found.flatten().groupBy(FoundPage::documentId).mapValues { (_, pages) ->
            val hits = pages.groupingBy(FoundPage::pageId).eachCount()
            // The first of those with the most words.
            pages.sortedBy(FoundPage::number).maxBy { hits.getValue(it.pageId) }
        }
        val lines = best.values.map(FoundPage::pageId).chunked(MAX_VARIABLES).flatMap { dao.lines(it) }.associateBy(PageLines::pageId)
        return TextMatches(
            documentsByWord = words.zip(found).associate { (word, pages) -> word to pages.mapTo(mutableSetOf(), FoundPage::documentId) },
            excerpts = best.mapNotNull { (documentId, page) ->
                val text = lines[page.pageId]?.let(::decode)?.text ?: return@mapNotNull null
                documentId to Excerpt(page.pageId, page.number, excerpt(text, words))
            }.toMap(),
        )
    }

    private fun decode(page: PageLines): PageText = try {
        PageTextCodec.decode(page.lines)
    } catch (e: IOException) {
        Log.w(TAG, "The text of a page is damaged", e)
        PageText.Empty
    }

    override fun setCameraOpen(isOpen: Boolean) {
        isCameraOpen.value = isOpen
    }

    override suspend fun keepReading() = coroutineScope {
        launch {
            isCameraOpen.collectLatest { isOpen ->
                if (!isOpen) return@collectLatest
                // Each new page is checked for which way up it is. Without this, the first one would take
                // longer. The camera itself goes first.
                delay(PREPARE_AFTER_MS)
                recognizer.prepare()
            }
        }
        while (true) read(nextOrRest())
    }

    private suspend fun nextOrRest(): UnreadPage {
        while (true) {
            withTimeoutOrNull(REST_AFTER_MS) { next() }?.let { return it }
            if (isCameraOpen.value) {
                awaitTurn()
            } else {
                recognizer.rest()
                combine(waiting, isCameraOpen) { pages, isOpen -> isOpen || pages.isNotEmpty() }.first { it }
            }
        }
    }

    /** Documents that someone is waiting for. */
    private val urgent = MutableStateFlow(emptySet<String>())

    override suspend fun readNow(documentIds: Set<String>, onProgress: (done: Int, total: Int) -> Unit) {
        val unread = waiting.map { pages -> pages.count { it.documentId in documentIds } }
        val total = unread.first()
        if (total == 0) return
        onProgress(0, total)
        urgent.update { it + documentIds }
        try {
            unread.distinctUntilChanged().onEach { if (it < total) onProgress(total - it, total) }.first { it == 0 }
        } finally {
            urgent.update { it - documentIds }
        }
    }

    private suspend fun next(): UnreadPage = waiting.first(List<UnreadPage>::isNotEmpty).let { pages ->
        val first = urgent.value
        pages.find { it.documentId in first } ?: pages.first()
    }

    private suspend fun read(page: UnreadPage) {
        awaitTurn()
        if (warmth.isTooWarm() && page.documentId !in urgent.value) {
            // Unless someone starts to wait for a document, which may be another one.
            withTimeoutOrNull(COOLING_MS) { urgent.first(Set<String>::isNotEmpty) }
            return
        }
        try {
            val text = recognizer.read(files.image(page.id, page.revision), betweenLines = ::awaitTurn)
            dao.save(PageTextEntity(page.id, page.revision, PageTextCodec.encode(text), FoldedText(text.text).text))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Often the page has been changed or deleted meanwhile, and its file with it. Whatever it was, it
            // must not keep the other pages from being read.
            Log.w(TAG, "A page could not be read", e)
            unreadable.value += page
        }
    }

    private suspend fun awaitTurn() {
        if (isCameraOpen.value) isCameraOpen.first { !it }
    }

    internal companion object {
        private const val TAG = "PageTexts"
        private const val REST_AFTER_MS = 15_000L
        private const val PREPARE_AFTER_MS = 1_500L
        private const val COOLING_MS = 30_000L
        private const val MAX_VARIABLES = 500
        private const val BEFORE = 24
        private const val LENGTH = 90

        /** The surroundings of the first word that is found in [text], in one line. */
        fun excerpt(text: String, words: List<String>): String {
            val folded = FoldedText(text)
            val found = words.flatMap(folded::find).minByOrNull { it.first } ?: return ""
            var start = maxOf(0, found.first - BEFORE)
            // Not in the middle of a word, where words have spaces between them.
            if (start > 0) start = (start until found.first).firstOrNull { text[it - 1].isWhitespace() } ?: start
            if (start > 0 && text[start].isLowSurrogate()) start--
            var end = minOf(text.length, maxOf(start + LENGTH, found.last + 1))
            if (end < text.length && text[end].isLowSurrogate()) end--
            val part = text.substring(start, end).replace(Regex("\\s+"), " ").trim()
            return (if (start > 0) "…" else "") + part + if (end < text.length) "…" else ""
        }
    }
}
