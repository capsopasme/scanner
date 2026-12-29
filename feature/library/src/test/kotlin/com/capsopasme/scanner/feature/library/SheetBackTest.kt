package com.capsopasme.scanner.feature.library

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.Espresso
import com.capsopasme.scanner.core.model.Tag
import com.capsopasme.scanner.core.ui.ScannerTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** One press of Back closes one thing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class SheetBackTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()
    private var isOpen by mutableStateOf(true)
    private var tags by mutableStateOf(listOf(Tag("1", "first")))

    private fun open() = compose.setContent {
        ScannerTheme {
            if (isOpen) TagSheet(tags, emptyMap(), { _, _ -> }, onCreate = { tags = tags + Tag(it, it) }, onDismiss = { isOpen = false })
        }
    }

    private fun checkThatBackClosesIt() {
        compose.onNodeWithText("New tag").assertExists()
        Espresso.pressBack()
        compose.waitForIdle()
        compose.onNodeWithText("New tag").assertDoesNotExist()
        assertThat(isOpen).isFalse()
    }

    @Test
    fun backClosesTheSheet() {
        open()
        checkThatBackClosesIt()
    }

    @Test
    fun backClosesTheSheetAfterANewTag() {
        open()
        compose.onNodeWithText("New tag").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Bills")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Bills").assertExists()
        checkThatBackClosesIt()
    }

    @Test
    fun backClosesOnlyTheDialogFirst() {
        open()
        compose.onNodeWithText("New tag").performClick()
        compose.onNode(hasSetTextAction()).assertExists()
        // Robolectric gives all windows the focus. A phone sends Back to the one on top.
        @Suppress("DEPRECATION")
        compose.runOnUiThread { ShadowDialog.getLatestDialog().onBackPressed() }
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        checkThatBackClosesIt()
    }

    @Test
    fun backClosesALongSheet() {
        tags = List(40) { Tag("$it", "tag $it") }
        open()
        checkThatBackClosesIt()
    }
}
