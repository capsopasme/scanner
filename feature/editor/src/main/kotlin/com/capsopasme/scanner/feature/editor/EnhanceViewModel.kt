package com.capsopasme.scanner.feature.editor

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.PageLook
import com.capsopasme.scanner.core.vision.PagePreview
import com.capsopasme.scanner.core.vision.PagePreviews
import com.capsopasme.scanner.core.vision.PreviewImage
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class EnhanceUiState(
    /** The settings as the user has them now. Null until loaded. */
    val edit: PageEdit? = null,
    /** The page with the current look, not yet turned. */
    val preview: PreviewImage? = null,
    /** The page as it was photographed, to compare with. */
    val original: PreviewImage? = null,
    /** A small picture of the page for each filter. */
    val samples: Map<PageFilter, PreviewImage> = emptyMap(),
    /** Pages in the document. */
    val pageCount: Int = 1,
    val allPages: Boolean = false,
    val work: Work = Work.Loading,
    val problem: Problem? = null,
    /** The page is changed, or gone, and the screen should close. */
    val isDone: Boolean = false,
) {
    val isReady: Boolean get() = edit != null && preview != null && work == Work.None

    sealed interface Work {
        data object None : Work
        data object Loading : Work
        data object Straightening : Work

        /** [total] is 0 when only this page is changed. */
        data class Saving(val done: Int = 0, val total: Int = 0) : Work
    }

    enum class Problem { NotLoaded, NoLines, NotSaved }
}

@HiltViewModel(assistedFactory = EnhanceViewModel.Factory::class)
internal class EnhanceViewModel @AssistedInject constructor(
    @Assisted private val pageId: String,
    private val repository: DocumentRepository,
    private val previews: PagePreviews,
) : ViewModel() {
    private val _state = MutableStateFlow(EnhanceUiState())
    val state: StateFlow<EnhanceUiState> = _state.asStateFlow()

    private var documentId: String? = null
    private var preview: PagePreview? = null

    /** The tuning of filters tried before, so that going back to one brings it back. */
    private val tuned = mutableMapOf<PageFilter, PageLook>()

    init {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val page = repository.page(pageId)
        if (page == null) {
            _state.update { it.copy(isDone = true) }
            return
        }
        documentId = page.documentId
        val pageCount = repository.document(page.documentId).first()?.pages?.size ?: 1
        _state.update { it.copy(edit = page.edit, pageCount = pageCount) }
        val preview = try {
            previews.open(page.original, page.edit.outline)
        } catch (e: IOException) {
            Log.w(TAG, "The page cannot be shown", e)
            _state.update { it.copy(work = EnhanceUiState.Work.None, problem = EnhanceUiState.Problem.NotLoaded) }
            return
        }
        this.preview = preview
        viewModelScope.launch {
            // While one preview is made, only the latest change waits, so sliders never fall behind.
            state.mapNotNull { it.edit?.look }.distinctUntilChanged().collect { look ->
                val image = preview.render(look)
                _state.update {
                    it.copy(preview = image, work = if (it.work == EnhanceUiState.Work.Loading) EnhanceUiState.Work.None else it.work)
                }
            }
        }
        val original = preview.render(PageLook())
        _state.update { it.copy(original = original) }
        for (filter in PageFilter.entries) {
            val sample = preview.render(PageLook(filter), SAMPLE_SIZE)
            _state.update { it.copy(samples = it.samples + (filter to sample)) }
        }
    }

    fun setFilter(filter: PageFilter) = edit { current ->
        tuned[current.look.filter] = current.look
        current.copy(look = tuned[filter] ?: PageLook(filter))
    }

    fun setBrightness(value: Int) = edit { it.copy(look = it.look.copy(brightness = value.coerceIn(PageLook.Range))) }

    fun setContrast(value: Int) = edit { it.copy(look = it.look.copy(contrast = value.coerceIn(PageLook.Range))) }

    fun resetTuning() = edit { it.copy(look = PageLook(it.look.filter)) }

    fun turn(clockwise: Boolean) = edit { it.copy(quarterTurns = Math.floorMod(it.quarterTurns + if (clockwise) 1 else -1, 4)) }

    fun setTilt(degrees: Float) = edit { it.copy(tilt = degrees.coerceIn(-PageEdit.MAX_TILT, PageEdit.MAX_TILT)) }

    fun setAllPages(all: Boolean) = _state.update { it.copy(allPages = all) }

    fun dismissProblem() = _state.update { it.copy(problem = null) }

    private fun edit(change: (PageEdit) -> PageEdit) {
        val state = _state.value
        if (state.edit == null || !state.isReady) return
        _state.update { it.copy(edit = change(state.edit), problem = null) }
    }

    fun straighten() {
        val preview = preview ?: return
        if (!_state.value.isReady) return
        _state.update { it.copy(work = EnhanceUiState.Work.Straightening, problem = null) }
        viewModelScope.launch {
            val tilt = preview.findTilt()
            _state.update {
                if (tilt == null) {
                    it.copy(work = EnhanceUiState.Work.None, problem = EnhanceUiState.Problem.NoLines)
                } else {
                    it.copy(work = EnhanceUiState.Work.None, edit = it.edit?.copy(tilt = tilt.coerceIn(-PageEdit.MAX_TILT, PageEdit.MAX_TILT)))
                }
            }
        }
    }

    /** Turns apply to this page only. Its look can go to all pages. */
    fun apply() {
        val (state, document) = _state.value to documentId
        if (state.edit == null || document == null || !state.isReady) return
        _state.update { it.copy(work = EnhanceUiState.Work.Saving(), problem = null) }
        viewModelScope.launch {
            try {
                repository.setEdit(pageId, state.edit)
                if (state.allPages && state.pageCount > 1) {
                    repository.setLook(document, state.edit.look) { done, total ->
                        _state.update { it.copy(work = EnhanceUiState.Work.Saving(done, total)) }
                    }
                }
                _state.update { it.copy(isDone = true) }
            } catch (e: IOException) {
                Log.w(TAG, "The page was not changed", e)
                _state.update { it.copy(work = EnhanceUiState.Work.None, problem = EnhanceUiState.Problem.NotSaved) }
            }
        }
    }

    @AssistedFactory
    interface Factory {
        fun create(pageId: String): EnhanceViewModel
    }

    private companion object {
        const val TAG = "EnhanceViewModel"

        /** Pixels; enough for a thumbnail on any phone. */
        const val SAMPLE_SIZE = 320
    }
}
