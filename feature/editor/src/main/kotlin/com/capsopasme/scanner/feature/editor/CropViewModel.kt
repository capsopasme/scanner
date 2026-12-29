package com.capsopasme.scanner.feature.editor

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.model.Quad
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class CropUiState(
    /** The photo as it was taken. Null until loaded. */
    val photo: File? = null,
    val outline: Quad = Quad.Full,
    val work: Work = Work.None,
    val problem: Problem? = null,
    /** The page is cropped, or gone, and the screen should close. */
    val isDone: Boolean = false,
) {
    enum class Work { None, Searching, Cropping }
    enum class Problem { NothingFound, NotSaved }
}

@HiltViewModel(assistedFactory = CropViewModel.Factory::class)
internal class CropViewModel @AssistedInject constructor(
    @Assisted private val pageId: String,
    private val repository: DocumentRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(CropUiState())
    val state: StateFlow<CropUiState> = _state.asStateFlow()

    private var saved: Quad? = null

    init {
        viewModelScope.launch {
            val page = repository.page(pageId)
            saved = page?.edit?.outline
            _state.update {
                if (page == null) it.copy(isDone = true) else it.copy(photo = page.original, outline = page.edit.outline)
            }
        }
    }

    /** Ignores outlines that would leave nothing of the page, so the last usable one stays. */
    fun setOutline(outline: Quad) {
        if (!outline.isCroppable) return
        _state.update { if (it.work == CropUiState.Work.None) it.copy(outline = outline, problem = null) else it }
    }

    fun search() = work(CropUiState.Work.Searching) {
        val found = repository.findOutline(pageId)
        _state.update {
            if (found == null) it.copy(problem = CropUiState.Problem.NothingFound) else it.copy(outline = found)
        }
    }

    fun apply() {
        val outline = _state.value.outline
        if (outline == saved) {
            _state.update { it.copy(isDone = true) }
        } else {
            work(CropUiState.Work.Cropping) {
                repository.setOutline(pageId, outline)
                _state.update { it.copy(isDone = true) }
            }
        }
    }

    fun dismissProblem() = _state.update { it.copy(problem = null) }

    private fun work(kind: CropUiState.Work, block: suspend () -> Unit) {
        if (_state.value.work != CropUiState.Work.None) return
        _state.update { it.copy(work = kind, problem = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: IOException) {
                Log.w(TAG, "$kind failed", e)
                _state.update { it.copy(problem = CropUiState.Problem.NotSaved) }
            } finally {
                _state.update { it.copy(work = CropUiState.Work.None) }
            }
        }
    }

    @AssistedFactory
    interface Factory {
        fun create(pageId: String): CropViewModel
    }

    private companion object {
        const val TAG = "CropViewModel"
    }
}
