package com.capsopasme.scanner

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.capsopasme.scanner.core.data.ScanOptions
import com.capsopasme.scanner.core.data.importAll
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Page
import com.capsopasme.scanner.core.model.PageFilter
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
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith

/** Scans with a real camera pipeline, from the empty library to a finished PDF. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ScanningTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(GrantPermissionRule.grant(Manifest.permission.CAMERA)).around(compose)
        .around(
            // Shows what the screen looked like when something went wrong.
            object : TestWatcher() {
                override fun failed(e: Throwable, description: Description) =
                    screenshot("failed-${description.methodName}", waitUntilIdle = false)
            },
        )

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val access by lazy {
        EntryPointAccessors.fromApplication(instrumentation.targetContext.applicationContext, TestAccess::class.java)
    }

    /** The emulator's camera shows moving blocks, so photos are taken by hand here. */
    @Before
    fun setUp() = runBlocking {
        access.preferences().update { ScanOptions(autoCapture = false, batch = false) }
        deleteDocuments()
    }

    @After
    fun deleteDocuments() = runBlocking {
        access.repository().documents.first().forEach { access.repository().delete(it.id) }
    }

    /** Keeps a picture for CI to upload. */
    private fun screenshot(name: String, waitUntilIdle: Boolean = true) {
        val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        if (waitUntilIdle) compose.waitForIdle()
        Thread.sleep(SETTLE_MS) // Until what was drawn has reached the display.
        val picture = instrumentation.uiAutomation.takeScreenshot() ?: return
        File(folder).mkdirs()
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val shutter = hasContentDescription("Scan this page") and isEnabled()

    private fun takePhoto() {
        compose.waitUntilExactlyOneExists(shutter, CAMERA_TIMEOUT_MS)
        // A moment for the preview to deliver pictures and for detection to look at some.
        Thread.sleep(PREVIEW_MS)
        screenshot("viewfinder")
        compose.onNode(shutter).performClick()
        waitForDocument()
    }

    /** Blocks are not pages. When none was found, the corner editor opens first, as it should. */
    private fun waitForDocument() {
        val share = hasText("Share PDF")
        val apply = hasText("Apply") and isEnabled()
        compose.waitUntil(CAMERA_TIMEOUT_MS) {
            (compose.onAllNodes(share).fetchSemanticsNodes() + compose.onAllNodes(apply).fetchSemanticsNodes()).isNotEmpty()
        }
        if (compose.onAllNodes(apply).fetchSemanticsNodes().isNotEmpty()) compose.onNode(apply).performClick()
        compose.waitUntilExactlyOneExists(share, CAMERA_TIMEOUT_MS)
    }

    /** Empty until the first page has been processed: only then is there a document. */
    private fun pages(): List<Page> = runBlocking {
        val documents = access.repository().documents.first()
        if (documents.isEmpty()) return@runBlocking emptyList()
        access.repository().document(documents.single().id).first()!!.pages
    }

    @Test
    fun pagesAreScannedInARowThenAdjustedRetakenAndDeleted() {
        compose.waitUntilExactlyOneExists(hasContentDescription("Scan"), CAMERA_TIMEOUT_MS)
        compose.onNodeWithContentDescription("Scan").performClick()
        compose.waitUntilExactlyOneExists(shutter, CAMERA_TIMEOUT_MS)
        compose.onNodeWithText("Batch").performClick()
        for (count in 1..3) {
            compose.waitUntilExactlyOneExists(shutter, CAMERA_TIMEOUT_MS)
            compose.onNode(shutter).performClick()
            val done = if (count == 1) "Done, 1 page" else "Done, $count pages"
            compose.waitUntilExactlyOneExists(hasContentDescription(done), CAMERA_TIMEOUT_MS)
        }
        screenshot("batch")
        // Leaves at once, with pages still being processed. All of them must arrive.
        compose.onNodeWithContentDescription("Done, 3 pages").performClick()
        compose.waitUntil(CAMERA_TIMEOUT_MS) { pages().size == 3 }
        compose.waitUntilExactlyOneExists(hasContentDescription("Page 1 of 3"), CAMERA_TIMEOUT_MS)

        // Adjust the first page.
        val before = pages()
        compose.onNodeWithContentDescription("Page 1 of 3").assertIsDisplayed()
        compose.onAllNodesWithText("Crop").onFirst().performClick()
        compose.waitUntilExactlyOneExists(hasText("Apply") and isEnabled(), CAMERA_TIMEOUT_MS)
        compose.onNodeWithText("Whole photo").performClick()
        compose.onNodeWithTag("crop").performTouchInput {
            down(Offset(width * .06f, height * .06f))
            repeat(6) { moveBy(Offset(width * .02f, height * .02f)) }
        }
        compose.onNodeWithTag("loupe").assertIsDisplayed()
        screenshot("crop")
        compose.onNodeWithTag("crop").performTouchInput { up() }
        compose.onNodeWithText("Apply").performClick()
        compose.waitUntilExactlyOneExists(hasText("Share PDF"), CAMERA_TIMEOUT_MS)
        val adjusted = pages().first()
        assertThat(adjusted.id).isEqualTo(before.first().id)
        assertThat(adjusted.edit.outline.bottomRight).isEqualTo(NormPoint(1f, 1f))
        assertThat(adjusted.edit.outline.topLeft.x).isGreaterThan(.05f)
        assertThat(adjusted.image).isNotEqualTo(before.first().image)
        assertThat(adjusted.image.exists()).isTrue()

        // Clean it up and turn it, and give the other pages the same filter.
        compose.waitUntilExactlyOneExists(hasContentDescription("Page 1 of 3"), CAMERA_TIMEOUT_MS)
        compose.onAllNodesWithText("Enhance").onFirst().performClick()
        val apply = hasText("Apply") and isEnabled()
        compose.waitUntilExactlyOneExists(apply, CAMERA_TIMEOUT_MS)
        compose.onNodeWithText("B&W").performClick()
        compose.onNodeWithText("Apply to all 3 pages").performClick()
        compose.onNodeWithText("Rotate").performClick()
        compose.onNodeWithContentDescription("Turn right").performClick()
        compose.waitUntilExactlyOneExists(apply, CAMERA_TIMEOUT_MS)
        screenshot("enhance")
        compose.onNode(apply).performClick()
        compose.waitUntilExactlyOneExists(hasText("Share PDF"), CAMERA_TIMEOUT_MS)
        val enhanced = pages()
        assertThat(enhanced.map { it.edit.look.filter }.toSet()).containsExactly(PageFilter.BlackWhite)
        assertThat(enhanced.map { it.edit.quarterTurns }).containsExactly(1, 0, 0).inOrder()
        assertThat(enhanced.first().width).isEqualTo(adjusted.height)
        assertThat(enhanced.all { it.image.exists() && it.bilevel!!.exists() }).isTrue()
        screenshot("enhanced")
        val pdf = runBlocking { access.exporter().exportPdf(enhanced.first().documentId) }
        assertThat(Regex("/BitsPerComponent 1/Filter/FlateDecode").findAll(String(pdf.readBytes(), Charsets.ISO_8859_1)).count()).isEqualTo(3)
        checkPdf(pdf, pageCount = 3)

        // Take it again.
        compose.waitUntilExactlyOneExists(hasContentDescription("Options for page 1"), CAMERA_TIMEOUT_MS)
        compose.onNodeWithContentDescription("Options for page 1").performClick()
        compose.onNodeWithText("Retake").performClick()
        takePhoto()
        val retaken = pages()
        assertThat(retaken).hasSize(3)
        assertThat(retaken.first().id).isNotEqualTo(adjusted.id)
        assertThat(retaken.drop(1).map { it.id }).isEqualTo(before.drop(1).map { it.id })

        // And delete it.
        compose.waitUntilExactlyOneExists(hasContentDescription("Options for page 1"), CAMERA_TIMEOUT_MS)
        compose.onNodeWithContentDescription("Options for page 1").performClick()
        compose.onNodeWithText("Delete page").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(CAMERA_TIMEOUT_MS) { pages().map { it.id } == before.drop(1).map { it.id } }
    }

    @Test
    fun photosInOtherFormatsAreImportedUpright() = runBlocking {
        val folder = File(instrumentation.targetContext.cacheDir, "import-test").apply { mkdirs() }
        val picture = Bitmap.createBitmap(600, 900, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 90, 160)) }
        fun write(name: String, format: Bitmap.CompressFormat) =
            File(folder, name).also { file -> file.outputStream().use { picture.compress(format, 90, it) } }
        // Stored lying on its side, as phones do, with a note that it has to be turned.
        val turned = write("turned.jpg", Bitmap.CompressFormat.JPEG).also {
            ExifInterface(it).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, "${ExifInterface.ORIENTATION_ROTATE_90}")
                saveAttributes()
            }
        }
        @Suppress("DEPRECATION") // Its successors need API 30, and the format is the same.
        val webp = write("picture.webp", Bitmap.CompressFormat.WEBP)
        val photos = listOf(write("picture.png", Bitmap.CompressFormat.PNG), webp, turned).map(Uri::fromFile)

        val result = access.repository().startSession(null).importAll(photos, PageFilter.Magic) {}
        folder.deleteRecursively()
        assertThat(result.failed).isEqualTo(0)
        val pages = access.repository().document(result.documentId!!).first()!!.pages
        assertThat(pages.map { it.width < it.height }).containsExactly(true, true, false).inOrder()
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
    private fun checkPdf(file: File, pageCount: Int = 2) {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { pdf ->
                assertThat(pdf.pageCount).isEqualTo(pageCount)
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
