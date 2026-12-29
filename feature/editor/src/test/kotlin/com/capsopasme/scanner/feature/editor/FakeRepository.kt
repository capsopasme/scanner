package com.capsopasme.scanner.feature.editor

import android.net.Uri
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.data.SavedPage
import com.capsopasme.scanner.core.data.ScanSession
import com.capsopasme.scanner.core.model.Document
import com.capsopasme.scanner.core.model.DocumentSummary
import com.capsopasme.scanner.core.model.Page
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.PageLook
import com.capsopasme.scanner.core.model.Quad
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

/** One document whose first page is being edited. */
internal class FakeRepository(edit: PageEdit, pageCount: Int = 1) : DocumentRepository {
    var failure: IOException? = null
    var cropped: Quad? = null
    val edits = mutableListOf<PageEdit>()
    val looks = mutableListOf<PageLook>()
    private val pages = List(pageCount) {
        Page("p$it", "d", File("photo.jpg"), File("page.jpg"), bilevel = null, edit, 210, 297)
    }

    override suspend fun page(pageId: String): Page? = pages.find { it.id == pageId }
    override fun document(id: String): Flow<Document?> = flowOf(Document("d", "Contract", Instant.EPOCH, Instant.EPOCH, pages))
    override suspend fun findOutline(pageId: String): Quad? = Quad.Full

    override suspend fun setOutline(pageId: String, outline: Quad) {
        failure?.let { throw it }
        cropped = outline
    }

    override suspend fun setEdit(pageId: String, edit: PageEdit) {
        failure?.let { throw it }
        edits += edit
    }

    override suspend fun setLook(documentId: String, look: PageLook, onProgress: (Int, Int) -> Unit) {
        failure?.let { throw it }
        looks += look
        onProgress(pages.size, pages.size)
    }

    override val documents: Flow<List<DocumentSummary>> = emptyFlow()
    override fun startSession(documentId: String?, folderId: String?): ScanSession = object : ScanSession {
        override suspend fun add(photo: File, liveOutline: Quad?, filter: PageFilter): SavedPage = throw IOException()
        override suspend fun import(photo: Uri, filter: PageFilter): SavedPage = throw IOException()
    }

    override suspend fun replacePage(pageId: String, photo: File, liveOutline: Quad?): SavedPage = throw IOException()
    override suspend fun rename(documentId: String, title: String) = Unit
    override suspend fun reorderPages(documentId: String, pageIds: List<String>) = Unit
    override suspend fun cleanUp() = Unit
}
