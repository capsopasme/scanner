package com.capsopasme.scanner.core.data

import android.database.SQLException
import android.net.Uri
import com.capsopasme.scanner.core.model.Document
import com.capsopasme.scanner.core.model.DocumentSummary
import com.capsopasme.scanner.core.model.Page
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.PageLook
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.vision.PageProcessor
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A page that has just been saved. */
data class SavedPage(
    val documentId: String,
    val pageId: String,
    val image: File,
    /** No page stood out in the photo, so all of it was kept, and the user should have a look. */
    val needsReview: Boolean,
)

interface DocumentRepository {
    val documents: Flow<List<DocumentSummary>>

    /** Emits null when the document does not exist, or once it has been deleted. */
    fun document(id: String): Flow<Document?>

    suspend fun page(pageId: String): Page?

    /** Starts adding pages to a document, or to a new one in [folderId] when [documentId] is null. */
    fun startSession(documentId: String?, folderId: String? = null): ScanSession

    /** A blank [title] changes nothing. */
    suspend fun rename(documentId: String, title: String)

    /** Puts pages in the order of [pageIds]. Pages of the document that are not listed keep their places. */
    suspend fun reorderPages(documentId: String, pageIds: List<String>)

    /**
     * Puts a new photo in the place of a page, with the same filter.
     *
     * @throws IOException if the photo cannot be read, storage is full, or the page is gone.
     */
    suspend fun replacePage(pageId: String, photo: File, liveOutline: Quad?): SavedPage

    /**
     * Crops a page again, along [outline], and straightens it anew. Everything else about it stays.
     *
     * @throws IOException if the photo cannot be read, storage is full, or the page is gone.
     */
    suspend fun setOutline(pageId: String, outline: Quad)

    /**
     * Changes a page's filter, tuning, turns and tilt.
     *
     * @throws IOException if the photo cannot be read, storage is full, or the page is gone.
     */
    suspend fun setEdit(pageId: String, edit: PageEdit)

    /**
     * Gives every page of a document the same look, and reports how many are [done][onProgress].
     *
     * @throws IOException if a photo cannot be read or storage is full. Pages before it keep the new look.
     */
    suspend fun setLook(documentId: String, look: PageLook, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> })

    /** Searches the page's photo once more, and returns null when no page stands out in it. */
    suspend fun findOutline(pageId: String): Quad?

    /** Removes files left behind by a scan that was cut short. Call once when the app starts. */
    suspend fun cleanUp()
}

/**
 * Collects the pages of one document.
 *
 * Photos can be handed over faster than they are processed. They wait on disk, are processed one at a
 * time, and become pages in the order of the calls. Processing finishes even if the caller stops
 * waiting, so leaving the camera right after taking a photo never loses it.
 */
interface ScanSession {
    /**
     * Turns [photo], which is moved into the app's storage, into the next page. [liveOutline] is where
     * the viewfinder showed the page, and is used when the photo itself is less clear.
     *
     * @throws IOException if the photo cannot be read, or storage is full.
     */
    suspend fun add(photo: File, liveOutline: Quad?, filter: PageFilter): SavedPage

    /**
     * Copies a photo from another app and turns it into the next page.
     *
     * @throws IOException if the photo cannot be read, or storage is full.
     */
    suspend fun import(photo: Uri, filter: PageFilter): SavedPage
}

@Singleton
internal class DefaultDocumentRepository @Inject constructor(
    private val dao: DocumentDao,
    private val files: PageFiles,
    private val processor: PageProcessor,
    private val photos: PhotoReader,
    private val titles: DocumentTitles,
    private val clock: Clock,
    @param:ApplicationScope private val scope: CoroutineScope,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : DocumentRepository {
    override val documents: Flow<List<DocumentSummary>> = dao.observeAll().map { rows ->
        rows.map { (document, pageCount, coverPageId, coverRevision, folder, tags) ->
            DocumentSummary(
                id = document.id,
                title = document.title,
                createdAt = Instant.ofEpochMilli(document.createdAt),
                updatedAt = Instant.ofEpochMilli(document.updatedAt),
                pageCount = pageCount,
                cover = coverPageId?.let { files.image(it, coverRevision ?: 0) },
                folder = folder?.toFolder(),
                tags = tags.map(TagEntity::toTag),
            )
        }
    }

    override fun document(id: String): Flow<Document?> = dao.observe(id).map { it?.toDocument(files) }

    override suspend fun page(pageId: String): Page? = dao.page(pageId)?.toPage(files)

    override suspend fun rename(documentId: String, title: String) {
        val name = title.trim()
        if (name.isNotEmpty()) dao.setTitle(documentId, name)
    }

    override suspend fun reorderPages(documentId: String, pageIds: List<String>) = scope.async {
        dao.reorder(documentId, pageIds, clock.millis())
    }.await()

    override fun startSession(documentId: String?, folderId: String?): ScanSession = Session(documentId, folderId)

    private inner class Session(private var documentId: String?, private val folderId: String?) : ScanSession {
        /** Serves callers in the order they arrive, which is what keeps the pages in order. */
        private val turn = Mutex()

        override suspend fun add(photo: File, liveOutline: Quad?, filter: PageFilter) = next(filter) { photo to liveOutline }

        override suspend fun import(photo: Uri, filter: PageFilter) = next(filter) { withContext(io) { photos.read(photo) } to null }

        // Started undispatched, so that the place in the queue is taken before this function suspends.
        private suspend fun next(filter: PageFilter, source: suspend () -> Pair<File, Quad?>): SavedPage =
            scope.async(start = CoroutineStart.UNDISPATCHED) {
                turn.withLock {
                    val (photo, liveOutline) = source()
                    save(photo, liveOutline, filter) { page ->
                        val existing = documentId
                        if (existing != null) {
                            dao.append(page.copy(documentId = existing), newDocument = null)
                            existing
                        } else {
                            val new = DocumentEntity(
                                UUID.randomUUID().toString(), titles.next(), page.createdAt, page.createdAt, folderId,
                            )
                            dao.append(page.copy(documentId = new.id), new)
                            documentId = new.id
                            new.id
                        }
                    }
                }
            }.await()
    }

    override suspend fun replacePage(pageId: String, photo: File, liveOutline: Quad?): SavedPage = scope.async {
        val old = dao.page(pageId)
        if (old == null) {
            withContext(io) { photo.delete() }
            throw IOException("The page no longer exists")
        }
        val saved = save(photo, liveOutline, PageFilter.of(old.filter)) { page ->
            if (!dao.replace(old, page)) throw IOException("The page no longer exists")
            old.documentId
        }
        withContext(io) { files.delete(pageId) }
        saved
    }.await()

    /** Processes a photo, then calls [record] to enter the page in the database under a document. */
    private suspend fun save(
        photo: File, liveOutline: Quad?, filter: PageFilter, record: suspend (PageEntity) -> String,
    ): SavedPage {
        val pageId = UUID.randomUUID().toString()
        try {
            withContext(io) { files.adopt(pageId, photo) }
            val output = files.output(pageId, revision = 0)
            val (page, outlineFound) = processor.process(files.original(pageId), output, liveOutline, PageLook(filter))
            val documentId = record(
                PageEntity(
                    id = pageId,
                    documentId = "",
                    position = 0,
                    outline = page.edit.outline.encode(),
                    width = page.size.width,
                    height = page.size.height,
                    createdAt = clock.millis(),
                    filter = page.edit.look.filter.key,
                    brightness = page.edit.look.brightness,
                    contrast = page.edit.look.contrast,
                    quarterTurns = page.edit.quarterTurns,
                    tilt = page.edit.tilt,
                ),
            )
            return SavedPage(documentId, pageId, output.image, needsReview = !outlineFound && liveOutline == null)
        } catch (e: Throwable) {
            // Whatever went wrong, a page that is not in the database must not keep its files.
            withContext(NonCancellable + io) { files.delete(pageId) }
            // For example, the document was deleted while this page was being processed.
            throw if (e is SQLException) IOException("The page could not be recorded", e) else e
        }
    }

    /**
     * Changes to pages take turns. Otherwise two of them could start from the same revision and write to
     * the same file, for example while a whole document is getting a new look in the background.
     */
    private val changes = Mutex()

    override suspend fun setOutline(pageId: String, outline: Quad) = scope.async {
        if (!change(pageId, straighten = true) { it.copy(outline = outline) }) throw IOException("The page no longer exists")
    }.await()

    override suspend fun setEdit(pageId: String, edit: PageEdit) = scope.async {
        if (!change(pageId, straighten = false) { edit }) throw IOException("The page no longer exists")
    }.await()

    override suspend fun setLook(documentId: String, look: PageLook, onProgress: (done: Int, total: Int) -> Unit) = scope.async {
        val pages = dao.get(documentId)?.pages.orEmpty().filter { it.deletedAt == null }.sortedBy(PageEntity::position)
        pages.forEachIndexed { index, page ->
            onProgress(index, pages.size)
            // A page may have been deleted meanwhile, which is fine.
            change(page.id, straighten = false) { it.copy(look = look) }
        }
        onProgress(pages.size, pages.size)
    }.await()

    /** Writes a page anew if [edit] changes it. Returns false when the page is gone. */
    private suspend fun change(pageId: String, straighten: Boolean, edit: (PageEdit) -> PageEdit): Boolean = changes.withLock {
        val page = dao.page(pageId) ?: return@withLock false
        val before = page.toEdit()
        val wanted = edit(before)
        if (wanted == before) return@withLock true
        val output = files.output(pageId, page.revision + 1)
        val (made, size) = try {
            processor.render(files.original(pageId), output, wanted, straighten)
        } catch (e: IOException) {
            // Deleted in the meantime, files and all.
            if (dao.page(pageId) == null) return@withLock false
            throw e
        }
        if (!dao.change(page, made, size.width, size.height, clock.millis())) return@withLock false
        withContext(io) { files.deleteRevision(pageId, page.revision) }
        true
    }

    override suspend fun findOutline(pageId: String): Quad? = processor.findOutline(files.original(pageId))

    override suspend fun cleanUp() {
        val known = dao.pageIds().toSet()
        withContext(io) { files.sweep(known, clock.instant().minus(ORPHAN_AGE).toEpochMilli()) }
    }

    private companion object {
        val ORPHAN_AGE: Duration = Duration.ofHours(1)
    }
}

internal fun DocumentWithPages.toDocument(files: PageFiles) = Document(
    id = document.id,
    title = document.title,
    createdAt = Instant.ofEpochMilli(document.createdAt),
    updatedAt = Instant.ofEpochMilli(document.updatedAt),
    pages = pages.filter { it.deletedAt == null }.sortedBy(PageEntity::position).map { it.toPage(files) },
    folder = folder?.toFolder(),
    tags = tags.map(TagEntity::toTag),
)

internal fun PageEntity.toPage(files: PageFiles) = Page(
    id = id,
    documentId = documentId,
    original = files.original(id),
    image = files.image(id, revision),
    bilevel = files.bilevel(id, revision).takeIf { filter == PageFilter.BlackWhite.key },
    edit = toEdit(),
    width = width,
    height = height,
)

internal fun PageEntity.toEdit() = PageEdit(
    outline = Quad.decode(outline),
    quarterTurns = quarterTurns,
    tilt = tilt,
    look = PageLook(PageFilter.of(filter), brightness, contrast),
)
