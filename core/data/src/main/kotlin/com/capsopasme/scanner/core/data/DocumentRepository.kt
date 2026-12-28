package com.capsopasme.scanner.core.data

import com.capsopasme.scanner.core.model.Document
import com.capsopasme.scanner.core.model.DocumentSummary
import com.capsopasme.scanner.core.model.Page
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
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

interface DocumentRepository {
    val documents: Flow<List<DocumentSummary>>

    /** Emits null when the document does not exist, or once it has been deleted. */
    fun document(id: String): Flow<Document?>

    /**
     * Turns [photo] into a page at the end of a document, and returns that document's id. The photo
     * is moved into the app's storage. When [documentId] is null, a document called [title] is made.
     *
     * The work finishes even if the caller stops waiting, so leaving the camera screen right after
     * taking a photo never loses it.
     *
     * @throws IOException if the photo cannot be read, or storage is full.
     */
    suspend fun addPage(photo: File, liveOutline: Quad?, documentId: String?, title: String): String

    suspend fun delete(documentId: String)

    /** Removes files left behind by a scan that was cut short. Call once when the app starts. */
    suspend fun cleanUp()
}

@Singleton
internal class DefaultDocumentRepository @Inject constructor(
    private val dao: DocumentDao,
    private val files: PageFiles,
    private val processor: PageProcessor,
    private val clock: Clock,
    @param:ApplicationScope private val scope: CoroutineScope,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : DocumentRepository {
    override val documents: Flow<List<DocumentSummary>> = dao.observeAll().map { rows ->
        rows.map { (document, pageCount, coverPageId) ->
            DocumentSummary(
                id = document.id,
                title = document.title,
                createdAt = Instant.ofEpochMilli(document.createdAt),
                updatedAt = Instant.ofEpochMilli(document.updatedAt),
                pageCount = pageCount,
                cover = coverPageId?.let(files::image),
            )
        }
    }

    override fun document(id: String): Flow<Document?> = dao.observe(id).map { it?.toDocument(files) }

    override suspend fun addPage(photo: File, liveOutline: Quad?, documentId: String?, title: String): String =
        scope.async { save(photo, liveOutline, documentId, title) }.await()

    private suspend fun save(photo: File, liveOutline: Quad?, documentId: String?, title: String): String {
        val pageId = UUID.randomUUID().toString()
        try {
            withContext(io) { files.adopt(pageId, photo) }
            val result = processor.process(files.original(pageId), files.image(pageId), liveOutline)
            val now = clock.millis()
            val newDocument = if (documentId == null) DocumentEntity(UUID.randomUUID().toString(), title, now, now) else null
            val target = documentId ?: checkNotNull(newDocument).id
            dao.append(
                PageEntity(
                    id = pageId,
                    documentId = target,
                    position = 0,
                    outline = result.outline.encode(),
                    width = result.width,
                    height = result.height,
                    createdAt = now,
                ),
                newDocument,
            )
            return target
        } catch (e: Throwable) {
            // Whatever went wrong, a page that is not in the database must not keep its files.
            withContext(io) { files.delete(pageId) }
            throw e
        }
    }

    // The screen closes as soon as the document is gone, and must not take the file clean-up with it.
    override suspend fun delete(documentId: String) = scope.async {
        val pages = dao.get(documentId)?.pages.orEmpty()
        dao.delete(documentId)
        withContext(io) { pages.forEach { files.delete(it.id) } }
    }.await()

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
    pages = pages.sortedBy(PageEntity::position).map { page ->
        Page(page.id, files.original(page.id), files.image(page.id), Quad.decode(page.outline), page.width, page.height)
    },
)
