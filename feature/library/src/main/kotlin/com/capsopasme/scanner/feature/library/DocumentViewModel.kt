package com.capsopasme.scanner.feature.library

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.capsopasme.scanner.core.data.Deletion
import com.capsopasme.scanner.core.data.Deletions
import com.capsopasme.scanner.core.data.DocumentExporter
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.data.LabelRepository
import com.capsopasme.scanner.core.model.Document
import com.capsopasme.scanner.core.model.Folder
import com.capsopasme.scanner.core.model.Tag
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class DocumentUiState(
    val document: Document? = null,
    val folders: List<Folder> = emptyList(),
    val tags: List<Tag> = emptyList(),
    /** The document does not exist any more, and the screen should close. */
    val isGone: Boolean = false,
    val export: ExportState = ExportState.Idle,
)

internal sealed interface ExportState {
    data object Idle : ExportState
    data object Running : ExportState
    data class Ready(val file: File) : ExportState
    data object Failed : ExportState
}

@HiltViewModel(assistedFactory = DocumentViewModel.Factory::class)
internal class DocumentViewModel @AssistedInject constructor(
    @Assisted private val documentId: String,
    private val repository: DocumentRepository,
    private val labels: LabelRepository,
    private val deletions: Deletions,
    private val exporter: DocumentExporter,
) : ViewModel() {
    private val export = MutableStateFlow<ExportState>(ExportState.Idle)

    val state: StateFlow<DocumentUiState> = combine(
        repository.document(documentId), labels.folders, labels.tags, export,
    ) { document, folders, tags, export ->
        DocumentUiState(document, folders.inReadingOrder(), tags.inReadingOrder(), isGone = document == null, export)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_DELAY_MS), DocumentUiState())

    fun exportPdf() {
        if (export.value == ExportState.Running) return
        export.value = ExportState.Running
        viewModelScope.launch {
            export.value = try {
                ExportState.Ready(exporter.exportPdf(documentId))
            } catch (e: IOException) {
                Log.w(TAG, "The PDF was not made", e)
                ExportState.Failed
            }
        }
    }

    /** Called once the share sheet is open or the error has been read. */
    fun onExportHandled() = export.update { ExportState.Idle }

    val undoable: StateFlow<Deletion?> get() = deletions.undoable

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
        fun create(documentId: String): DocumentViewModel
    }

    private companion object {
        const val TAG = "DocumentViewModel"
    }
}
