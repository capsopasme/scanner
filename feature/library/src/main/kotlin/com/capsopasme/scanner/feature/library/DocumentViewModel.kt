package com.capsopasme.scanner.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.capsopasme.scanner.core.data.Deletion
import com.capsopasme.scanner.core.data.Deletions
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.data.LabelRepository
import com.capsopasme.scanner.core.data.PageTexts
import com.capsopasme.scanner.core.model.Document
import com.capsopasme.scanner.core.model.Folder
import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.model.Tag
import com.capsopasme.scanner.core.model.searchWords
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal data class DocumentUiState(
    val document: Document? = null,
    val folders: List<Folder> = emptyList(),
    val tags: List<Tag> = emptyList(),
    /** The document does not exist any more, and the screen should close. */
    val isGone: Boolean = false,
    /** What was printed on the pages, by their id. Pages that have not been read are missing. */
    val texts: Map<String, PageText> = emptyMap(),
    /** What the document was found by, for as long as it is shown. */
    val query: String? = null,
    val hits: List<Hit> = emptyList(),
)

@HiltViewModel(assistedFactory = DocumentViewModel.Factory::class)
internal class DocumentViewModel @AssistedInject constructor(
    @Assisted key: DocumentKey,
    private val repository: DocumentRepository,
    private val labels: LabelRepository,
    private val deletions: Deletions,
    texts: PageTexts,
) : ViewModel() {
    private val documentId = key.documentId
    private val query = MutableStateFlow(key.query)

    private val content = combine(repository.document(documentId), texts.ofDocument(documentId), query) { document, texts, query ->
        val hits = if (document == null || query == null) emptyList() else findInDocument(document.pages, texts, searchWords(query))
        DocumentUiState(document, isGone = document == null, texts = texts, query = query, hits = hits)
    }.flowOn(Dispatchers.Default)

    val state: StateFlow<DocumentUiState> = combine(content, labels.folders, labels.tags) { content, folders, tags ->
        content.copy(folders = folders.inReadingOrder(), tags = tags.inReadingOrder())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_DELAY_MS), DocumentUiState())

    val undoable: StateFlow<Deletion?> get() = deletions.undoable

    /** Stops showing where the query was found. */
    fun closeSearch() {
        query.value = null
    }

    fun rename(title: String) = act { repository.rename(documentId, title) }

    fun move(folderId: String?) = act { labels.setFolder(setOf(documentId), folderId) }

    fun moveToNew(folderName: String) = act { labels.setFolder(setOf(documentId), labels.createFolder(folderName).id) }

    fun setTag(tagId: String, isSet: Boolean) = act { labels.setTag(setOf(documentId), tagId, isSet) }

    fun setNewTag(tagName: String) = act { labels.setTag(setOf(documentId), labels.createTag(tagName).id, isSet = true) }

    fun reorder(pageIds: List<String>) = act { repository.reorderPages(documentId, pageIds) }

    fun deletePage(pageId: String) = act { deletions.deletePage(pageId) }

    fun delete() = act { deletions.deleteDocuments(setOf(documentId)) }

    fun undo(deletion: Deletion) = act { deletions.undo(deletion) }

    private fun act(action: suspend () -> Unit) {
        viewModelScope.launch { action() }
    }

    @AssistedFactory
    interface Factory {
        fun create(key: DocumentKey): DocumentViewModel
    }
}
