package com.capsopasme.scanner.feature.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.data.ImportResult
import com.capsopasme.scanner.core.data.ScanPreferences
import com.capsopasme.scanner.core.data.importAll
import com.capsopasme.scanner.core.model.DocumentSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal sealed interface ImportState {
    data object Idle : ImportState
    data class Running(val done: Int, val total: Int) : ImportState
    data class Finished(val result: ImportResult) : ImportState
}

@HiltViewModel
internal class LibraryViewModel @Inject constructor(
    private val repository: DocumentRepository,
    private val preferences: ScanPreferences,
) : ViewModel() {
    /** Null until the first read, so that the empty state never flashes up by mistake. */
    val documents: StateFlow<List<DocumentSummary>?> =
        repository.documents.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_DELAY_MS), null)

    private val _import = MutableStateFlow<ImportState>(ImportState.Idle)
    val import: StateFlow<ImportState> = _import.asStateFlow()

    /** Makes one document of the photos, in the order they were picked. */
    fun import(photos: List<Uri>) {
        if (photos.isEmpty() || _import.value is ImportState.Running) return
        _import.value = ImportState.Running(0, photos.size)
        viewModelScope.launch {
            // The same filter as for pages from the camera.
            val filter = preferences.options.first().filter
            val result = repository.startSession(null).importAll(photos, filter) { done ->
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
