package com.capsopasme.scanner.feature.library

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import com.capsopasme.scanner.core.model.Document
import com.capsopasme.scanner.core.model.DocumentSummary
import com.capsopasme.scanner.core.model.Page
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.ui.ScannerTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.time.Instant
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class LibraryScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val time = Instant.parse("2026-12-20T06:30:00Z")

    @OptIn(DelicateCoilApi::class)
    @Before
    fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
        SingletonImageLoader.setUnsafe(
            ImageLoader.Builder(compose.activity)
                .coroutineContext(Dispatchers.Main.immediate)
                .build(),
        )
    }

    /** Draws a page of text-like lines, so the screens can be judged with something on them. */
    private fun pageImage(name: String, width: Int, height: Int): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(252, 252, 250))
        val ink = Paint().apply { color = Color.rgb(60, 64, 66) }
        canvas.drawRect(width * .1f, height * .07f, width * .55f, height * .1f, ink)
        ink.color = Color.rgb(150, 154, 156)
        var y = height * .16f
        var line = 0
        while (y < height * .9f) {
            canvas.drawRect(width * .1f, y, width * if (line++ % 5 == 4) .5f else .9f, y + width * .014f, ink)
            y += width * .045f
        }
        val file = File(compose.activity.cacheDir, "$name.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return file
    }

    private fun documents(titles: List<String>) = titles.mapIndexed { i, title ->
        val (w, h) = listOf(600 to 848, 600 to 848, 420 to 1000, 848 to 600)[i % 4]
        DocumentSummary("$i", title, time, time.minusSeconds(86_400L * i), i * 2 + 1, pageImage("cover$i", w, h))
    }

    private fun shoot(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        compose.setContent { ScannerTheme(darkTheme = dark, content = content) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/$name.png")
    }

    private val english = listOf("Rental agreement", "Lab report, spring term", "Receipt", "Certificate", "Meeting notes")
    private val chinese = listOf("租房合同", "实验报告 第三次修改稿（最终版）", "购物小票", "获奖证书", "扫描 12月28日 14:30")

    @Test
    fun library() {
        val documents = documents(english)
        shoot("library_light") { LibraryContent(documents, null, {}, {}, {}) }
    }

    @Test
    @Config(qualifiers = "+zh")
    fun libraryInChineseAndDark() {
        val documents = documents(chinese)
        shoot("library_dark_zh", dark = true) { LibraryContent(documents, null, {}, {}, {}) }
    }

    @Test
    fun importing() {
        val documents = documents(english.take(3))
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ScannerTheme(darkTheme = false) { LibraryContent(documents, ImportState.Running(3, 12), {}, {}, {}) }
        }
        compose.mainClock.advanceTimeBy(600)
        compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/library_importing.png")
    }

    @Test
    @Config(qualifiers = "+zh")
    fun emptyInChinese() = shoot("library_empty_zh") { LibraryContent(emptyList(), null, {}, {}, {}) }

    @Test
    fun emptyInTheDark() = shoot("library_empty_dark", dark = true) { LibraryContent(emptyList(), null, {}, {}, {}) }

    @Test
    fun everyButtonHasANameForScreenReaders() {
        val documents = documents(english.take(2))
        var isDocumentOpen by mutableStateOf(false)
        compose.setContent {
            ScannerTheme {
                if (isDocumentOpen) {
                    DocumentContent(remember { document("Contract") }, isExporting = false, DocumentActions())
                } else {
                    LibraryContent(documents, null, {}, {}, {})
                }
            }
        }
        checkButtons(atLeast = 4)
        isDocumentOpen = true
        checkButtons(atLeast = 6)
    }

    private fun checkButtons(atLeast: Int) {
        val buttons = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertThat(buttons.size).isAtLeast(atLeast)
        for (button in buttons) {
            val name = button.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                button.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            assertThat(name.joinToString("")).isNotEmpty()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h2000dp-xhdpi") // Tall enough to show every page at once.
    fun pageActionsReachTheRightPage() {
        val document = document("Contract")
        val used = mutableListOf<String>()
        compose.setContent {
            ScannerTheme {
                DocumentContent(
                    document,
                    isExporting = false,
                    DocumentActions(
                        onAdjustPage = { used += "adjust $it" },
                        onEnhancePage = { used += "enhance $it" },
                        onRetakePage = { used += "retake $it" },
                        onDeletePage = { used += "delete $it" },
                    ),
                )
            }
        }
        compose.onAllNodesWithText("Crop").onLast().performClick()
        compose.onAllNodesWithText("Enhance").onLast().performClick()
        compose.onNodeWithContentDescription("Options for page 2").performClick()
        compose.onNodeWithText("Retake").performClick()
        compose.onNodeWithContentDescription("Options for page 2").performClick()
        compose.onNodeWithText("Delete page").performClick()
        // Nothing is deleted before the question is answered.
        assertThat(used).hasSize(3)
        compose.onNodeWithText("Delete page 2?").assertIsDisplayed()
        compose.onNodeWithText("Delete").performClick()
        assertThat(used).containsExactly("adjust 2", "enhance 2", "retake 1", "delete 1").inOrder()
    }

    @Test
    fun pagesArrivingLateDoNotMoveANewDocumentButAddedOnesAreShown() {
        val full = document("Contract", pageCount = 6)
        var shown by mutableStateOf(full.copy(pages = full.pages.take(1)))
        val restoration = StateRestorationTester(compose)
        restoration.setContent { ScannerTheme { DocumentContent(shown, isExporting = false, DocumentActions()) } }
        for (count in 2..4) {
            shown = full.copy(pages = full.pages.take(count))
            compose.waitForIdle()
        }
        compose.onNodeWithContentDescription("Page 1 of 4").assertIsDisplayed()

        // Away to the camera and back, with the new pages still being processed.
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithContentDescription("Page 1 of 4").assertIsDisplayed()
        for (count in 5..6) {
            shown = full.copy(pages = full.pages.take(count))
            compose.waitForIdle()
        }
        compose.onNodeWithContentDescription("Page 5 of 6").assertIsDisplayed()
    }

    private fun document(title: String, pageCount: Int = 3): Document {
        val image = pageImage("page", 1240, 1754)
        val pages = List(pageCount) { Page("$it", "1", image, image, bilevel = null, PageEdit(Quad.Full), 1240, 1754) }
        return Document("1", title, time, time, pages)
    }

    @Test
    @Config(qualifiers = "+zh")
    fun documentInChinese() {
        val document = document("租房合同")
        shoot("document_zh") { DocumentContent(document, isExporting = false, DocumentActions()) }
    }

    @Test
    fun documentWhileExporting() {
        val document = document("Rental agreement")
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ScannerTheme(darkTheme = true) { DocumentContent(document, isExporting = true, DocumentActions()) }
        }
        compose.mainClock.advanceTimeBy(600)
        compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/document_exporting_dark.png")
    }
}
