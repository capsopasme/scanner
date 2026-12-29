package com.capsopasme.scanner.feature.editor

import android.app.Application
import android.graphics.Bitmap
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.PageLook
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.vision.PagePreview
import com.capsopasme.scanner.core.vision.PagePreviews
import com.capsopasme.scanner.core.vision.PreviewImage
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
class EnhanceViewModelTest {
    private val saved = PageEdit(Quad.Full, quarterTurns = 3, tilt = 1f, look = PageLook(PageFilter.Magic))
    private val previews = FakePreviews()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(repository: FakeRepository) = EnhanceViewModel("p0", repository, previews)

    private val EnhanceViewModel.now get() = state.value

    @Test
    fun `the page opens as it was saved, with a sample of every filter`() = runTest {
        val viewModel = viewModel(FakeRepository(saved, pageCount = 3))
        assertThat(viewModel.now.edit).isEqualTo(saved)
        assertThat(viewModel.now.isReady).isTrue()
        assertThat(viewModel.now.pageCount).isEqualTo(3)
        assertThat(viewModel.now.samples.keys).containsExactlyElementsIn(PageFilter.entries)
        assertThat(viewModel.now.original).isNotNull()
    }

    @Test
    fun `turning goes round in both directions and needs no new picture`() = runTest {
        val viewModel = viewModel(FakeRepository(saved))
        val pictures = previews.looks.size
        viewModel.turn(clockwise = true)
        assertThat(viewModel.now.edit!!.quarterTurns).isEqualTo(0)
        repeat(2) { viewModel.turn(clockwise = false) }
        assertThat(viewModel.now.edit!!.quarterTurns).isEqualTo(2)
        viewModel.setTilt(50f)
        assertThat(viewModel.now.edit!!.tilt).isEqualTo(10f)
        assertThat(previews.looks).hasSize(pictures)
    }

    @Test
    fun `going back to a filter brings its tuning back`() = runTest {
        val viewModel = viewModel(FakeRepository(saved))
        viewModel.setBrightness(30)
        viewModel.setFilter(PageFilter.BlackWhite)
        assertThat(viewModel.now.edit!!.look).isEqualTo(PageLook(PageFilter.BlackWhite))
        viewModel.setFilter(PageFilter.Magic)
        assertThat(viewModel.now.edit!!.look).isEqualTo(PageLook(PageFilter.Magic, brightness = 30))
        viewModel.resetTuning()
        assertThat(viewModel.now.edit!!.look).isEqualTo(PageLook(PageFilter.Magic))
    }

    @Test
    fun `a slider never waits for more than one picture`() = runTest {
        val viewModel = viewModel(FakeRepository(saved))
        previews.looks.clear()
        previews.gate = CompletableDeferred()
        for (value in 1..50) viewModel.setBrightness(value)
        previews.gate!!.complete(Unit)
        assertThat(previews.looks.map { it.brightness }).containsExactly(1, 50).inOrder()
    }

    @Test
    fun `straightening uses the angle that was found, or says that there is none`() = runTest {
        val viewModel = viewModel(FakeRepository(saved))
        previews.tilt = -2.4f
        viewModel.straighten()
        assertThat(viewModel.now.edit!!.tilt).isEqualTo(-2.4f)
        previews.tilt = null
        viewModel.straighten()
        assertThat(viewModel.now.edit!!.tilt).isEqualTo(-2.4f)
        assertThat(viewModel.now.problem).isEqualTo(EnhanceUiState.Problem.NoLines)
        assertThat(viewModel.now.isReady).isTrue()
    }

    @Test
    fun `only this page changes unless all are asked for`() = runTest {
        val one = FakeRepository(saved, pageCount = 3)
        viewModel(one).apply {
            setFilter(PageFilter.Grayscale)
            apply()
            assertThat(now.isDone).isTrue()
        }
        assertThat(one.edits).containsExactly(saved.copy(look = PageLook(PageFilter.Grayscale)))
        assertThat(one.looks).isEmpty()

        val all = FakeRepository(saved, pageCount = 3)
        viewModel(all).apply {
            setFilter(PageFilter.Grayscale)
            turn(clockwise = true)
            setAllPages(true)
            apply()
        }
        assertThat(all.edits).containsExactly(saved.copy(quarterTurns = 0, look = PageLook(PageFilter.Grayscale)))
        assertThat(all.looks).containsExactly(PageLook(PageFilter.Grayscale))
    }

    @Test
    fun `a failure keeps the screen open with everything as it was`() = runTest {
        val repository = FakeRepository(saved).apply { failure = IOException("full") }
        val viewModel = viewModel(repository)
        viewModel.setContrast(12)
        viewModel.apply()
        assertThat(viewModel.now.problem).isEqualTo(EnhanceUiState.Problem.NotSaved)
        assertThat(viewModel.now.isDone).isFalse()
        assertThat(viewModel.now.edit!!.look.contrast).isEqualTo(12)
        repository.failure = null
        viewModel.apply()
        assertThat(viewModel.now.isDone).isTrue()
    }

    @Test
    fun `a page that is gone closes the screen, and an unreadable photo is explained`() = runTest {
        assertThat(EnhanceViewModel("gone", FakeRepository(saved), previews).now.isDone).isTrue()
        previews.failure = IOException("unreadable")
        val viewModel = viewModel(FakeRepository(saved))
        assertThat(viewModel.now.problem).isEqualTo(EnhanceUiState.Problem.NotLoaded)
        viewModel.apply()
        assertThat(viewModel.now.isDone).isFalse()
    }

    private class FakePreviews : PagePreviews {
        var failure: IOException? = null
        var gate: CompletableDeferred<Unit>? = null
        var tilt: Float? = null
        val looks = mutableListOf<PageLook>()

        override suspend fun open(photo: File, outline: Quad): PagePreview {
            failure?.let { throw it }
            return object : PagePreview {
                override suspend fun render(look: PageLook, maxSide: Int): PreviewImage {
                    looks += look
                    gate?.await()
                    return PreviewImage(Bitmap.createBitmap(21, 30, Bitmap.Config.ARGB_8888), look.brightness)
                }

                override suspend fun findTilt(): Float? = tilt
            }
        }
    }
}
