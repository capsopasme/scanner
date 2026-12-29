package com.capsopasme.scanner.feature.library

import android.app.Application
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import com.capsopasme.scanner.core.data.DocumentExporter
import com.capsopasme.scanner.core.data.ExportFormat
import com.capsopasme.scanner.core.data.ExportOptions
import com.capsopasme.scanner.core.data.ExportPreferences
import com.capsopasme.scanner.core.data.ExportProgress
import com.capsopasme.scanner.core.data.ExportQuality
import com.capsopasme.scanner.core.data.ExportStorage
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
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
class ExportViewModelTest {
    private val exporter = FakeExporter()
    private val storage = FakeStorage()
    private val preferences = FakePreferences()
    private val place = Uri.parse("content://somewhere/1")

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(saved: SavedStateHandle = SavedStateHandle(), ids: List<String> = listOf("a")) =
        ExportViewModel(exporter, storage, preferences, saved).also { viewModel ->
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.state.collect {} }
            viewModel.start(ids)
        }

    @Test
    fun `sharing uses the latest choices`() = runTest {
        val viewModel = viewModel()
        // The button is pressed before the choice has been stored.
        preferences.gate = CompletableDeferred()
        viewModel.change { it.copy(format = ExportFormat.Jpeg) }
        viewModel.share()
        assertThat(viewModel.state.value.progress).isNotNull()
        preferences.gate!!.complete(Unit)
        assertThat(viewModel.state.value.outcome).isEqualTo(ExportOutcome.Share(listOf(File("a.jpg")), ExportFormat.Jpeg))
        assertThat(viewModel.state.value.progress).isNull()
        viewModel.onOutcomeHandled()
        assertThat(viewModel.state.value.outcome).isNull()
    }

    @Test
    fun `a PDF is saved where the user says`() = runTest {
        val viewModel = viewModel()
        viewModel.save()
        assertThat(viewModel.state.value.outcome).isEqualTo(ExportOutcome.PickPlace(listOf(File("a.pdf"))))
        viewModel.onOutcomeHandled()
        // Changing one's mind is fine.
        viewModel.saveTo(null)
        assertThat(viewModel.state.value.outcome).isNull()
        assertThat(storage.saved).isEmpty()

        viewModel.save()
        viewModel.onOutcomeHandled()
        viewModel.saveTo(place)
        assertThat(storage.saved).containsExactly("a.pdf to $place")
        assertThat(viewModel.state.value.outcome).isEqualTo(ExportOutcome.Saved(toGallery = false))
        // Only once.
        viewModel.saveTo(place)
        assertThat(storage.saved).hasSize(1)
    }

    @Test
    fun `it is still saved when the app was closed while the user was looking for a place`() = runTest {
        val saved = SavedStateHandle()
        viewModel(saved, listOf("a", "b")).save()
        val restored = viewModel(saved, listOf("a", "b"))
        restored.saveTo(place)
        assertThat(storage.saved).containsExactly("a.pdf, b.pdf into $place")
        assertThat(restored.state.value.outcome).isEqualTo(ExportOutcome.Saved(toGallery = false))
    }

    @Test
    fun `pictures go to the gallery`() = runTest {
        preferences.options.value = ExportOptions(ExportFormat.Png)
        val viewModel = viewModel()
        viewModel.save()
        assertThat(storage.saved).containsExactly("a.png to the gallery")
        assertThat(viewModel.state.value.outcome).isEqualTo(ExportOutcome.Saved(toGallery = true))
    }

    @Test
    fun `progress is shown, and it can be cancelled`() = runTest {
        exporter.gate = CompletableDeferred()
        val viewModel = viewModel()
        viewModel.share()
        assertThat(viewModel.state.value.progress).isEqualTo(ExportProgress(ExportProgress.Step.WritingPages, 1, 3))
        // A second tap does not start a second export.
        viewModel.save()
        assertThat(exporter.count).isEqualTo(1)
        viewModel.cancel()
        assertThat(viewModel.state.value.progress).isNull()
        assertThat(viewModel.state.value.outcome).isNull()
    }

    @Test
    fun `failures are told`() = runTest {
        exporter.failure = IOException("full")
        val viewModel = viewModel()
        viewModel.share()
        assertThat(viewModel.state.value.outcome).isEqualTo(ExportOutcome.Failed)
        assertThat(viewModel.state.value.progress).isNull()
        // Not knowing the size is no reason to stop.
        assertThat(viewModel.state.value.size).isNull()
        exporter.failure = null
        storage.failure = IOException("full")
        preferences.options.value = ExportOptions(ExportFormat.Jpeg)
        viewModel.save()
        assertThat(viewModel.state.value.outcome).isEqualTo(ExportOutcome.Failed)
    }

    @Test
    fun `the size follows the choices`() = runTest {
        val viewModel = viewModel()
        assertThat(viewModel.state.value.size).isEqualTo(3_000)
        viewModel.change { it.copy(quality = ExportQuality.Small) }
        assertThat(viewModel.state.value.size).isEqualTo(1_000)
    }

    private class FakePreferences : ExportPreferences {
        override val options = MutableStateFlow(ExportOptions())
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun update(change: (ExportOptions) -> ExportOptions) {
            gate?.await()
            options.update(change)
        }
    }

    private class FakeExporter : DocumentExporter {
        var gate: CompletableDeferred<Unit>? = null
        var failure: IOException? = null
        var count = 0

        override suspend fun export(documentIds: List<String>, options: ExportOptions, onProgress: (ExportProgress) -> Unit): List<File> {
            count++
            failure?.let { throw it }
            onProgress(ExportProgress(ExportProgress.Step.WritingPages, 1, 3))
            gate?.await()
            return documentIds.map { File("$it.${options.format.extension}") }
        }

        override suspend fun estimateSize(documentIds: List<String>, options: ExportOptions): Long {
            failure?.let { throw it }
            return if (options.quality == ExportQuality.Small) 1_000 else 3_000
        }
    }

    private class FakeStorage : ExportStorage {
        val saved = mutableListOf<String>()
        var failure: IOException? = null

        override suspend fun saveTo(target: Uri, file: File) = save("$file to $target")
        override suspend fun saveInto(folder: Uri, files: List<File>) = save("${files.joinToString()} into $folder")
        override suspend fun saveToGallery(files: List<File>) = save("${files.joinToString()} to the gallery")

        private fun save(what: String) {
            failure?.let { throw it }
            saved += what
        }
    }
}
