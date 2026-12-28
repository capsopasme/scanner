package com.capsopasme.scanner.feature.scan

import android.app.Application
import androidx.camera.core.SurfaceRequest
import androidx.lifecycle.LifecycleOwner
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.model.Document
import com.capsopasme.scanner.core.model.DocumentSummary
import com.capsopasme.scanner.core.model.Quad
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ScanViewModelTest {
    private val camera = FakeCamera()
    private val repository = FakeRepository()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(documentId: String? = null) = ScanViewModel(documentId, camera, repository) { "Scan 1" }

    @Test
    fun `the shutter works only once the camera is open`() = runTest {
        val viewModel = viewModel()
        viewModel.capture()
        assertThat(camera.photos).isEqualTo(0)
        camera.features.value = ScanCamera.Features(hasTorch = true, isTorchOn = false)
        assertThat(viewModel.state.value.canCapture).isTrue()
        viewModel.capture()
        assertThat(camera.photos).isEqualTo(1)
    }

    @Test
    fun `a photo is saved with the outline the user saw, and the screen moves on`() = runTest {
        camera.features.value = ScanCamera.Features(hasTorch = false, isTorchOn = false)
        camera.outline.value = Quad.Full
        val viewModel = viewModel(documentId = "existing")
        viewModel.capture()
        assertThat(repository.outline).isEqualTo(Quad.Full)
        assertThat(repository.target).isEqualTo("existing")
        assertThat(viewModel.state.value.savedDocumentId).isEqualTo("saved")
        assertThat(viewModel.state.value.canCapture).isFalse()
    }

    @Test
    fun `pressing the shutter twice takes one photo`() = runTest {
        camera.features.value = ScanCamera.Features(hasTorch = false, isTorchOn = false)
        repository.gate = CompletableDeferred()
        val viewModel = viewModel()
        viewModel.capture()
        viewModel.capture()
        assertThat(camera.photos).isEqualTo(1)
        assertThat(viewModel.state.value.isCapturing).isTrue()
        assertThat(camera.isPaused).isTrue()
        repository.gate!!.complete(Unit)
        assertThat(camera.isPaused).isFalse()
    }

    @Test
    fun `a failure is shown and the user can try again`() = runTest {
        camera.features.value = ScanCamera.Features(hasTorch = false, isTorchOn = false)
        repository.failure = IOException("full")
        val viewModel = viewModel()
        viewModel.capture()
        assertThat(viewModel.state.value.captureFailed).isTrue()
        assertThat(viewModel.state.value.canCapture).isTrue()
        repository.failure = null
        viewModel.capture()
        assertThat(viewModel.state.value.captureFailed).isFalse()
        assertThat(viewModel.state.value.savedDocumentId).isEqualTo("saved")
    }

    @Test
    fun `the light button follows the camera, which switches it off by itself`() = runTest {
        camera.features.value = ScanCamera.Features(hasTorch = true, isTorchOn = false)
        val viewModel = viewModel()
        viewModel.toggleTorch()
        assertThat(viewModel.state.value.isTorchOn).isTrue()
        camera.features.value = ScanCamera.Features(hasTorch = true, isTorchOn = false)
        assertThat(viewModel.state.value.isTorchOn).isFalse()
    }

    private class FakeCamera : ScanCamera {
        override val surfaceRequest = MutableStateFlow<SurfaceRequest?>(null)
        override val outline = MutableStateFlow<Quad?>(null)
        override val features = MutableStateFlow<ScanCamera.Features?>(null)
        var photos = 0
        var isPaused = false

        override suspend fun run(owner: LifecycleOwner) = Unit
        override suspend fun takePhoto(): File {
            photos++
            return File("photo.jpg")
        }

        override fun setTorch(on: Boolean) {
            features.value = features.value?.copy(isTorchOn = on)
        }

        override fun focusOn(x: Float, y: Float) = Unit
        override fun setDetectionPaused(paused: Boolean) {
            isPaused = paused
        }

        override fun close() = Unit
    }

    private class FakeRepository : DocumentRepository {
        var failure: IOException? = null
        var gate: CompletableDeferred<Unit>? = null
        var outline: Quad? = null
        var target: String? = null
        override val documents: Flow<List<DocumentSummary>> = emptyFlow()
        override fun document(id: String): Flow<Document?> = emptyFlow()
        override suspend fun addPage(photo: File, liveOutline: Quad?, documentId: String?, title: String): String {
            gate?.await()
            failure?.let { throw it }
            outline = liveOutline
            target = documentId
            return "saved"
        }

        override suspend fun delete(documentId: String) = Unit
        override suspend fun cleanUp() = Unit
    }
}
