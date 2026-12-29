package com.capsopasme.scanner.feature.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.PageLook
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.ui.ScannerTheme
import com.capsopasme.scanner.core.vision.PreviewImage
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class EnhanceScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    /** A page with a heading, text and a red stamp, looking roughly as each filter would leave it. */
    private fun picture(filter: PageFilter, longSide: Int = 1200): PreviewImage {
        val width = longSide * 210 / 297
        val bitmap = Bitmap.createBitmap(width, longSide, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val isPhoto = filter == PageFilter.Original
        canvas.drawColor(if (isPhoto) Color.rgb(226, 216, 200) else if (filter == PageFilter.NoShadow) Color.rgb(247, 240, 228) else Color.WHITE)
        val ink = Paint().apply { color = Color.rgb(45, 48, 50) }
        canvas.drawRect(width * .1f, longSide * .07f, width * .6f, longSide * .1f, ink)
        ink.color = if (filter == PageFilter.Magic || filter == PageFilter.BlackWhite) Color.rgb(40, 42, 44) else Color.rgb(110, 112, 114)
        for (line in 0 until 24) {
            val y = longSide * (.15f + line * .029f)
            canvas.drawRect(width * .1f, y, width * if (line % 6 == 5) .5f else .9f, y + longSide * .008f, ink)
        }
        val stamp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(204, 34, 40)
            style = Paint.Style.STROKE
            strokeWidth = longSide * .008f
        }
        canvas.drawCircle(width * .72f, longSide * .87f, width * .12f, stamp)
        if (isPhoto) {
            val shade = Paint().apply {
                shader = LinearGradient(0f, 0f, width * 1f, longSide * 1f, Color.TRANSPARENT, Color.argb(150, 20, 24, 34), Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, width * 1f, longSide * 1f, shade)
        }
        if (filter == PageFilter.Grayscale || filter == PageFilter.BlackWhite) {
            val gray = Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }) }
            canvas.drawBitmap(bitmap.copy(Bitmap.Config.ARGB_8888, false), 0f, 0f, gray)
        }
        return PreviewImage(bitmap, bitmap.getPixel(width / 2, longSide / 40))
    }

    private val magic = PageLook(PageFilter.Magic)
    private var state by mutableStateOf(
        EnhanceUiState(
            edit = PageEdit(Quad.Full, look = magic),
            preview = picture(PageFilter.Magic),
            original = picture(PageFilter.Original),
            samples = PageFilter.entries.associateWith { picture(it, 320) },
            pageCount = 5,
            work = EnhanceUiState.Work.None,
        ),
    )
    private val used = mutableListOf<String>()
    private val actions = EnhanceActions(
        onFilter = { filter ->
            used += filter.name
            state = state.copy(edit = state.edit!!.copy(look = PageLook(filter)), preview = picture(filter))
        },
        onBrightness = { value -> state = state.copy(edit = state.edit!!.run { copy(look = look.copy(brightness = value)) }) },
        onContrast = { value -> state = state.copy(edit = state.edit!!.run { copy(look = look.copy(contrast = value)) }) },
        onReset = { used += "reset" },
        onTurn = { clockwise ->
            state = state.copy(edit = state.edit!!.run { copy(quarterTurns = Math.floorMod(quarterTurns + if (clockwise) 1 else -1, 4)) })
        },
        onTilt = { state = state.copy(edit = state.edit!!.copy(tilt = it)) },
        onStraighten = { used += "straighten" },
        onAllPages = { state = state.copy(allPages = it) },
        onApply = { used += "apply" },
    )

    private fun show() {
        // A progress ring never comes to rest.
        val isBusy = state.work != EnhanceUiState.Work.None
        compose.mainClock.autoAdvance = !isBusy
        compose.setContent { ScannerTheme(darkTheme = true) { EnhanceContent(state, actions) } }
        if (isBusy) compose.mainClock.advanceTimeBy(600) else compose.waitForIdle()
    }

    private fun shoot(name: String) =
        compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/$name.png")

    @Test
    fun choosingAFilter() {
        show()
        shoot("enhance_filter")
        compose.onNodeWithText("Grayscale").performClick()
        compose.waitForIdle()
        assertThat(used).containsExactly("Grayscale")
        assertThat(state.edit!!.look.filter).isEqualTo(PageFilter.Grayscale)
        compose.onNodeWithText("Apply to all 5 pages").performClick()
        assertThat(state.allPages).isTrue()
        compose.onNodeWithText("Apply").performClick()
        assertThat(used.last()).isEqualTo("apply")
    }

    @Test
    @Config(qualifiers = "+zh")
    fun adjustingInChinese() {
        state = state.copy(edit = state.edit!!.copy(look = PageLook(PageFilter.Magic, brightness = 25, contrast = -40)))
        show()
        compose.onNodeWithText("调节").performClick()
        compose.waitForIdle()
        shoot("enhance_adjust_zh")
        compose.onNodeWithContentDescription("亮度").performTouchInput {
            down(center)
            moveBy(Offset(width * .3f, 0f))
            up()
        }
        assertThat(state.edit!!.look.brightness).isGreaterThan(40)
        compose.onNodeWithText("重置").performClick()
        assertThat(used).containsExactly("reset")
    }

    @Test
    fun blackAndWhiteHasNoContrast() {
        state = state.copy(edit = state.edit!!.copy(look = PageLook(PageFilter.BlackWhite)), preview = picture(PageFilter.BlackWhite), pageCount = 1)
        show()
        compose.onNodeWithText("Adjust").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Contrast").assertDoesNotExist()
        compose.onNodeWithText("Reset").assertIsNotEnabled()
        shoot("enhance_adjust_bw")
    }

    @Test
    fun turningAndStraightening() {
        state = state.copy(edit = state.edit!!.copy(tilt = -3.5f))
        show()
        compose.onNodeWithText("Rotate").performClick()
        compose.waitForIdle()
        shoot("enhance_rotate")
        compose.onNodeWithContentDescription("Turn right").performClick()
        compose.waitForIdle()
        assertThat(state.edit!!.quarterTurns).isEqualTo(1)
        shoot("enhance_rotated")
        repeat(2) { compose.onNodeWithContentDescription("Turn left").performClick() }
        assertThat(state.edit!!.quarterTurns).isEqualTo(3)
        compose.onNodeWithContentDescription("Straighten").performTouchInput {
            down(center)
            moveBy(Offset(width * .2f, 0f))
            up()
        }
        assertThat(state.edit!!.tilt).isGreaterThan(2f)
        // Whole tenths only, which is what is shown.
        assertThat(state.edit!!.tilt * 10 % 1).isWithin(1e-3f).of(0f)
        compose.onNodeWithText("Auto-straighten").performClick()
        assertThat(used).containsExactly("straighten")
    }

    @Test
    fun holdingThePageShowsThePhoto() {
        show()
        val page = compose.onNodeWithContentDescription("Preview of the page")
        page.performTouchInput { down(center) }
        compose.waitForIdle()
        shoot("enhance_original")
        // The name of the filter, and the label on the page.
        assertThat(textCount("Original")).isEqualTo(2)
        page.performTouchInput { up() }
        compose.waitForIdle()
        assertThat(textCount("Original")).isEqualTo(1)
    }

    private fun textCount(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size

    @Test
    @Config(qualifiers = "+zh")
    fun savingAllPages() {
        state = state.copy(allPages = true, work = EnhanceUiState.Work.Saving(done = 2, total = 5))
        show()
        compose.onNodeWithText("3/5").assertIsDisplayed()
        shoot("enhance_saving_zh")
    }

    @Test
    fun nothingCanBeAppliedBeforeThePageIsShown() {
        state = EnhanceUiState()
        show()
        compose.onNodeWithText("Apply").assertIsNotEnabled()
    }

    @Test
    fun aProblemIsExplained() {
        state = state.copy(problem = EnhanceUiState.Problem.NoLines)
        show()
        compose.onNodeWithText("No clear lines of text were found. Use the slider instead.").assertIsDisplayed()
    }

    @Test
    fun everyControlHasANameAndTheChosenOnesSaySo() {
        show()
        for (tool in listOf("Filter", "Adjust", "Rotate")) {
            compose.onNodeWithText(tool).performClick()
            compose.onNodeWithText(tool).assertIsSelected()
            for (node in compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()) {
                val name = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
                assertThat(name.joinToString("")).isNotEmpty()
            }
        }
    }
}
