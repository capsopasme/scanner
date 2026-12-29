package com.capsopasme.scanner

import android.Manifest
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.core.net.toFile
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.capsopasme.scanner.core.data.ExportOptions
import com.capsopasme.scanner.core.data.PaperSize
import com.capsopasme.scanner.core.data.RestoreResult
import com.capsopasme.scanner.core.data.ScanOptions
import com.capsopasme.scanner.core.data.importAll
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Page
import com.capsopasme.scanner.core.model.PageFilter
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

    /** What a screen reader or a finger would have trouble with, on any screen a test comes across. */
    private val obstacles = ConcurrentHashMap.newKeySet<String>()

    /** The emulator's camera shows moving blocks, so photos are taken by hand here. */
    @Before
    fun setUp() = runBlocking {
        if (Build.VERSION.SDK_INT >= 34) compose.enableAccessibilityChecks(Obstacles.finder(obstacles::add))
        access.preferences().update { ScanOptions(autoCapture = false, batch = false) }
        deleteEverything()
        // Until then, the screen offers to bring them back.
        access.deletions().undoable.first { it == null }
        Unit
    }

    @After
    fun everyoneCanUseIt() = assertWithMessage(obstacles.joinToString("\n")).that(obstacles).isEmpty()

    @After
    fun deleteEverything() = runBlocking {
        access.deletions().deleteDocuments(access.repository().documents.first().map { it.id }.toSet())
        access.labels().folders.first().forEach { access.labels().deleteFolder(it.id) }
        access.labels().tags.first().forEach { access.labels().deleteTag(it.id) }
    }

    private val pageFolders get() = File(instrumentation.targetContext.filesDir, "pages").list().orEmpty().toSet()

    /** Keeps a picture for CI to upload. */
    private fun screenshot(name: String, waitUntilIdle: Boolean = true) {
        val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        if (waitUntilIdle) compose.waitForIdle()
        Thread.sleep(SETTLE_MS) // Until what was drawn has reached the display.
        val picture = instrumentation.uiAutomation.takeScreenshot() ?: return
        File(folder).mkdirs()
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun pressBack() {
        compose.waitForIdle()
        Thread.sleep(SETTLE_MS) // Until the window on top has the focus.
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        Thread.sleep(SETTLE_MS)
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
        val share = hasText("Share")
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
        compose.waitUntilExactlyOneExists(hasText("Share"), CAMERA_TIMEOUT_MS)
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
        compose.waitUntilExactlyOneExists(hasText("Share"), CAMERA_TIMEOUT_MS)
        val enhanced = pages()
        assertThat(enhanced.map { it.edit.look.filter }.toSet()).containsExactly(PageFilter.BlackWhite)
        // Now and then, the blocks look like text that is upside down, and a page has been turned already.
        val turned = before.mapIndexed { i, page -> (page.edit.quarterTurns + if (i == 0) 1 else 0) % 4 }
        assertThat(enhanced.map { it.edit.quarterTurns }).isEqualTo(turned)
        assertThat(enhanced.first().width).isEqualTo(adjusted.height)
        assertThat(enhanced.all { it.image.exists() && it.bilevel!!.exists() }).isTrue()
        screenshot("enhanced")
        val pdf = runBlocking { access.exporter().export(listOf(enhanced.first().documentId), ExportOptions()).single() }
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
        compose.waitUntil(CAMERA_TIMEOUT_MS) { pages().map { it.id } == before.drop(1).map { it.id } }
    }

    @Test
    fun aDocumentIsPutInOrderFiledFoundAndBroughtBack() {
        val folder = File(instrumentation.targetContext.cacheDir, "order-test").apply { mkdirs() }
        // Told apart by their shape.
        val photos = listOf(600 to 900, 900 to 600, 700 to 700).mapIndexed { i, (width, height) ->
            val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 90 + 40 * i, 160)) }
            val file = File(folder, "$i.png")
            file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            Uri.fromFile(file)
        }
        runBlocking { access.repository().startSession(null).importAll(photos, PageFilter.Original) {} }
        folder.deleteRecursively()
        val before = pages().map { it.id }
        assertThat(before).hasSize(3)
        val title = runBlocking { access.repository().documents.first().single().title }

        // The first page goes behind the third.
        compose.waitUntilExactlyOneExists(hasText(title), CAMERA_TIMEOUT_MS)
        compose.onNodeWithText(title).performClick()
        compose.waitUntilExactlyOneExists(hasContentDescription("Page overview"), CAMERA_TIMEOUT_MS)
        compose.onNodeWithContentDescription("Page overview").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("overview"), CAMERA_TIMEOUT_MS)
        compose.waitForIdle()
        val overview = compose.onNodeWithTag("overview")
        fun middle(description: String) = compose.onNodeWithContentDescription(description).fetchSemanticsNode().boundsInRoot.center -
            overview.fetchSemanticsNode().boundsInRoot.topLeft
        val from = middle("Page 1 of 3")
        val to = middle("Page 3 of 3")
        overview.performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveTo(from + Offset(3f, 3f))
        }
        for (step in 1..8) overview.performTouchInput { moveTo(from + (to - from) * (step / 8f)) }
        compose.waitForIdle()
        screenshot("overview")
        overview.performTouchInput { up() }
        val after = listOf(before[1], before[2], before[0])
        compose.waitUntil(CAMERA_TIMEOUT_MS) { pages().map { it.id } == after }

        // A name, a folder and a tag.
        compose.onNodeWithText(title).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("房租合同 Lease")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Move to folder").performClick()
        compose.waitUntilExactlyOneExists(hasText("New folder"), CAMERA_TIMEOUT_MS)
        // Back closes the question for a name, and leaves the sheet under it.
        compose.onNodeWithText("New folder").performClick()
        compose.waitUntilExactlyOneExists(hasSetTextAction(), CAMERA_TIMEOUT_MS)
        repeat(2) {
            // The first press may only have closed the keyboard.
            if (compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()) pressBack()
        }
        compose.waitUntilDoesNotExist(hasSetTextAction(), CAMERA_TIMEOUT_MS)
        compose.onNodeWithText("New folder").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Apartment")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntilExactlyOneExists(hasText("Apartment"), CAMERA_TIMEOUT_MS)
        screenshot("organized")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntilDoesNotExist(hasTestTag("overview"), CAMERA_TIMEOUT_MS)
        compose.onNodeWithContentDescription("Back").performClick()

        // Found by any part of its name.
        val search = hasSetTextAction()
        compose.waitUntilExactlyOneExists(search, CAMERA_TIMEOUT_MS)
        compose.onNode(search).performTextInput("lease 合同")
        compose.waitUntilExactlyOneExists(hasText("房租合同 Lease"), CAMERA_TIMEOUT_MS)
        compose.onNode(search).performTextReplacement("invoice")
        compose.waitUntilExactlyOneExists(hasText("No matching documents"), CAMERA_TIMEOUT_MS)
        compose.onNodeWithText("Show all documents").performClick()
        compose.waitUntilExactlyOneExists(hasText("房租合同 Lease"), CAMERA_TIMEOUT_MS)

        // Deleted by mistake, and brought back whole.
        compose.onNodeWithText("房租合同 Lease").performTouchInput { longClick() }
        compose.waitUntilExactlyOneExists(hasText("1 selected"), CAMERA_TIMEOUT_MS)
        screenshot("selection")
        compose.onNodeWithContentDescription("Delete").performClick()
        compose.waitUntilExactlyOneExists(hasText("Undo"), CAMERA_TIMEOUT_MS)
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntilExactlyOneExists(hasText("房租合同 Lease"), CAMERA_TIMEOUT_MS)
        assertThat(pages().map { it.id }).isEqualTo(after)
        assertThat(pages().all { it.image.exists() && it.original.exists() }).isTrue()
        assertThat(runBlocking { access.repository().documents.first().single().folder?.name }).isEqualTo("Apartment")
    }

    @Test
    fun textIsReadFoundAndCopied() {
        val folder = File(instrumentation.targetContext.cacheDir, "text-test").apply { mkdirs() }
        val picture = Bitmap.createBitmap(1240, 1754, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(250, 250, 247)) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(30, 30, 35)
            textSize = 54f
        }
        val lines = listOf("租房合同", "甲方每月支付租金一千二百元。", "The deposit is refunded in May.")
        lines.forEachIndexed { i, line -> Canvas(picture).drawText(line, 130f, 320f + i * 140, paint) }
        // Photographed upside down.
        val photo = File(folder, "page.png")
        val turned = Bitmap.createBitmap(picture, 0, 0, 1240, 1754, Matrix().apply { setRotate(180f) }, true)
        photo.outputStream().use { turned.compress(Bitmap.CompressFormat.PNG, 100, it) }
        runBlocking { access.repository().startSession(null).importAll(listOf(Uri.fromFile(photo)), PageFilter.Magic) {} }
        folder.deleteRecursively()
        val page = pages().single()
        assertThat(page.edit.quarterTurns).isEqualTo(2)

        // Read in the background.
        val text = runBlocking {
            withTimeout(CAMERA_TIMEOUT_MS) { access.texts().ofDocument(page.documentId).first { it.isNotEmpty() } }.getValue(page.id)
        }
        assertThat(text.lines.map { it.text }).isEqualTo(lines)
        checkThatTheTextIsInThePdf(page.documentId)

        // Found by a word in the middle of a sentence.
        val search = hasSetTextAction()
        compose.waitUntilExactlyOneExists(search, CAMERA_TIMEOUT_MS)
        compose.onNode(search).performTextInput("租金 deposit")
        val excerpt = hasText("p. 1:", substring = true)
        compose.waitUntilExactlyOneExists(excerpt, CAMERA_TIMEOUT_MS)
        screenshot("text-search")
        compose.onNode(excerpt).performClick()
        compose.waitUntilExactlyOneExists(hasText("“租金 deposit” · 1 of 2"), CAMERA_TIMEOUT_MS)
        screenshot("text-matches")

        // Selected on the page.
        compose.onNodeWithContentDescription("Page 1 of 1").performClick()
        compose.waitUntilExactlyOneExists(hasText("Copy text"), CAMERA_TIMEOUT_MS)
        compose.waitForIdle()
        val place = text.find(listOf("deposit")).single().single()
        compose.onNodeWithTag("page").performTouchInput {
            val fit = minOf((width - 32.dp.toPx()) / page.width, (height - 16.dp.toPx()) / page.height)
            val x = (place.topLeft.x + place.bottomRight.x) / 2 - .5f
            val y = (place.topLeft.y + place.bottomRight.y) / 2 - .5f
            longClick(Offset(centerX + x * page.width * fit, centerY + y * page.height * fit))
        }
        compose.waitUntilExactlyOneExists(hasText("Copy"), CAMERA_TIMEOUT_MS)
        screenshot("text-selection")
        compose.onNodeWithText("Copy").performClick()
        compose.waitForIdle()
        compose.runOnUiThread {
            val clipboard = compose.activity.getSystemService(ClipboardManager::class.java)
            assertThat(clipboard.primaryClip!!.getItemAt(0).text.toString()).isEqualTo("deposit")
        }
    }

    private fun checkThatTheTextIsInThePdf(documentId: String) {
        val pdf = runBlocking { access.exporter().export(listOf(documentId), ExportOptions(paper = PaperSize.A4)).single() }
        if (Build.VERSION.SDK_INT < 35) return
        assertThat(PdfText.read(pdf)).contains("甲方每月支付租金一千二百元。")
        val (left, top) = PdfText.find(pdf, "租金")
        // Drawn 6 characters in, in the second of the lines.
        assertThat(left).isWithin(.02f).of((130 + 6 * 54) / 1240f)
        assertThat(top).isWithin(.02f).of((460 - 50) / 1754f)
    }

    @Test
    fun pagesAreSavedAsPicturesAndEverythingSurvivesABackup() {
        val photo = File(instrumentation.targetContext.cacheDir, "photo.png")
        val picture = Bitmap.createBitmap(1800, 2400, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 90, 160)) }
        photo.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        runBlocking { access.repository().startSession(null).importAll(List(2) { Uri.fromFile(photo) }, PageFilter.BlackWhite) {} }
        photo.delete()
        val document = runBlocking { access.repository().documents.first().single() }

        // To the gallery, small.
        compose.waitUntilExactlyOneExists(hasText(document.title), CAMERA_TIMEOUT_MS)
        compose.onNodeWithText(document.title).performClick()
        compose.waitUntilExactlyOneExists(hasText("Share"), CAMERA_TIMEOUT_MS)
        compose.onNodeWithText("Share").performClick()
        compose.waitUntilExactlyOneExists(hasText("Share or save"), CAMERA_TIMEOUT_MS)
        compose.onNodeWithText("JPEG").performClick()
        compose.onNodeWithText("Small").performClick()
        screenshot("export")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntilDoesNotExist(hasText("Share or save"), CAMERA_TIMEOUT_MS)
        val pictures = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val resolver = instrumentation.targetContext.contentResolver
        val columns = arrayOf(MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.HEIGHT)
        // The pictures that CI keeps are in there as well.
        val ours = "${MediaStore.Images.Media.RELATIVE_PATH} = 'Pictures/Scanner/'"
        val saved = resolver.query(pictures, columns, ours, null, null)!!.use { rows ->
            generateSequence { if (rows.moveToNext()) rows.getString(0) to rows.getInt(1) else null }.toList()
        }
        resolver.delete(pictures, ours, null)
        assertThat(saved.map { it.first.takeLast(7) }).containsExactly(" 01.jpg", " 02.jpg")
        assertThat(saved.map { it.second }.toSet()).containsExactly(1640)

        // Into a backup, gone, and back again.
        val before = pages()
        val backup = Uri.fromFile(File(instrumentation.targetContext.cacheDir, "backup.zip"))
        runBlocking {
            access.backups().create(backup) {}
            access.deletions().deleteDocuments(setOf(document.id))
            assertThat(access.backups().restore(backup) {}).isEqualTo(RestoreResult(added = 1, alreadyHere = 0, damagedPages = 0))
        }
        backup.toFile().delete()
        val after = pages()
        assertThat(after).isEqualTo(before)
        assertThat(after.all { it.original.exists() && it.image.exists() && it.bilevel!!.exists() }).isTrue()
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
        checkPdf(runBlocking { access.exporter().export(listOf(document.id), ExportOptions()).single() })

        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntilExactlyOneExists(hasText("2 pages", substring = true), CAMERA_TIMEOUT_MS)
        screenshot("library")

        compose.onNodeWithText(document.title).performClick()
        compose.waitUntilExactlyOneExists(hasContentDescription("More options"), CAMERA_TIMEOUT_MS)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntilExactlyOneExists(hasText("Scan your first page"), CAMERA_TIMEOUT_MS)
        // Its photos go once it cannot be brought back any more.
        assertThat(pageFolders).hasSize(2)
        compose.waitUntil(CAMERA_TIMEOUT_MS) { pageFolders.isEmpty() }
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
