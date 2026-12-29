package com.capsopasme.scanner.feature.library

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.capsopasme.scanner.core.data.ExportFormat
import com.capsopasme.scanner.core.data.ExportOptions
import com.capsopasme.scanner.core.data.ExportProgress
import com.capsopasme.scanner.core.data.ExportQuality
import com.capsopasme.scanner.core.data.PaperSize
import com.capsopasme.scanner.core.ui.ScannerTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class ExportScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()
    private var state by mutableStateOf(ExportUiState(ExportOptions(), size = 2_480_000))
    private val done = mutableListOf<String>()

    private fun show(dark: Boolean = false, pageCount: Int = 3, fontScale: Float = 1f) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            ScannerTheme(darkTheme = dark) {
                Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Box(Modifier.padding(top = 24.dp)) {
                        ExportContent(
                            state, pageCount,
                            onChange = { state = state.copy(options = it(state.options!!)) },
                            onSave = { done += "save" }, onShare = { done += "share" }, onCancel = { done += "cancel" },
                        )
                    }
                }
            }
        }
    }

    private fun shoot(name: String) = compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/$name.png")

    @Test
    fun choices() {
        show()
        shoot("export")
        compose.onNodeWithText("A4").performClick()
        compose.onNodeWithText("Small").performClick()
        compose.onNode(isToggleable()).performClick().assertIsOff()
        assertThat(state.options).isEqualTo(ExportOptions(paper = PaperSize.A4, quality = ExportQuality.Small, withText = false))
        compose.onNodeWithText("A4").assertIsSelected()
        // Pictures have no paper, and no text that could be searched.
        compose.onNodeWithText("PNG").performClick()
        compose.onNodeWithText("Page size").assertDoesNotExist()
        shoot("export_png")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Share").performClick()
        assertThat(done).containsExactly("save", "share").inOrder()
    }

    @Test
    fun busy() {
        state = ExportUiState(ExportOptions(), 2_480_000, ExportProgress(ExportProgress.Step.ReadingText, 1, 3))
        show(dark = true)
        shoot("export_busy_dark")
        compose.onNode(hasText("JPEG") and hasClickAction()).assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()
        assertThat(done).containsExactly("cancel")
    }

    @Test
    fun nothingIsCutOffWhenTextIsLarge() {
        show(fontScale = 2f)
        shoot("export_large")
        for (text in listOf("Medium", "As scanned", "Save", "Share")) {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertWithMessage(text).that(layouts.single().isLineEllipsized(0)).isFalse()
        }
    }

    @Test
    @Config(qualifiers = "+zh")
    fun inChinese() {
        state = state.copy(options = ExportOptions(ExportFormat.Pdf, PaperSize.A4, ExportQuality.Small))
        show(pageCount = 12)
        shoot("export_zh")
    }
}
