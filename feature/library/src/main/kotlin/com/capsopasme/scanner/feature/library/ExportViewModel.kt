package com.capsopasme.scanner.feature.library

import android.net.Uri
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.capsopasme.scanner.core.data.DocumentExporter
import com.capsopasme.scanner.core.data.ExportFormat
import com.capsopasme.scanner.core.data.ExportOptions
import com.capsopasme.scanner.core.data.ExportPreferences
import com.capsopasme.scanner.core.data.ExportProgress
import com.capsopasme.scanner.core.data.ExportStorage
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

internal data class ExportUiState(
    /** Null until they have been read. */
    val options: ExportOptions? = null,
    /** About how large the files will be, or null while that is being worked out. */
    val size: Long? = null,
    /** Not null while files are being made. */
    val progress: ExportProgress? = null,
    val outcome: ExportOutcome? = null,
)

/** What the screen has to do next. */
internal sealed interface ExportOutcome {
    data class Share(val files: List<File>, val format: ExportFormat) : ExportOutcome

    /** Ask the user where these go, and pass the answer to [ExportViewModel.saveTo]. */
    data class PickPlace(val files: List<File>) : ExportOutcome
    data class Saved(val toGallery: Boolean) : ExportOutcome
    data object Failed : ExportOutcome
}

@HiltViewModel
internal class ExportViewModel @Inject constructor(
    private val exporter: DocumentExporter,
    private val storage: ExportStorage,
    private val preferences: ExportPreferences,
    private val saved: SavedStateHandle,
) : ViewModel() {
    private val documentIds = MutableStateFlow(emptyList<String>())
    private val progress = MutableStateFlow<ExportProgress?>(null)
    private val outcome = MutableStateFlow<ExportOutcome?>(null)
    private var job: Job? = null
    private var changing: Job? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    private val size: Flow<Long?> = combine(documentIds, preferences.options, ::Pair).transformLatest { (ids, options) ->
        emit(null)
        if (ids.isEmpty()) return@transformLatest
        try {
            emit(exporter.estimateSize(ids, options))
        } catch (e: IOException) {
            // It is nice to know, but not needed.
            Log.w(TAG, "The size cannot be estimated", e)
        }
    }

    val state: StateFlow<ExportUiState> = combine(preferences.options, size, progress, outcome, ::ExportUiState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_DELAY_MS), ExportUiState())

    /** Which documents this is about. */
    fun start(documentIds: List<String>) {
        this.documentIds.value = documentIds
    }

    fun change(change: (ExportOptions) -> ExportOptions) {
        changing = viewModelScope.launch { preferences.update(change) }
    }

    fun share() = run {
        val options = currentOptions()
        ExportOutcome.Share(export(options), options.format)
    }

    fun save() = run {
        val options = currentOptions()
        val files = export(options)
        if (options.format == ExportFormat.Pdf) {
            // Android may well close the app while the user is looking for a place.
            saved[WAITING] = ArrayList(files.map(File::getPath))
            ExportOutcome.PickPlace(files)
        } else {
            storage.saveToGallery(files)
            ExportOutcome.Saved(toGallery = true)
        }
    }

    /** Saves the files that are waiting for a place: one to a new document, several into a folder. Null means "nowhere". */
    fun saveTo(place: Uri?) {
        val files = saved.remove<ArrayList<String>>(WAITING).orEmpty().map(::File)
        if (place == null || files.isEmpty()) return
        run {
            if (files.size == 1) storage.saveTo(place, files.single()) else storage.saveInto(place, files)
            ExportOutcome.Saved(toGallery = false)
        }
    }

    /** With a choice that was made just now. */
    private suspend fun currentOptions(): ExportOptions {
        changing?.join()
        return preferences.options.first()
    }

    private suspend fun export(options: ExportOptions) = exporter.export(documentIds.value, options) { progress.value = it }

    private fun run(work: suspend () -> ExportOutcome) {
        if (job?.isActive == true) return
        progress.value = ExportProgress(ExportProgress.Step.WritingPages, 0, 0)
        job = viewModelScope.launch {
            try {
                outcome.value = work()
            } catch (e: IOException) {
                Log.w(TAG, "The export failed", e)
                outcome.value = ExportOutcome.Failed
            } finally {
                progress.value = null
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    fun onOutcomeHandled() {
        outcome.value = null
    }

    private companion object {
        const val TAG = "ExportViewModel"
        const val WAITING = "waiting"
    }
}
