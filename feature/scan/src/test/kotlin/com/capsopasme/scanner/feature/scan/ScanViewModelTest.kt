package com.capsopasme.scanner.feature.scan

import android.app.Application
import android.net.Uri
import androidx.camera.core.SurfaceRequest
import androidx.lifecycle.LifecycleOwner
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.data.PageTexts
import com.capsopasme.scanner.core.data.SavedPage
import com.capsopasme.scanner.core.data.ScanOptions
import com.capsopasme.scanner.core.data.ScanPreferences
import com.capsopasme.scanner.core.data.ScanSession
import com.capsopasme.scanner.core.data.TextMatches
import com.capsopasme.scanner.core.model.Document
import com.capsopasme.scanner.core.model.DocumentSummary
import com.capsopasme.scanner.core.model.Page
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.PageLook
import com.capsopasme.scanner.core.model.PageText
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
    private val preferences = FakePreferences()
    private val texts = FakeTexts()
    private val open = ScanCamera.Features(hasTorch = true, isTorchOn = false)
    private val still = AutoShutter.State(progress = 1f)

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(key: ScanKey = ScanKey(), auto: Boolean = false, batch: Boolean = false): ScanViewModel {
        preferences.options.value = ScanOptions(auto, batch)
        camera.features.value = open
        return ScanViewModel(key, camera, repository, preferences, texts).apply { setInFront(true) }
    }

    private val ScanViewModel.now get() = state.value

    @Test
    fun `the shutter works only once the camera is open`() = runTest {
        val viewModel = viewModel()
        camera.features.value = null
        viewModel.capture()
        assertThat(camera.photos).isEqualTo(0)
        camera.features.value = open
        viewModel.capture()
        assertThat(camera.photos).isEqualTo(1)
    }

    @Test
    fun `no text is read while the camera is open`() = runTest {
        val viewModel = viewModel()
        assertThat(texts.isHeld).isTrue()
        viewModel.setInFront(false)
        assertThat(texts.isHeld).isFalse()
    }

    @Test
    fun `a single photo is saved with the outline the user saw, and the screen moves on`() = runTest {
        camera.outline.value = Quad.Full
        val viewModel = viewModel(ScanKey(documentId = "existing"))
        viewModel.capture()
        assertThat(repository.outlines).containsExactly(Quad.Full)
        assertThat(repository.target).isEqualTo("existing")
        assertThat(viewModel.now.result).isEqualTo(ScanResult("existing"))
        assertThat(viewModel.now.canCapture).isFalse()
    }

    @Test
    fun `a new document goes into the folder it was started from`() = runTest {
        viewModel(ScanKey(folderId = "taxes")).capture()
        assertThat(repository.target).isNull()
        assertThat(repository.folder).isEqualTo("taxes")
    }

    @Test
    fun `a photo without a page is offered for review`() = runTest {
        repository.needsReview = true
        val viewModel = viewModel()
        viewModel.capture()
        assertThat(viewModel.now.result).isEqualTo(ScanResult("new", reviewPageId = "page 1"))
    }

    @Test
    fun `pressing the shutter twice takes one photo`() = runTest {
        repository.gate = CompletableDeferred()
        val viewModel = viewModel()
        repeat(2) { viewModel.capture() }
        assertThat(camera.photos).isEqualTo(1)
        assertThat(viewModel.now.work).isEqualTo(Work.Saving)
        assertThat(camera.isPaused).isTrue()
        repository.gate!!.complete(Unit)
        assertThat(camera.isPaused).isFalse()
    }

    @Test
    fun `a failure is shown and the user can try again`() = runTest {
        repository.failure = IOException("full")
        val viewModel = viewModel()
        viewModel.capture()
        assertThat(viewModel.now.problem).isEqualTo(Problem.NotSaved)
        assertThat(viewModel.now.canCapture).isTrue()
        repository.failure = null
        viewModel.capture()
        assertThat(viewModel.now.problem).isNull()
        assertThat(viewModel.now.result).isNotNull()
    }

    @Test
    fun `batch mode keeps the camera free while pages are processed`() = runTest {
        repository.gate = CompletableDeferred()
        val viewModel = viewModel(batch = true)
        repeat(3) { viewModel.capture() }
        assertThat(camera.photos).isEqualTo(3)
        assertThat(viewModel.now.pageCount).isEqualTo(3)
        assertThat(viewModel.now.canCapture).isTrue()
        assertThat(viewModel.now.result).isNull()
        repository.gate!!.complete(Unit)
        assertThat(viewModel.now.pageCount).isEqualTo(3)
        assertThat(viewModel.now.lastPage).isEqualTo(File("page 3.jpg"))
        assertThat(viewModel.finish()).isTrue()
        assertThat(viewModel.now.result).isEqualTo(ScanResult("new"))
    }

    @Test
    fun `a change of mode counts at once, however long it takes to save`() = runTest {
        val viewModel = viewModel()
        preferences.gate = CompletableDeferred()
        viewModel.setBatch(true)
        assertThat(viewModel.now.batch).isTrue()
        viewModel.capture()
        assertThat(viewModel.now.result).isNull()
        assertThat(viewModel.now.canCapture).isTrue()
        preferences.gate!!.complete(Unit)
        assertThat(preferences.options.value.batch).isTrue()
    }

    @Test
    fun `switching automatic photos off stops them at once`() = runTest {
        val viewModel = viewModel(auto = true)
        preferences.gate = CompletableDeferred()
        viewModel.toggleAutoCapture()
        camera.autoShutter.value = still
        assertThat(camera.photos).isEqualTo(0)
    }

    @Test
    fun `pages get the filter that was chosen when they were taken`() = runTest {
        val viewModel = viewModel(batch = true)
        assertThat(viewModel.now.filter).isEqualTo(PageFilter.Magic)
        viewModel.capture()
        camera.gate = CompletableDeferred()
        viewModel.capture()
        viewModel.setFilter(PageFilter.BlackWhite)
        camera.gate!!.complete(Unit)
        viewModel.capture()
        viewModel.import(listOf(Uri.parse("content://photos/1")))
        assertThat(repository.filters)
            .containsExactly(PageFilter.Magic, PageFilter.Magic, PageFilter.BlackWhite, PageFilter.BlackWhite).inOrder()
        assertThat(preferences.options.value.filter).isEqualTo(PageFilter.BlackWhite)
    }

    @Test
    fun `finishing early waits for the first page and no longer`() = runTest {
        repository.gate = CompletableDeferred()
        val viewModel = viewModel(batch = true)
        viewModel.capture()
        assertThat(viewModel.finish()).isTrue()
        assertThat(viewModel.now.result).isNull()
        assertThat(viewModel.now.work).isEqualTo(Work.Saving)
        assertThat(viewModel.now.canCapture).isFalse()
        repository.gate!!.complete(Unit)
        assertThat(viewModel.now.result).isEqualTo(ScanResult("new"))
    }

    @Test
    fun `finishing while a photo is being taken keeps that photo`() = runTest {
        camera.gate = CompletableDeferred()
        val viewModel = viewModel(batch = true)
        viewModel.capture()
        assertThat(viewModel.finish()).isTrue()
        assertThat(viewModel.now.result).isNull()
        camera.gate!!.complete(Unit)
        assertThat(viewModel.now.result).isEqualTo(ScanResult("new"))
        assertThat(repository.outlines).hasSize(1)
    }

    @Test
    fun `when the only page fails, finishing returns to the camera`() = runTest {
        repository.gate = CompletableDeferred()
        repository.failure = IOException("full")
        val viewModel = viewModel(batch = true)
        viewModel.capture()
        viewModel.finish()
        repository.gate!!.complete(Unit)
        assertThat(viewModel.now.result).isNull()
        assertThat(viewModel.now.problem).isEqualTo(Problem.NotSaved)
        assertThat(viewModel.now.canCapture).isTrue()
        assertThat(viewModel.finish()).isFalse()
    }

    @Test
    fun `with nothing scanned there is nothing to finish`() = runTest {
        assertThat(viewModel(batch = true).finish()).isFalse()
    }

    @Test
    fun `a still page is taken automatically, once`() = runTest {
        val viewModel = viewModel(auto = true, batch = true)
        assertThat(camera.photos).isEqualTo(0)
        camera.autoShutter.value = still
        assertThat(camera.photos).isEqualTo(1)
        assertThat(camera.autoShutter.value.isWaitingForNextPage).isTrue()
        camera.autoShutter.value = AutoShutter.State(progress = .5f)
        assertThat(camera.photos).isEqualTo(1)
        camera.autoShutter.value = still
        assertThat(camera.photos).isEqualTo(2)
        assertThat(viewModel.now.pageCount).isEqualTo(2)
    }

    @Test
    fun `nothing is taken automatically when switched off, covered, or after a problem`() = runTest {
        val manual = viewModel(auto = false, batch = true)
        camera.autoShutter.value = still
        assertThat(camera.photos).isEqualTo(0)

        manual.setInFront(false)
        manual.toggleAutoCapture()
        assertThat(manual.now.autoCapture).isTrue()
        assertThat(camera.photos).isEqualTo(0)

        repository.failure = IOException("full")
        manual.setInFront(true)
        assertThat(camera.photos).isEqualTo(1)
        assertThat(manual.now.problem).isNotNull()
        camera.autoShutter.value = still
        assertThat(camera.photos).isEqualTo(1)
        repository.failure = null
        manual.dismissProblem()
        assertThat(camera.photos).isEqualTo(2)
    }

    @Test
    fun `a retake replaces its page, one at a time even in batch mode`() = runTest {
        val viewModel = viewModel(ScanKey("doc", replacePageId = "old"), batch = true)
        assertThat(viewModel.now.batch).isFalse()
        viewModel.capture()
        assertThat(repository.replaced).isEqualTo("old")
        assertThat(viewModel.now.result).isEqualTo(ScanResult("doc"))
    }

    @Test
    fun `imported photos lead to their document`() = runTest {
        val viewModel = viewModel()
        viewModel.import(listOf(Uri.parse("content://a"), Uri.parse("content://b")))
        assertThat(viewModel.now.pageCount).isEqualTo(2)
        assertThat(viewModel.now.result).isEqualTo(ScanResult("new"))
    }

    @Test
    fun `when some photos cannot be imported the user is told first`() = runTest {
        val viewModel = viewModel()
        viewModel.import(listOf(Uri.parse("content://a"), Uri.parse("content://broken")))
        assertThat(viewModel.now.problem).isEqualTo(Problem.NotImported(1))
        assertThat(viewModel.now.result).isNull()
        assertThat(viewModel.finish()).isTrue()
        assertThat(viewModel.now.result).isEqualTo(ScanResult("new"))
    }

    @Test
    fun `the light button follows the camera, which switches it off by itself`() = runTest {
        val viewModel = viewModel()
        viewModel.toggleTorch()
        assertThat(viewModel.now.isTorchOn).isTrue()
        camera.features.value = open
        assertThat(viewModel.now.isTorchOn).isFalse()
    }

    private class FakeCamera : ScanCamera {
        override val surfaceRequest = MutableStateFlow<SurfaceRequest?>(null)
        override val outline = MutableStateFlow<Quad?>(null)
        override val autoShutter = MutableStateFlow(AutoShutter.State())
        override val features = MutableStateFlow<ScanCamera.Features?>(null)
        var photos = 0
        var isPaused = false
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun run(owner: LifecycleOwner) = Unit
        override suspend fun takePhoto(): File {
            photos++
            gate?.await()
            autoShutter.value = AutoShutter.State(isWaitingForNextPage = true)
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

    private class FakeTexts : PageTexts {
        var isHeld = false
        override val unreadCount: Flow<Int> = emptyFlow()
        override fun ofDocument(documentId: String): Flow<Map<String, PageText>> = emptyFlow()
        override fun find(words: List<String>): Flow<TextMatches> = emptyFlow()
        override fun setCameraOpen(isOpen: Boolean) {
            isHeld = isOpen
        }
        override suspend fun readNow(documentIds: Set<String>, onProgress: (done: Int, total: Int) -> Unit) = Unit
        override suspend fun keepReading() = Unit
    }

    private class FakePreferences : ScanPreferences {
        override val options = MutableStateFlow(ScanOptions())
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun update(change: (ScanOptions) -> ScanOptions) {
            gate?.await()
            options.value = change(options.value)
        }
    }

    private class FakeRepository : DocumentRepository {
        var failure: IOException? = null
        var gate: CompletableDeferred<Unit>? = null
        var needsReview = false
        var target: String? = null
        var folder: String? = null
        var replaced: String? = null
        val outlines = mutableListOf<Quad?>()
        val filters = mutableListOf<PageFilter>()
        private var pages = 0

        private suspend fun save(documentId: String): SavedPage {
            gate?.await()
            failure?.let { throw it }
            pages++
            return SavedPage(documentId, "page $pages", File("page $pages.jpg"), needsReview)
        }

        override fun startSession(documentId: String?, folderId: String?): ScanSession {
            target = documentId
            folder = folderId
            return object : ScanSession {
                override suspend fun add(photo: File, liveOutline: Quad?, filter: PageFilter): SavedPage {
                    outlines += liveOutline
                    filters += filter
                    return save(documentId ?: "new")
                }

                override suspend fun import(photo: Uri, filter: PageFilter): SavedPage {
                    if (photo.host == "broken") throw IOException("unreadable")
                    filters += filter
                    return save(documentId ?: "new")
                }
            }
        }

        override suspend fun replacePage(pageId: String, photo: File, liveOutline: Quad?): SavedPage {
            replaced = pageId
            return save("doc")
        }

        override val documents: Flow<List<DocumentSummary>> = emptyFlow()
        override fun document(id: String): Flow<Document?> = emptyFlow()
        override suspend fun page(pageId: String): Page? = null
        override suspend fun setOutline(pageId: String, outline: Quad) = Unit
        override suspend fun setEdit(pageId: String, edit: PageEdit) = Unit
        override suspend fun setLook(documentId: String, look: PageLook, onProgress: (Int, Int) -> Unit) = Unit
        override suspend fun findOutline(pageId: String): Quad? = null
        override suspend fun rename(documentId: String, title: String) = Unit
        override suspend fun reorderPages(documentId: String, pageIds: List<String>) = Unit
        override suspend fun cleanUp() = Unit
    }
}
