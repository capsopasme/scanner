package com.capsopasme.scanner.feature.scan

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.ui.ScannerTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class ScanScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val page = Quad(NormPoint(.17f, .14f), NormPoint(.86f, .19f), NormPoint(.92f, .85f), NormPoint(.1f, .82f))
    private val ready = ScanUiState(camera = CameraStatus.Open, hasTorch = true)

    private fun shoot(
        name: String,
        state: ScanUiState,
        outline: Quad?,
        shutter: AutoShutter.State = AutoShutter.State(),
        actions: ScanActions = ScanActions(),
    ) {
        // A progress ring never comes to rest, so the clock is stopped after a moment instead.
        val isBusy = state.work != Work.None
        compose.mainClock.autoAdvance = !isBusy
        compose.setContent {
            ScannerTheme(darkTheme = true) {
                ScanContent(state, MutableStateFlow(outline), MutableStateFlow(shutter), actions) { Desk() }
            }
        }
        if (isBusy) compose.mainClock.advanceTimeBy(600) else compose.waitForIdle()
        compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/$name.png")
    }

    /** Stands in for the camera. */
    @Composable
    private fun Desk() = Canvas(Modifier.fillMaxSize()) {
        drawRect(Brush.linearGradient(listOf(Color(0xFF8A6A4A), Color(0xFF5B4430))))
        val sheet = Path().apply {
            page.corners.forEachIndexed { i, c ->
                val p = Offset(c.x * size.width, c.y * size.height)
                if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
            }
            close()
        }
        drawPath(sheet, Color(0xFFF1EFEA))
    }

    @Test
    fun theFilterForNewPagesIsChosenFromAMenu() {
        val chosen = mutableListOf<PageFilter>()
        shoot("scan_filter", ready.copy(filter = PageFilter.Magic), page, actions = ScanActions(onSetFilter = { chosen += it }))
        compose.onNodeWithContentDescription("Filter for new pages: Magic color").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("No shadows").assertIsDisplayed()
        compose.onNodeWithText("B&W").performClick()
        assertThat(chosen).containsExactly(PageFilter.BlackWhite)
    }

    @Test
    fun searching() = shoot("scan_searching", ready, null)

    @Test
    fun found() = shoot("scan_found", ready.copy(isTorchOn = true), page)

    @Test
    @Config(qualifiers = "+zh")
    fun foundInChinese() = shoot("scan_found_zh", ready, page)

    @Test
    @Config(qualifiers = "+zh")
    fun failedInChinese() = shoot("scan_failed_zh", ready.copy(problem = Problem.NotSaved), null)

    @Test
    @Config(qualifiers = "+zh")
    fun holdingStillInChinese() =
        shoot("scan_hold_zh", ready.copy(autoCapture = true), page, AutoShutter.State(progress = .65f))

    @Test
    fun batch() = shoot(
        "scan_batch",
        ready.copy(autoCapture = true, batch = true, pageCount = 12),
        page,
        AutoShutter.State(isWaitingForNextPage = true),
    )

    @Test
    fun retake() = shoot("scan_retake", ready.copy(isRetake = true), page)

    @Test
    fun importing() = shoot("scan_importing", ready.copy(work = Work.Importing(done = 2, total = 8)), null)

    @Test
    fun tooHot() = shoot("scan_hot", ready.copy(isTooHot = true, autoCapture = true), null)

    @Test
    fun everyControlIsVisibleOnAnOrdinaryPhone() = checkControls("scan_controls")

    @Test
    @Config(qualifiers = "w411dp-h560dp-xhdpi")
    fun everyControlIsVisibleOnAShortScreen() = checkControls("scan_short")

    private fun checkControls(name: String) {
        val used = mutableListOf<String>()
        val actions = ScanActions(
            onClose = { used += "close" },
            onToggleTorch = { used += "light" },
            onToggleAuto = { used += "auto" },
            onSetBatch = { used += if (it) "batch" else "single" },
            onCapture = { used += "shutter" },
            onImport = { used += "import" },
        )
        shoot(name, ready.copy(pageCount = 2), page, actions = actions)
        val sizes = mapOf(
            "Close" to 48.dp, "Turn on light" to 48.dp, "Take photos automatically" to 48.dp,
            "Scan this page" to 80.dp, "Import photos" to 52.dp,
        )
        for ((label, size) in sizes) {
            compose.onNodeWithContentDescription(label).assertIsDisplayed().assertTouchHeightIsEqualTo(size).performClick()
        }
        compose.onNodeWithText("Batch").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Done, 2 pages").assertIsDisplayed().performClick()
        assertThat(used).containsExactly("close", "light", "auto", "shutter", "import", "batch", "close").inOrder()
    }

    @Test
    fun permission() {
        compose.setContent { ScannerTheme(darkTheme = true) { PermissionRequest {} } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/scan_permission.png")
    }
}
