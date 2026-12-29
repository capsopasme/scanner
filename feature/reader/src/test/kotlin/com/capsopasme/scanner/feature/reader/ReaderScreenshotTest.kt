package com.capsopasme.scanner.feature.reader

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Page
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.model.TextLine
import com.capsopasme.scanner.core.model.searchWords
import com.capsopasme.scanner.core.ui.ScannerTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.Dispatchers
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class ReaderScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val copied = mutableListOf<String>()
    private lateinit var pages: List<Page>
    private lateinit var texts: Map<String, PageText>

    @OptIn(DelicateCoilApi::class)
    @Before
    fun setUp() {
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(compose.activity).coroutineContext(Dispatchers.Main.immediate).build())
        val first = draw("first", listOf("Rental agreement", "between Ada Lovelace and Grace Hopper", "The monthly rent is 1250 euros.", "It is due on the first of each month."))
        val second = draw("second", listOf("Second page"))
        pages = listOf(first.first, second.first)
        texts = mapOf("first" to first.second, "second" to second.second)
    }

    /** A page with its text, with every character exactly where it is drawn. */
    private fun draw(id: String, lines: List<String>): Pair<Page, PageText> {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap).apply { drawColor(Color.rgb(252, 252, 250)) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(40, 44, 46)
            textSize = 52f
        }
        val read = lines.mapIndexed { i, line ->
            val y = 260f + i * 130
            canvas.drawText(line, 110f, y, paint)
            val width = paint.measureText(line)
            fun at(x: Float, y: Float) = NormPoint(x / WIDTH, y / HEIGHT)
            TextLine(
                line, Quad(at(110f, y - 50), at(110 + width, y - 50), at(110 + width, y + 16), at(110f, y + 16)),
                List(line.length + 1) { paint.measureText(line, 0, it) / width },
            )
        }
        val file = File(compose.activity.cacheDir, "$id.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Page(id, "d", file, file, null, PageEdit(Quad.Full), WIDTH, HEIGHT) to PageText(read)
    }

    private fun show(state: ReaderUiState = ReaderUiState(pages, texts), dark: Boolean = false) {
        compose.setContent {
            ScannerTheme(darkTheme = dark) {
                ReaderContent(state, "first", onClose = {}, onCopy = { copied += it }, onShare = { copied += "shared $it" })
            }
        }
        compose.waitForIdle()
    }

    private fun shoot(name: String) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/$name.png")
    }

    /** Where a word of the first page is on the screen, when all of the page is visible. */
    private fun place(word: String): Offset {
        val quad = texts.getValue("first").find(searchWords(word)).first().first()
        val frame = compose.onNodeWithTag("page").fetchSemanticsNode().size
        val fit = minOf((frame.width - 64f) / WIDTH, (frame.height - 32f) / HEIGHT)
        val x = (quad.topLeft.x + quad.bottomRight.x) / 2
        val y = (quad.topLeft.y + quad.bottomRight.y) / 2
        return Offset(frame.width / 2 + (x - .5f) * WIDTH * fit, frame.height / 2 + (y - .5f) * HEIGHT * fit)
    }

    @Test
    fun aWordIsSelectedByHoldingItAndMoreByMovingOn() {
        show()
        shoot("reader")
        val from = place("monthly")
        val to = place("1250")
        val page = compose.onNodeWithTag("page")
        page.performTouchInput { longClick(from) }
        compose.onNodeWithText("Copy").performClick()
        page.performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            for (step in 1..5) moveTo(from + (to - from) * (step / 5f))
            up()
        }
        shoot("reader_selection")
        compose.onNodeWithContentDescription("Share").performClick()
        // The handle at the end goes down to the next line.
        val end = compose.onNodeWithContentDescription("End of the selection")
        val down = place("first") - to
        end.performTouchInput {
            down(center)
            for (step in 1..10) moveBy(down / 10f)
            up()
        }
        compose.waitForIdle()
        compose.onNodeWithText("Copy").performClick()
        assertThat(copied[0]).isEqualTo("monthly")
        assertThat(copied[1]).isEqualTo("shared monthly rent is 1250")
        assertThat(copied[2]).startsWith("monthly rent is 1250 euros.\nIt is due on the")
        // Copying ends the selection.
        compose.onNodeWithText("Hold a word to select text.").assertIsDisplayed()
    }

    @Test
    fun everythingCanBeSelectedAndATapEndsIt() {
        show()
        val page = compose.onNodeWithTag("page")
        page.performTouchInput { longClick(place("rental")) }
        compose.onNodeWithText("Select all").performClick()
        compose.onNodeWithText("Copy").performClick()
        assertThat(copied).containsExactly(texts.getValue("first").text)
        page.performTouchInput { longClick(place("rental")) }
        page.performTouchInput {
            down(center)
            up()
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Copy text").assertIsDisplayed()
        // Where there is no text, holding does nothing.
        page.performTouchInput { longClick(Offset(centerX, height * .8f)) }
        compose.onNodeWithText("Copy text").performClick()
        assertThat(copied).hasSize(2)
    }

    @Test
    fun aZoomedPageIsStillSelectedInTheRightPlace() {
        show(ReaderUiState(pages, texts, words = searchWords("rent")), dark = true)
        val page = compose.onNodeWithTag("page")
        val place = place("monthly")
        page.performTouchInput { doubleClick(place) }
        compose.waitForIdle()
        shoot("reader_zoomed_dark")
        // The place that was tapped is still under the finger.
        page.performTouchInput { longClick(place) }
        compose.onNodeWithText("Copy").performClick()
        assertThat(copied).containsExactly("monthly")
        // A zoomed page moves under the finger, and does not turn to the next one.
        page.performTouchInput { swipeLeft(startX = centerX + 100, endX = centerX - 100) }
        compose.waitForIdle()
        compose.onNodeWithText("Page 1 of 2").assertIsDisplayed()
    }

    @Test
    fun swipingTurnsThePage() {
        show()
        compose.onNodeWithTag("page").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        compose.onNodeWithText("Page 2 of 2").assertIsDisplayed()
        compose.onNodeWithText("Copy text").performClick()
        assertThat(copied).containsExactly("Second page")
    }

    @Test
    fun theTextCanBeReadByItself() {
        show()
        compose.onNodeWithContentDescription("Show as text").performClick()
        shoot("reader_text")
        compose.onNodeWithText(texts.getValue("first").text).assertIsDisplayed()
        compose.onNodeWithContentDescription("Show page").performClick()
        compose.onNodeWithTag("page").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "+zh")
    fun pagesThatAreStillBeingReadSaySo() {
        var state by mutableStateOf(ReaderUiState(pages, emptyMap()))
        compose.mainClock.autoAdvance = false
        compose.setContent { ScannerTheme(darkTheme = false) { ReaderContent(state, "first", {}, {}, {}) } }
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("正在识别文字…").assertIsDisplayed()
        compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/reader_reading_zh.png")
        state = ReaderUiState(pages, mapOf("first" to PageText.Empty))
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("这一页没有识别到文字。").assertIsDisplayed()
    }

    private companion object {
        const val WIDTH = 1240
        const val HEIGHT = 1754
    }
}
