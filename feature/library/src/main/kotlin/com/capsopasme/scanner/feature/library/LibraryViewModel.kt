package com.capsopasme.scanner.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.model.DocumentSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

@HiltViewModel
internal class LibraryViewModel @Inject constructor(repository: DocumentRepository) : ViewModel() {
    /** Null until the first read, so that the empty state never flashes up by mistake. */
    val documents: StateFlow<List<DocumentSummary>?> =
        repository.documents.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_DELAY_MS), null)
}

/** Long enough to survive a rotation without reading everything again. */
internal const val STOP_DELAY_MS = 5_000L
