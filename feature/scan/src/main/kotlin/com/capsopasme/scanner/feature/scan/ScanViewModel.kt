package com.capsopasme.scanner.feature.scan

import android.net.Uri
import android.util.Log
import androidx.camera.core.SurfaceRequest
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.data.SavedPage
import com.capsopasme.scanner.core.data.PageTexts
import com.capsopasme.scanner.core.data.ScanOptions
import com.capsopasme.scanner.core.data.ScanPreferences
import com.capsopasme.scanner.core.data.importAll
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.Quad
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class ScanUiState(
    val camera: CameraStatus = CameraStatus.Opening,
    val hasTorch: Boolean = false,
    val isTorchOn: Boolean = false,
    val isTooHot: Boolean = false,
    val autoCapture: Boolean = false,
    val batch: Boolean = false,
    /** What new pages are cleaned up with. */
    val filter: PageFilter = PageFilter.Original,
    /** One page of a document is being taken again. */
    val isRetake: Boolean = false,
    val work: Work = Work.None,
    /** Pages taken since the camera was opened, including those still being processed. */
    val pageCount: Int = 0,
    val lastPage: File? = null,
    val problem: Problem? = null,
    /** Set once everything is saved; the screen then moves on. */
    val result: ScanResult? = null,
) {
    val canCapture: Boolean get() = camera == CameraStatus.Open && work == Work.None && result == null
}

internal enum class CameraStatus { Opening, Open, Unavailable }

/** What keeps the shutter busy. */
internal sealed interface Work {
    data object None : Work

    /** The photo is being taken. */
    data object Capturing : Work

    /** The photo is taken, and the screen is waiting for the page. */
    data object Saving : Work
    data class Importing(val done: Int, val total: Int) : Work
}

internal sealed interface Problem {
    data object NotSaved : Problem
    data class NotImported(val count: Int) : Problem
}

internal data class ScanResult(
    val documentId: String,
    /** No page was found in this photo, so its corners should be set by hand. */
    val reviewPageId: String? = null,
)

@HiltViewModel(assistedFactory = ScanViewModel.Factory::class)
internal class ScanViewModel @AssistedInject constructor(
    @Assisted private val key: ScanKey,
    private val camera: ScanCamera,
    private val repository: DocumentRepository,
    private val preferences: ScanPreferences,
    private val texts: PageTexts,
) : ViewModel(camera) {
    private data class Progress(
        val isUnavailable: Boolean = false,
        val isInFront: Boolean = false,
        val work: Work = Work.None,
        val pending: Int = 0,
        val saved: Int = 0,
        val lastPage: File? = null,
        val documentId: String? = null,
        val problem: Problem? = null,
        val isFinishing: Boolean = false,
        val result: ScanResult? = null,
    )

    private val session = repository.startSession(key.documentId, key.folderId)
    private val progress = MutableStateFlow(Progress(documentId = key.documentId))

    /**
     * Null until read. Nothing is taken automatically before the user's choice is known. A change counts
     * from the moment of the tap, and is saved after that: the shutter may be pressed right away.
     */
    private val options = MutableStateFlow<ScanOptions?>(null)

    private val filter: PageFilter get() = (options.value ?: ScanOptions()).filter

    val surfaceRequest: StateFlow<SurfaceRequest?> get() = camera.surfaceRequest
    val outline: StateFlow<Quad?> get() = camera.outline
    val autoShutter: StateFlow<AutoShutter.State> get() = camera.autoShutter

    val state: StateFlow<ScanUiState> = combine(camera.features, progress, options) { features, progress, options ->
        ScanUiState(
            camera = when {
                progress.isUnavailable -> CameraStatus.Unavailable
                features == null -> CameraStatus.Opening
                else -> CameraStatus.Open
            },
            hasTorch = features?.hasTorch == true,
            isTorchOn = features?.isTorchOn == true,
            isTooHot = features?.isTooHot == true,
            autoCapture = options?.autoCapture == true,
            batch = options?.batch == true && key.replacePageId == null,
            filter = (options ?: ScanOptions()).filter,
            isRetake = key.replacePageId != null,
            work = if (progress.isFinishing && progress.work == Work.None) Work.Saving else progress.work,
            pageCount = progress.saved + progress.pending,
            lastPage = progress.lastPage,
            problem = progress.problem,
            result = progress.result,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ScanUiState())

    init {
        viewModelScope.launch { options.value = preferences.options.first() }
        viewModelScope.launch {
            merge(camera.autoShutter, camera.features, progress, options).collect { if (isPhotoDue()) capture() }
        }
    }

    /**
     * Whether to take a photo without being asked. Reads each source itself: values that arrive together
     * can be from different moments, and "the page is still" from before a photo next to "the camera is
     * free" from after it would take the same page twice.
     */
    private fun isPhotoDue(): Boolean {
        val now = progress.value
        return camera.autoShutter.value.progress >= 1f && options.value?.autoCapture == true &&
            camera.features.value != null && now.isInFront && now.work == Work.None &&
            !now.isFinishing && now.result == null &&
            // A problem is shown until it is dismissed. Trying again by itself would hide it.
            now.problem == null
    }

    suspend fun runCamera(owner: LifecycleOwner) {
        progress.update { it.copy(isUnavailable = false) }
        try {
            camera.run(owner)
        } catch (e: CameraUnavailable) {
            Log.w(TAG, "The camera cannot be used", e)
            progress.update { it.copy(isUnavailable = true) }
        }
    }

    /** False while something covers the viewfinder, such as the photo picker. */
    fun setInFront(isInFront: Boolean) {
        progress.update { it.copy(isInFront = isInFront) }
        texts.setCameraOpen(isInFront)
    }

    override fun onCleared() = texts.setCameraOpen(false)

    fun toggleTorch() = camera.setTorch(!state.value.isTorchOn)

    fun focusOn(x: Float, y: Float) = camera.focusOn(x, y)

    fun toggleAutoCapture() = change { it.copy(autoCapture = !it.autoCapture) }

    fun setBatch(batch: Boolean) = change { it.copy(batch = batch) }

    fun setFilter(filter: PageFilter) = change { it.copy(filter = filter) }

    private fun change(change: (ScanOptions) -> ScanOptions) {
        val changed = change(options.value ?: return)
        options.value = changed
        viewModelScope.launch { preferences.update { changed } }
    }

    fun dismissProblem() = progress.update { it.copy(problem = null) }

    fun capture() {
        val now = progress.value
        if (camera.features.value == null || now.work != Work.None || now.isFinishing || now.result != null) return
        progress.update { it.copy(work = Work.Capturing, problem = null) }
        camera.setDetectionPaused(true)
        // What the user saw marked at the moment of pressing, in case the photo itself is less clear.
        val marked = outline.value
        val batch = options.value?.batch == true && key.replacePageId == null
        val chosenFilter = filter
        viewModelScope.launch {
            val photo = try {
                camera.takePhoto()
            } catch (e: IOException) {
                Log.w(TAG, "No photo was taken", e)
                camera.setDetectionPaused(false)
                progress.update { it.copy(work = Work.None, problem = Problem.NotSaved).finishedIfDone() }
                return@launch
            }
            // In batch mode the camera is free again as soon as the photo is taken.
            if (batch) camera.setDetectionPaused(false)
            progress.update {
                it.copy(work = if (batch) Work.None else Work.Saving, pending = it.pending + 1).finishedIfDone()
            }
            save(photo, marked, chosenFilter, thenFinish = !batch)
        }
    }

    private suspend fun save(photo: File, marked: Quad?, filter: PageFilter, thenFinish: Boolean) {
        val saved = try {
            if (key.replacePageId != null) {
                repository.replacePage(key.replacePageId, photo, marked)
            } else {
                session.add(photo, marked, filter)
            }
        } catch (e: IOException) {
            Log.w(TAG, "The page was not saved", e)
            null
        }
        if (thenFinish) camera.setDetectionPaused(false)
        progress.update {
            val work = if (thenFinish) Work.None else it.work
            if (saved == null) {
                it.copy(work = work, pending = it.pending - 1, problem = Problem.NotSaved)
            } else {
                it.withSaved(saved).copy(work = work, isFinishing = it.isFinishing || thenFinish)
            }.finishedIfDone(reviewPageId = saved?.takeIf { page -> page.needsReview && thenFinish }?.pageId)
        }
    }

    private fun Progress.withSaved(page: SavedPage) =
        copy(pending = pending - 1, saved = saved + 1, lastPage = page.image, documentId = page.documentId)

    /**
     * Moves on once there is a document to show. Pages still being processed appear there as they are
     * ready. If the first and only page failed, the camera stays open instead.
     */
    private fun Progress.finishedIfDone(reviewPageId: String? = null): Progress = when {
        !isFinishing || work == Work.Capturing -> this
        documentId != null -> copy(result = ScanResult(documentId, reviewPageId))
        pending == 0 -> copy(isFinishing = false)
        else -> this
    }

    /** Leaves the camera with what has been scanned. Returns false when there is nothing to keep. */
    fun finish(): Boolean {
        val current = progress.value
        if (current.pending + current.saved == 0 && current.work != Work.Capturing) return false
        progress.update { it.copy(isFinishing = true).finishedIfDone() }
        return true
    }

    fun import(photos: List<Uri>) {
        if (photos.isEmpty() || progress.value.work != Work.None) return
        progress.update { it.copy(work = Work.Importing(0, photos.size), problem = null) }
        camera.setDetectionPaused(true)
        viewModelScope.launch {
            try {
                val imported = session.importAll(photos, filter) { done ->
                    progress.update { it.copy(work = Work.Importing(done, photos.size)) }
                }
                progress.update {
                    val count = photos.size - imported.failed
                    it.copy(
                        work = Work.None,
                        saved = it.saved + count,
                        documentId = imported.documentId ?: it.documentId,
                        problem = if (imported.failed > 0) Problem.NotImported(imported.failed) else null,
                        // With photos missing, the user should read why before moving on.
                        isFinishing = it.isFinishing || (count > 0 && imported.failed == 0),
                    ).finishedIfDone()
                }
            } finally {
                camera.setDetectionPaused(false)
            }
        }
    }

    @AssistedFactory
    interface Factory {
        fun create(key: ScanKey): ScanViewModel
    }

    private companion object {
        const val TAG = "ScanViewModel"
    }
}
