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
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import com.capsopasme.scanner.core.model.Document
import com.capsopasme.scanner.core.model.DocumentSummary
import com.capsopasme.scanner.core.model.Page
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
        shoot("library_light") { LibraryContent(documents, {}, {}) }
    }

    @Test
    @Config(qualifiers = "+zh")
    fun libraryInChineseAndDark() {
        val documents = documents(chinese)
        shoot("library_dark_zh", dark = true) { LibraryContent(documents, {}, {}) }
    }

    @Test
    @Config(qualifiers = "+zh")
    fun emptyInChinese() = shoot("library_empty_zh") { LibraryContent(emptyList(), {}, {}) }

    @Test
    fun emptyInTheDark() = shoot("library_empty_dark", dark = true) { LibraryContent(emptyList(), {}, {}) }

    @Test
    fun everyButtonHasANameForScreenReaders() {
        val documents = documents(english.take(2))
        var isDocumentOpen by mutableStateOf(false)
        compose.setContent {
            ScannerTheme {
                if (isDocumentOpen) {
                    DocumentContent(remember { document("Contract") }, isExporting = false, {}, {}, {}, {})
                } else {
                    LibraryContent(documents, {}, {})
                }
            }
        }
        checkButtons(atLeast = 3)
        isDocumentOpen = true
        checkButtons(atLeast = 4)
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

    private fun document(title: String): Document {
        val image = pageImage("page", 1240, 1754)
        val pages = List(3) { Page("$it", image, image, Quad.Full, 1240, 1754) }
        return Document("1", title, time, time, pages)
    }

    @Test
    @Config(qualifiers = "+zh")
    fun documentInChinese() {
        val document = document("租房合同")
        shoot("document_zh") { DocumentContent(document, isExporting = false, {}, {}, {}, {}) }
    }

    @Test
    fun documentWhileExporting() {
        val document = document("Rental agreement")
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ScannerTheme(darkTheme = true) { DocumentContent(document, isExporting = true, {}, {}, {}, {}) }
        }
        compose.mainClock.advanceTimeBy(600)
        compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/document_exporting_dark.png")
    }
}
