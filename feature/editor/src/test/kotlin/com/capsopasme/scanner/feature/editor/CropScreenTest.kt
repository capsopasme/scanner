package com.capsopasme.scanner.feature.editor

import android.app.Application
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.data.SavedPage
import com.capsopasme.scanner.core.data.ScanSession
import com.capsopasme.scanner.core.model.Document
import com.capsopasme.scanner.core.model.DocumentSummary
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Page
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.ui.ScannerTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class CropScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val paper = Quad(NormPoint(.17f, .14f), NormPoint(.86f, .19f), NormPoint(.92f, .85f), NormPoint(.1f, .82f))

    /** A sheet with lines of text on a wooden desk. */
    private val photo = object : Painter() {
        override val intrinsicSize = Size(1500f, 2000f)
        override fun DrawScope.onDraw() {
            drawRect(Color(0xFF7A5C40))
            fun at(u: Float, v: Float): Offset {
                val top = paper.topLeft.lerp(paper.topRight, u)
                val point = top.lerp(paper.bottomLeft.lerp(paper.bottomRight, u), v)
                return Offset(point.x * size.width, point.y * size.height)
            }
            val sheet = Path().apply {
                listOf(at(0f, 0f), at(1f, 0f), at(1f, 1f), at(0f, 1f)).forEachIndexed { i, p ->
                    if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
                }
                close()
            }
            drawPath(sheet, Color(0xFFF4F2EC))
            for (line in 0..22) {
                val v = .1f + line * .036f
                drawLine(Color(0xFF6A6E70), at(.1f, v), at(if (line % 6 == 5) .5f else .9f, v), size.height * .006f)
            }
        }
    }

    private var state by mutableStateOf(CropUiState(photo = File("photo.jpg"), outline = paper))

    private fun show(photo: Painter? = this.photo) {
        compose.setContent {
            ScannerTheme(darkTheme = true) {
                CropContent(
                    state, photo, onClose = {}, onOutline = { if (it.isCroppable) state = state.copy(outline = it) },
                    onSearch = {}, onApply = {}, onDismissProblem = {},
                )
            }
        }
        if (photo != null) compose.waitForIdle() else compose.mainClock.advanceTimeBy(600)
    }

    private fun picture(name: String) =
        compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/$name.png")

    @Test
    @Config(qualifiers = "+zh")
    fun inChinese() {
        show()
        picture("crop_zh")
    }

    @Test
    fun draggingACornerMovesItAndShowsTheLoupe() {
        show()
        val before = state.outline
        compose.onNodeWithTag("crop").performTouchInput {
            // Beside the corner, not on it: the corner must not jump to the finger.
            down(Offset(width * .2f, height * .2f))
            repeat(8) { moveBy(Offset(6f, 5f)) }
        }
        compose.onNodeWithTag("loupe").assertIsDisplayed()
        picture("crop_dragging")
        val moved = state.outline
        assertThat(moved.topLeft.x).isGreaterThan(before.topLeft.x + .03f)
        assertThat(moved.topLeft.x).isLessThan(before.topLeft.x + .12f)
        assertThat(moved.bottomRight).isEqualTo(before.bottomRight)
        compose.onNodeWithTag("crop").performTouchInput { up() }
        compose.onNodeWithTag("loupe").assertDoesNotExist()
    }

    @Test
    fun anOutlineCannotBeDraggedIntoAnImpossibleShape() {
        show()
        compose.onNodeWithTag("crop").performTouchInput {
            down(Offset(width * .17f, height * .15f))
            repeat(40) { moveBy(Offset(width * .02f, height * .02f)) }
            up()
        }
        assertThat(state.outline.isCroppable).isTrue()
    }

    @Test
    fun wholePhotoAndProblems() {
        state = state.copy(problem = CropUiState.Problem.NothingFound)
        show()
        compose.onNodeWithText("No page edges were found in this photo. Drag the corners into place.").assertIsDisplayed()
        compose.onNodeWithText("Whole photo").performClick()
        assertThat(state.outline).isEqualTo(Quad.Full)
        picture("crop_whole")
    }

    @Test
    fun nothingCanBeAppliedBeforeThePhotoIsShown() {
        // The progress ring never comes to rest.
        compose.mainClock.autoAdvance = false
        show(photo = null)
        compose.onNodeWithText("Apply").assertIsNotEnabled()
    }

    @Test
    fun screenReadersCanMoveCorners() {
        show()
        val before = state.outline.bottomLeft
        val actions = compose.onNodeWithContentDescription("Bottom left corner").fetchSemanticsNode()
            .config[SemanticsActions.CustomActions]
        assertThat(actions.map { it.label }).containsExactly("Move left", "Move right", "Move up", "Move down")
        compose.runOnUiThread { actions.first { it.label == "Move right" }.action() }
        assertThat(state.outline.bottomLeft.x).isWithin(1e-4f).of(before.x + .005f)
    }

    @Test
    fun theViewModelCropsOnlyWhenSomethingChanged() {
        val repository = FakeRepository()
        val unchanged = CropViewModel("p", repository)
        compose.waitUntil { unchanged.state.value.photo != null }
        unchanged.apply()
        assertThat(unchanged.state.value.isDone).isTrue()
        assertThat(repository.cropped).isNull()

        val changed = CropViewModel("p", repository)
        compose.waitUntil { changed.state.value.photo != null }
        changed.search()
        compose.waitUntil { changed.state.value.outline == Quad.Full }
        changed.apply()
        compose.waitUntil { changed.state.value.isDone }
        assertThat(repository.cropped).isEqualTo(Quad.Full)
    }

    @Test
    fun aFailedCropKeepsTheScreenOpen() {
        val repository = FakeRepository().apply { failure = IOException("full") }
        val viewModel = CropViewModel("p", repository)
        compose.waitUntil { viewModel.state.value.photo != null }
        viewModel.setOutline(Quad.Full)
        viewModel.apply()
        compose.waitUntil { viewModel.state.value.problem != null }
        assertThat(viewModel.state.value.isDone).isFalse()
        assertThat(viewModel.state.value.work).isEqualTo(CropUiState.Work.None)
        assertThat(viewModel.state.value.outline).isEqualTo(Quad.Full)
    }

    private inner class FakeRepository : DocumentRepository {
        var failure: IOException? = null
        var cropped: Quad? = null
        override suspend fun page(pageId: String) = Page("p", "d", File("photo.jpg"), File("page.jpg"), paper, 210, 297)
        override suspend fun findOutline(pageId: String): Quad? = Quad.Full
        override suspend fun setOutline(pageId: String, outline: Quad) {
            failure?.let { throw it }
            cropped = outline
        }

        override val documents: Flow<List<DocumentSummary>> = emptyFlow()
        override fun document(id: String): Flow<Document?> = emptyFlow()
        override fun startSession(documentId: String?): ScanSession = object : ScanSession {
            override suspend fun add(photo: File, liveOutline: Quad?): SavedPage = throw IOException()
            override suspend fun import(photo: Uri): SavedPage = throw IOException()
        }

        override suspend fun replacePage(pageId: String, photo: File, liveOutline: Quad?): SavedPage = throw IOException()
        override suspend fun deletePage(pageId: String) = Unit
        override suspend fun delete(documentId: String) = Unit
        override suspend fun cleanUp() = Unit
    }
}
