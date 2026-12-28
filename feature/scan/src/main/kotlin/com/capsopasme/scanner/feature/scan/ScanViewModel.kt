package com.capsopasme.scanner.feature.scan

import android.content.Context
import android.text.format.DateFormat
import android.util.Log
import androidx.camera.core.SurfaceRequest
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.model.Quad
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.Date
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class ScanUiState(
    val camera: CameraStatus = CameraStatus.Opening,
    val hasTorch: Boolean = false,
    val isTorchOn: Boolean = false,
    /** From pressing the shutter until the page is saved. */
    val isCapturing: Boolean = false,
    val captureFailed: Boolean = false,
    /** Set once the page is saved; the screen then moves on to this document. */
    val savedDocumentId: String? = null,
) {
    val canCapture: Boolean get() = camera == CameraStatus.Open && !isCapturing && savedDocumentId == null
}

internal enum class CameraStatus { Opening, Open, Unavailable }

@HiltViewModel(assistedFactory = ScanViewModel.Factory::class)
internal class ScanViewModel @AssistedInject constructor(
    @Assisted private val documentId: String?,
    private val camera: ScanCamera,
    private val repository: DocumentRepository,
    private val titles: DocumentTitles,
) : ViewModel(camera) {
    private data class Progress(
        val isUnavailable: Boolean = false,
        val isCapturing: Boolean = false,
        val captureFailed: Boolean = false,
        val savedDocumentId: String? = null,
    )

    private val progress = MutableStateFlow(Progress())

    val surfaceRequest: StateFlow<SurfaceRequest?> get() = camera.surfaceRequest
    val outline: StateFlow<Quad?> get() = camera.outline

    val state: StateFlow<ScanUiState> = combine(camera.features, progress) { features, progress ->
        ScanUiState(
            camera = when {
                progress.isUnavailable -> CameraStatus.Unavailable
                features == null -> CameraStatus.Opening
                else -> CameraStatus.Open
            },
            hasTorch = features?.hasTorch == true,
            isTorchOn = features?.isTorchOn == true,
            isCapturing = progress.isCapturing,
            captureFailed = progress.captureFailed,
            savedDocumentId = progress.savedDocumentId,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ScanUiState())

    suspend fun runCamera(owner: LifecycleOwner) {
        progress.update { it.copy(isUnavailable = false) }
        try {
            camera.run(owner)
        } catch (e: CameraUnavailable) {
            Log.w(TAG, "The camera cannot be used", e)
            progress.update { it.copy(isUnavailable = true) }
        }
    }

    fun toggleTorch() = camera.setTorch(!state.value.isTorchOn)

    fun focusOn(x: Float, y: Float) = camera.focusOn(x, y)

    fun capture() {
        if (!state.value.canCapture || progress.value.isCapturing) return
        progress.update { it.copy(isCapturing = true, captureFailed = false) }
        camera.setDetectionPaused(true)
        // What the user saw marked at the moment of pressing, in case the photo itself is less clear.
        val marked = outline.value
        viewModelScope.launch {
            try {
                val photo = camera.takePhoto()
                val saved = repository.addPage(photo, marked, documentId, titles.next())
                progress.update { it.copy(isCapturing = false, savedDocumentId = saved) }
            } catch (e: IOException) {
                Log.w(TAG, "The page was not saved", e)
                progress.update { it.copy(isCapturing = false, captureFailed = true) }
            } finally {
                camera.setDetectionPaused(false)
            }
        }
    }

    fun dismissError() = progress.update { it.copy(captureFailed = false) }

    @AssistedFactory
    interface Factory {
        fun create(documentId: String?): ScanViewModel
    }

    private companion object {
        const val TAG = "ScanViewModel"
    }
}

/** Names new documents after the moment they were scanned, in the user's language. */
internal fun interface DocumentTitles {
    fun next(): String
}

internal class DatedDocumentTitles(@param:ApplicationContext private val context: Context) : DocumentTitles {
    override fun next(): String {
        val locale = context.resources.configuration.locales[0]
        val pattern = DateFormat.getBestDateTimePattern(locale, if (DateFormat.is24HourFormat(context)) "MMMdHm" else "MMMdhm")
        return context.getString(R.string.scan_document_title, DateFormat.format(pattern, Date()))
    }
}
