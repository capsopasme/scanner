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
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.ui.ScannerTheme
import com.github.takahirom.roborazzi.captureRoboImage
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

    private fun shoot(name: String, state: ScanUiState, outline: Quad?) {
        compose.setContent {
            ScannerTheme(darkTheme = true) {
                ScanContent(state, MutableStateFlow(outline), {}, {}, {}, {}) { Desk() }
            }
        }
        compose.waitForIdle()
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
    fun searching() = shoot("scan_searching", ready, null)

    @Test
    fun found() = shoot("scan_found", ready.copy(isTorchOn = true), page)

    @Test
    @Config(qualifiers = "+zh")
    fun foundInChinese() = shoot("scan_found_zh", ready, page)

    @Test
    @Config(qualifiers = "+zh")
    fun failedInChinese() = shoot("scan_failed_zh", ready.copy(captureFailed = true), null)

    @Test
    fun everyControlIsVisibleOnAnOrdinaryPhone() = checkControls("scan_controls")

    @Test
    @Config(qualifiers = "w411dp-h560dp-xhdpi")
    fun everyControlIsVisibleOnAShortScreen() = checkControls("scan_short")

    private fun checkControls(name: String) {
        shoot(name, ready, page)
        for ((label, size) in listOf("Close" to 48.dp, "Turn on light" to 48.dp, "Scan this page" to 80.dp)) {
            compose.onNodeWithContentDescription(label).assertIsDisplayed().assertTouchHeightIsEqualTo(size)
        }
    }

    @Test
    fun permission() {
        compose.setContent { ScannerTheme(darkTheme = true) { PermissionRequest {} } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/scan_permission.png")
    }
}
