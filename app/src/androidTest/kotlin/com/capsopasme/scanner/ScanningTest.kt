package com.capsopasme.scanner

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.google.common.truth.Truth.assertThat
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** Scans with a real camera pipeline, from the empty library to a finished PDF. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ScanningTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(GrantPermissionRule.grant(Manifest.permission.CAMERA)).around(compose)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val access by lazy {
        EntryPointAccessors.fromApplication(instrumentation.targetContext.applicationContext, TestAccess::class.java)
    }

    @Before
    @After
    fun deleteDocuments() = runBlocking {
        access.repository().documents.first().forEach { access.repository().delete(it.id) }
    }

    /** Keeps a picture for CI to upload. */
    private fun screenshot(name: String) {
        val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        compose.waitForIdle()
        Thread.sleep(SETTLE_MS) // Until what was drawn has reached the display.
        val picture = instrumentation.uiAutomation.takeScreenshot() ?: return
        File(folder).mkdirs()
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun takePhoto() {
        val shutter = hasContentDescription("Scan this page") and isEnabled()
        compose.waitUntilExactlyOneExists(shutter, CAMERA_TIMEOUT_MS)
        // A moment for the preview to deliver pictures and for detection to look at some.
        Thread.sleep(PREVIEW_MS)
        screenshot("viewfinder")
        compose.onNode(shutter).performClick()
        compose.waitUntilExactlyOneExists(hasText("Share PDF"), CAMERA_TIMEOUT_MS)
    }

    @Test
    fun aDocumentIsScannedExtendedExportedAndDeleted() {
        compose.waitUntilExactlyOneExists(hasText("Scan your first page"), CAMERA_TIMEOUT_MS)
        screenshot("empty")
        compose.onNodeWithContentDescription("Scan").performClick()
        takePhoto()
        compose.onNodeWithContentDescription("Page 1 of 1").assertIsDisplayed()
        screenshot("document")

        compose.onNodeWithText("Add page").performClick()
        takePhoto()
        compose.waitUntilExactlyOneExists(hasContentDescription("Page 2 of 2"), CAMERA_TIMEOUT_MS)

        val document = runBlocking { access.repository().documents.first().single() }
        assertThat(document.pageCount).isEqualTo(2)
        checkPdf(runBlocking { access.exporter().exportPdf(document.id) })

        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntilExactlyOneExists(hasText("2 pages", substring = true), CAMERA_TIMEOUT_MS)
        screenshot("library")

        compose.onNodeWithText(document.title).performClick()
        compose.waitUntilExactlyOneExists(hasContentDescription("More options"), CAMERA_TIMEOUT_MS)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete this document?").assertIsDisplayed()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntilExactlyOneExists(hasText("Scan your first page"), CAMERA_TIMEOUT_MS)
        compose.waitUntil(CAMERA_TIMEOUT_MS) {
            File(instrumentation.targetContext.filesDir, "pages").list().orEmpty().isEmpty()
        }
    }

    /** Opens the PDF with Android's own reader, the one most viewers are built on. */
    private fun checkPdf(file: File) {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { pdf ->
                assertThat(pdf.pageCount).isEqualTo(2)
                pdf.openPage(0).use { page ->
                    val picture = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                    picture.eraseColor(Color.MAGENTA)
                    page.render(picture, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    assertThat(picture.getPixel(page.width / 2, page.height / 2)).isNotEqualTo(Color.MAGENTA)
                }
            }
        }
    }

    private companion object {
        const val CAMERA_TIMEOUT_MS = 60_000L
        const val PREVIEW_MS = 2_500L
        const val SETTLE_MS = 500L
    }
}
