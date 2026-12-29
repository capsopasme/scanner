package com.capsopasme.scanner.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.data.PageTexts
import com.capsopasme.scanner.core.model.Page
import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.model.searchWords
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

internal data class ReaderUiState(
    /** Empty until they have been loaded. */
    val pages: List<Page> = emptyList(),
    /** By the page's id. Pages that have not been read yet are missing. */
    val texts: Map<String, PageText> = emptyMap(),
    /** To be marked on the pages. */
    val words: List<String> = emptyList(),
    /** There is nothing left to show, and the screen should close. */
    val isGone: Boolean = false,
)

@HiltViewModel(assistedFactory = ReaderViewModel.Factory::class)
internal class ReaderViewModel @AssistedInject constructor(
    @Assisted key: ReaderKey,
    repository: DocumentRepository,
    texts: PageTexts,
) : ViewModel() {
    private val words = searchWords(key.query.orEmpty())

    val state: StateFlow<ReaderUiState> = combine(repository.document(key.documentId), texts.ofDocument(key.documentId)) { document, texts ->
        val pages = document?.pages.orEmpty()
        ReaderUiState(pages, texts, words, isGone = pages.isEmpty())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_DELAY_MS), ReaderUiState())

    @AssistedFactory
    interface Factory {
        fun create(key: ReaderKey): ReaderViewModel
    }

    private companion object {
        /** Long enough to survive a rotation without reading everything again. */
        const val STOP_DELAY_MS = 5_000L
    }
}
