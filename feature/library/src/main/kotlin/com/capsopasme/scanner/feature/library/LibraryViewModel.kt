package com.capsopasme.scanner.feature.library

import android.net.Uri
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.capsopasme.scanner.core.data.Deletion
import com.capsopasme.scanner.core.data.Deletions
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.data.ImportResult
import com.capsopasme.scanner.core.data.Excerpt
import com.capsopasme.scanner.core.data.LabelRepository
import com.capsopasme.scanner.core.data.PageTexts
import com.capsopasme.scanner.core.data.ScanPreferences
import com.capsopasme.scanner.core.data.TextMatches
import com.capsopasme.scanner.core.data.importAll
import com.capsopasme.scanner.core.model.DocumentSummary
import com.capsopasme.scanner.core.model.Folder
import com.capsopasme.scanner.core.model.Tag
import com.capsopasme.scanner.core.model.searchWords
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class LibraryUiState(
    /** The documents to show. Null until the first read, so that the empty state never flashes up by mistake. */
    val documents: List<DocumentSummary>? = null,
    /** All documents, shown or not. */
    val totalCount: Int = 0,
    val folders: List<Folder> = emptyList(),
    val tags: List<Tag> = emptyList(),
    val filter: DocumentFilter = DocumentFilter(),
    /** Not empty while documents are being selected. */
    val selection: List<DocumentSummary> = emptyList(),
    /**
     * The documents whose tags are being changed, or null. They stay the same until that is done, even if
     * the change means that they are not shown any more.
     */
    val tagging: List<DocumentSummary>? = null,
    /** Where the query was found in the text of pages, by the document's id. */
    val excerpts: Map<String, Excerpt> = emptyMap(),
    /** Pages that a search cannot look into yet. */
    val unreadCount: Int = 0,
)

internal sealed interface ImportState {
    data object Idle : ImportState
    data class Running(val done: Int, val total: Int) : ImportState
    data class Finished(val result: ImportResult) : ImportState
}

@HiltViewModel
internal class LibraryViewModel @Inject constructor(
    private val repository: DocumentRepository,
    private val labels: LabelRepository,
    private val deletions: Deletions,
    private val texts: PageTexts,
    private val preferences: ScanPreferences,
) : ViewModel() {
    private data class Choice(
        val folderId: String? = null,
        val tagIds: Set<String> = emptySet(),
        val selectedIds: Set<String> = emptySet(),
        val taggingIds: Set<String> = emptySet(),
    )

    /** What is typed into the search field. The field changes it directly, or typing Chinese would break. */
    val query = TextFieldState()
    private val choice = MutableStateFlow(Choice())

    private data class Search(val query: String, val matches: TextMatches, val unreadCount: Int)

    /** Changes only once the matches are there, so that nothing is said to be missing before it was looked for. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val search = snapshotFlow { query.text.toString() }.distinctUntilChanged().flatMapLatest { query ->
        combine(texts.find(searchWords(query)), texts.unreadCount) { matches, unreadCount -> Search(query, matches, unreadCount) }
    }

    val state: StateFlow<LibraryUiState> = combine(
        repository.documents, labels.folders, labels.tags, choice, search,
    ) { documents, folders, tags, choice, (query, matches, unreadCount) ->
        val filter = DocumentFilter(
            query,
            // Labels may have been deleted since they were chosen.
            choice.folderId?.takeIf { id -> folders.any { it.id == id } },
            choice.tagIds.filterTo(mutableSetOf()) { id -> tags.any { it.id == id } },
        )
        val shown = documents.matching(filter, matches)
        LibraryUiState(
            shown, documents.size, folders.inReadingOrder(), tags.inReadingOrder(), filter,
            // Only what can be seen is selected. Nothing out of sight may be deleted by mistake.
            shown.filter { it.id in choice.selectedIds },
            documents.filter { it.id in choice.taggingIds }.ifEmpty { null },
            matches.excerpts, unreadCount,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_DELAY_MS), LibraryUiState())

    val undoable: StateFlow<Deletion?> get() = deletions.undoable

    private val _import = MutableStateFlow<ImportState>(ImportState.Idle)
    val import: StateFlow<ImportState> = _import.asStateFlow()

    /** Shows only this folder, or all documents again when it was chosen already. */
    fun toggleFolder(folderId: String) = choice.update { it.copy(folderId = folderId.takeIf { id -> id != it.folderId }) }

    fun toggleTag(tagId: String) = choice.update { it.copy(tagIds = it.tagIds.toggled(tagId)) }

    fun clearFilter() {
        query.clearText()
        choice.update { it.copy(folderId = null, tagIds = emptySet()) }
    }

    fun toggleSelected(documentId: String) = choice.update { it.copy(selectedIds = it.selectedIds.toggled(documentId)) }

    fun selectAll() = choice.update { it.copy(selectedIds = state.value.documents.orEmpty().map(DocumentSummary::id).toSet()) }

    fun clearSelection() = choice.update { it.copy(selectedIds = emptySet()) }

    private fun Set<String>.toggled(id: String) = if (id in this) this - id else this + id

    /** Ends the selection and runs [action] on what was selected. */
    private fun withSelection(action: suspend (Set<String>) -> Unit) {
        val ids = state.value.selection.map(DocumentSummary::id).toSet()
        if (ids.isEmpty()) return
        clearSelection()
        viewModelScope.launch { action(ids) }
    }

    fun deleteSelected() = withSelection { deletions.deleteDocuments(it) }

    fun renameSelected(title: String) = withSelection { ids -> ids.singleOrNull()?.let { repository.rename(it, title) } }

    fun moveSelected(folderId: String?) = withSelection { labels.setFolder(it, folderId) }

    fun moveSelectedToNew(folderName: String) = withSelection { labels.setFolder(it, labels.createFolder(folderName).id) }

    fun startTagging() {
        val ids = state.value.selection.map(DocumentSummary::id).toSet()
        choice.update { it.copy(taggingIds = ids) }
    }

    fun stopTagging() = choice.update { it.copy(taggingIds = emptySet()) }

    fun setTag(tagId: String, isSet: Boolean) {
        val ids = choice.value.taggingIds
        viewModelScope.launch { labels.setTag(ids, tagId, isSet) }
    }

    fun setNewTag(tagName: String) {
        val ids = choice.value.taggingIds
        viewModelScope.launch { labels.setTag(ids, labels.createTag(tagName).id, isSet = true) }
    }

    fun undo(deletion: Deletion) {
        viewModelScope.launch { deletions.undo(deletion) }
    }

    /** Makes one document of the photos, in the order they were picked, in the folder that is shown. */
    fun import(photos: List<Uri>) {
        if (photos.isEmpty() || _import.value is ImportState.Running) return
        _import.value = ImportState.Running(0, photos.size)
        val folderId = state.value.filter.folderId
        viewModelScope.launch {
            // The same filter as for pages from the camera.
            val filter = preferences.options.first().filter
            val result = repository.startSession(null, folderId).importAll(photos, filter) { done ->
                _import.value = ImportState.Running(done, photos.size)
            }
            _import.value = ImportState.Finished(result)
        }
    }

    /** Called once the new document is open or the message has been read. */
    fun onImportHandled() {
        _import.value = ImportState.Idle
    }
}

/** Long enough to survive a rotation without reading everything again. */
internal const val STOP_DELAY_MS = 5_000L
