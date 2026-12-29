package com.capsopasme.scanner.feature.library

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import com.capsopasme.scanner.core.data.Deletion
import com.capsopasme.scanner.core.data.Excerpt
import com.capsopasme.scanner.core.model.Document
import com.capsopasme.scanner.core.model.DocumentSummary
import com.capsopasme.scanner.core.model.Folder
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Page
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.model.Tag
import com.capsopasme.scanner.core.model.TextLine
import com.capsopasme.scanner.core.model.searchWords
import com.capsopasme.scanner.core.ui.ScannerTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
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

    @Composable
    private fun Library(
        state: LibraryUiState,
        actions: LibraryActions = LibraryActions(),
        import: ImportState.Running? = null,
        undoable: Deletion? = null,
    ) = LibraryContent(state, remember { TextFieldState(state.filter.query) }, import, undoable, actions)

    @Composable
    private fun Document(
        document: Document,
        actions: DocumentActions = DocumentActions(),
        isExporting: Boolean = false,
        undoable: Deletion? = null,
        texts: Map<String, PageText> = emptyMap(),
        query: String? = null,
    ) = DocumentContent(
        DocumentUiState(
            document, folders, tags, export = if (isExporting) ExportState.Running else ExportState.Idle, texts = texts, query = query,
            hits = findInDocument(document.pages, texts, searchWords(query.orEmpty())),
        ),
        undoable, actions,
    )

    /** A line at the height where the drawn pages have one. */
    private fun text(vararg lines: Pair<Float, String>) = PageText(
        lines.map { (y, text) ->
            val box = Quad(NormPoint(.1f, y), NormPoint(.9f, y), NormPoint(.9f, y + .02f), NormPoint(.1f, y + .02f))
            TextLine(text, box, List(text.length + 1) { it / text.length.toFloat() })
        },
    )

    private val folders = listOf(Folder("f1", "Apartment"), Folder("f2", "Taxes"))
    private val tags = listOf(Tag("t1", "2026"), Tag("t2", "receipt"), Tag("t3", "to sign"))

    /** With everything that is open on top, such as menus and sheets. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun shootScreen(name: String) {
        compose.waitForIdle()
        captureScreenRoboImage("${System.getProperty("roborazzi.output.dir")}/$name.png")
    }

    private val english = listOf("Rental agreement", "Lab report, spring term", "Receipt", "Certificate", "Meeting notes")
    private val chinese = listOf("租房合同", "实验报告 第三次修改稿（最终版）", "购物小票", "获奖证书", "扫描 12月28日 14:30")

    @Test
    fun library() {
        val documents = documents(english)
        shoot("library_light") { Library(LibraryUiState(documents, documents.size)) }
    }

    @Test
    @Config(qualifiers = "+zh")
    fun libraryInChineseAndDark() {
        val documents = documents(chinese)
        shoot("library_dark_zh", dark = true) { Library(LibraryUiState(documents, documents.size)) }
    }

    @Test
    fun importing() {
        val documents = documents(english.take(3))
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ScannerTheme(darkTheme = false) { Library(LibraryUiState(documents, documents.size), import = ImportState.Running(3, 12)) }
        }
        compose.mainClock.advanceTimeBy(600)
        compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/library_importing.png")
    }

    @Test
    @Config(qualifiers = "+zh")
    fun emptyInChinese() = shoot("library_empty_zh") { Library(LibraryUiState(emptyList())) }

    @Test
    fun emptyInTheDark() = shoot("library_empty_dark", dark = true) { Library(LibraryUiState(emptyList())) }

    @Test
    fun everyButtonHasANameForScreenReaders() {
        val documents = documents(english.take(2))
        var isDocumentOpen by mutableStateOf(false)
        compose.setContent {
            ScannerTheme {
                if (isDocumentOpen) {
                    Document(remember { document("Contract") })
                } else {
                    Library(LibraryUiState(documents, documents.size))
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
                Document(
                    document,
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
        assertThat(used).containsExactly("adjust 2", "enhance 2", "retake 1", "delete 1").inOrder()
    }

    @Test
    fun pagesArrivingLateDoNotMoveANewDocumentButAddedOnesAreShown() {
        val full = document("Contract", pageCount = 6)
        var shown by mutableStateOf(full.copy(pages = full.pages.take(1)))
        val restoration = StateRestorationTester(compose)
        restoration.setContent { ScannerTheme { Document(shown) } }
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
        shoot("document_zh") { Document(document) }
    }

    @Test
    fun documentWhileExporting() {
        val document = document("Rental agreement")
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ScannerTheme(darkTheme = true) { Document(document, isExporting = true) }
        }
        compose.mainClock.advanceTimeBy(600)
        compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/document_exporting_dark.png")
    }

    private fun sorted(): List<DocumentSummary> {
        val documents = documents(english)
        return listOf(
            documents[0].copy(folder = folders[0], tags = listOf(tags[2])),
            documents[1],
            documents[2].copy(folder = folders[1], tags = tags.take(2)),
            documents[3].copy(tags = listOf(tags[0])),
            documents[4],
        )
    }

    @Test
    fun libraryWithFoldersAndTags() {
        val documents = sorted()
        shoot("library_labels") { Library(LibraryUiState(documents, documents.size, folders, tags)) }
    }

    @Test
    fun searchResults() {
        val documents = sorted()
        val filter = DocumentFilter("re", tagIds = setOf("t1"))
        shoot("library_search", dark = true) {
            Library(LibraryUiState(documents.matching(filter), documents.size, folders, tags, filter))
        }
    }

    @Test
    fun searchStaysOnTopAndShowsResultsFromTheStart() {
        val documents = sorted() + documents(List(20) { "Letter $it" }).map { it.copy(id = "letter ${it.id}") }
        val query = TextFieldState()
        compose.setContent {
            ScannerTheme(darkTheme = false) {
                val filter = DocumentFilter(query.text.toString())
                LibraryContent(
                    LibraryUiState(documents.matching(filter), documents.size, folders, tags, filter), query, null, null, LibraryActions(),
                )
            }
        }
        compose.onNodeWithText("Rental agreement").performTouchInput { swipeUp(startY = 0f, endY = -1_200f) }
        compose.waitForIdle()
        compose.onNodeWithText("Rental agreement").assertDoesNotExist()
        compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/library_scrolled.png")

        // One letter after the other, as it is typed. The field must keep its focus.
        compose.onNode(hasSetTextAction()).performClick()
        for (letter in "letter") compose.onNode(hasSetTextAction()).assertIsFocused().performTextInput("$letter")
        assertThat(query.text.toString()).isEqualTo("letter")
        compose.onNodeWithText("Letter 0").assertIsDisplayed()
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithText("Rental agreement").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertIsDisplayed()
    }

    @Test
    fun nothingFoundCanBeUndone() {
        var isCleared = false
        val filter = DocumentFilter("xyz")
        shoot("library_nothing") {
            Library(LibraryUiState(emptyList(), 5, folders, tags, filter), LibraryActions(onClearFilter = { isCleared = true }))
        }
        compose.onNodeWithText("Show all documents").performClick()
        assertThat(isCleared).isTrue()
    }

    @Test
    fun aFilterCanBeClearedAfterTheLastDocumentIsGone() {
        var filter by mutableStateOf(DocumentFilter(folderId = "f2"))
        shoot("library_empty_folders") {
            Library(LibraryUiState(emptyList(), 0, folders, tags, filter), LibraryActions(onClearFilter = { filter = DocumentFilter() }))
        }
        compose.onNodeWithText("Show all documents").performClick()
        compose.onNodeWithText("Scan your first page").assertIsDisplayed()
        compose.onNodeWithText("Taxes").assertIsDisplayed()
    }

    @Test
    fun anEmptyFolderIsWhereNewScansGo() {
        shoot("library_folder_empty") { Library(LibraryUiState(emptyList(), 5, folders, tags, DocumentFilter(folderId = "f2"))) }
        compose.onNodeWithContentDescription("Scan to “Taxes”").assertIsDisplayed()
    }

    @Test
    fun selecting() {
        val documents = sorted()
        val used = mutableListOf<String>()
        shoot("library_selection") {
            Library(
                LibraryUiState(documents, documents.size, folders, tags, selection = documents.take(2)),
                LibraryActions(
                    onToggleSelected = { used += "toggle $it" },
                    onOpen = { used += "open $it" },
                    onDeleteSelected = { used += "delete" },
                    onMoveSelected = { used += "move $it" },
                ),
            )
        }
        compose.onNodeWithText("Receipt").performClick()
        compose.onNodeWithContentDescription("Move to folder").performClick()
        shootScreen("folder_sheet")
        compose.onAllNodesWithText("Taxes").onLast().performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Delete").performClick()
        assertThat(used).containsExactly("toggle 2", "move f2", "delete").inOrder()
    }

    @Test
    fun holdingADocumentSelectsIt() {
        val documents = sorted()
        val used = mutableListOf<String>()
        compose.setContent {
            ScannerTheme {
                Library(
                    LibraryUiState(documents, documents.size, folders, tags),
                    LibraryActions(onToggleSelected = { used += "toggle $it" }, onOpen = { used += "open $it" }),
                )
            }
        }
        compose.onNodeWithText("Receipt").performTouchInput { longClick() }
        compose.onNodeWithText("Receipt").performClick()
        assertThat(used).containsExactly("toggle 2", "open 2").inOrder()
    }

    @Test
    fun theKeyboardMakesRoomForTheSelection() {
        val documents = sorted()
        var selection by mutableStateOf(emptyList<DocumentSummary>())
        compose.setContent {
            ScannerTheme { Library(LibraryUiState(documents, documents.size, folders, tags, selection = selection)) }
        }
        compose.onNode(hasSetTextAction()).performClick()
        compose.onNode(hasSetTextAction()).assertIsFocused()
        selection = documents.take(1)
        compose.onNode(hasSetTextAction()).assertIsNotFocused()
    }

    @Test
    fun tagsShowWhoHasThem() {
        val documents = sorted()
        val used = mutableListOf<String>()
        compose.setContent {
            ScannerTheme(darkTheme = false) {
                Library(
                    // Not shown any more, but still being tagged.
                    LibraryUiState(emptyList(), documents.size, folders, tags, DocumentFilter("x"), tagging = documents.slice(2..3)),
                    LibraryActions(onSetTag = { id, isSet -> used += "$id $isSet" }, onSetNewTag = { used += "new $it" }),
                )
            }
        }
        shootScreen("tag_sheet")
        // All have it, some have it, none has it.
        for (tag in listOf("2026", "receipt", "to sign")) compose.onNodeWithText(tag).performClick()
        compose.onNodeWithText("New tag").performClick()
        compose.onNodeWithText("Name").performTextInput(" Receipt ")
        shootScreen("name_taken")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithText(" Receipt ").performTextReplacement("Warranty ")
        compose.onNodeWithText("Save").performClick()
        assertThat(used).containsExactly("t1 false", "t2 true", "t3 true", "new Warranty").inOrder()
    }

    @Test
    fun foldersAndTags() {
        val renamed = mutableListOf<String>()
        shoot("labels") {
            LabelsContent(
                LabelsUiState(folders, tags, mapOf("f1" to 1, "t1" to 12)), {}, {}, {},
                onRename = { label, name -> renamed += "${label.id} $name" }, onDelete = { renamed += "delete ${it.id}" },
            )
        }
        compose.onNodeWithContentDescription("Options for “Taxes”").performClick()
        compose.onNodeWithText("Rename").performClick()
        compose.onNode(hasSetTextAction() and hasText("Taxes")).performTextReplacement("taxes 2026")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithContentDescription("Options for “receipt”").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete the tag “receipt”?").assertIsDisplayed()
        compose.onNodeWithText("Delete").performClick()
        assertThat(renamed).containsExactly("f2 taxes 2026", "delete t2").inOrder()
    }

    @Test
    @Config(qualifiers = "+zh")
    fun noFoldersAndTagsInChinese() =
        shoot("labels_empty_zh", dark = true) { LabelsContent(LabelsUiState(), {}, {}, {}, { _, _ -> }, {}) }

    @Test
    fun undoing() {
        val documents = sorted()
        var undone: Deletion? = null
        var undoable by mutableStateOf<Deletion?>(Deletion.OfDocuments(setOf("9"), "Old contract"))
        shoot("library_undo") {
            Library(
                LibraryUiState(documents, documents.size, folders, tags), LibraryActions(onUndo = { undone = it }), undoable = undoable,
            )
        }
        compose.onNodeWithText("Undo").performClick()
        assertThat(undone).isEqualTo(undoable)
        undoable = Deletion.OfDocuments(setOf("8", "9"), "Old contract")
        compose.onNodeWithText("Deleted 2 documents").assertIsDisplayed()
        undoable = null
        compose.waitForIdle()
        compose.onNodeWithText("Undo").assertDoesNotExist()
    }

    @Test
    fun documentWithFolderTagsAndAPageToBringBack() {
        val document = document("Rental agreement").copy(folder = folders[0], tags = tags.drop(1))
        val used = mutableListOf<String>()
        shoot("document_labels") {
            Document(
                document,
                DocumentActions(onRename = { used += "rename $it" }, onDelete = { used += "delete" }, onUndo = { used += "undo" }),
                undoable = Deletion.OfPage("x", 2),
            )
        }
        compose.onNodeWithText("Undo").performClick()
        compose.onNodeWithText("Rental agreement").performClick()
        shootScreen("rename")
        compose.onNode(hasSetTextAction()).performTextReplacement("Lease")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithContentDescription("More options").performClick()
        shootScreen("document_menu")
        compose.onNodeWithText("Delete").performClick()
        assertThat(used).containsExactly("undo", "rename Lease", "delete").inOrder()
    }


    @Test
    fun pagesAreDraggedToTheirNewPlaces() {
        var shown by mutableStateOf(document("Contract", pageCount = 30))
        val orders = mutableListOf<List<String>>()
        compose.setContent {
            ScannerTheme(darkTheme = false) { Document(shown, DocumentActions(onReorder = { orders += it })) }
        }
        compose.onNodeWithContentDescription("Page overview").performClick()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/overview.png")
        val overview = compose.onNodeWithTag("overview")
        fun center(description: String) =
            compose.onNodeWithContentDescription(description).fetchSemanticsNode().boundsInRoot.center -
                overview.fetchSemanticsNode().boundsInRoot.topLeft
        val from = center("Page 2 of 30")
        val to = center("Page 6 of 30")
        overview.performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveTo(from + Offset(4f, 4f))
        }
        compose.waitForIdle()
        for (step in 1..10) overview.performTouchInput { moveTo(from + (to - from) * (step / 10f)) }
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(400)
        compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/overview_dragging.png")
        // A page arrives from the camera in the middle of this. It must not be lost.
        shown = shown.copy(pages = shown.pages + shown.pages.first().copy(id = "new"))
        compose.mainClock.advanceTimeBy(100)
        overview.performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val expected = listOf(0, 2, 3, 4, 5, 1).map(Int::toString) + (6..29).map(Int::toString) + "new"
        assertThat(orders).containsExactly(expected)
        // Letting go is not a tap: the overview is still there.
        overview.assertExists()

        // To the bottom edge, where it scrolls on to the end.
        orders.clear()
        val first = center("Page 1 of 31")
        overview.performTouchInput {
            down(first)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveTo(first + Offset(0f, 10f))
        }
        compose.mainClock.autoAdvance = false
        overview.performTouchInput { moveTo(Offset(first.x, height - 200f)) }
        compose.mainClock.advanceTimeBy(6_000)
        overview.performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertThat(orders.single().indexOf("0")).isAtLeast(25)
        assertThat(orders.single().toSet()).isEqualTo(expected.toSet())
    }

    @Test
    fun pagesAreMovedWithoutDraggingAndATapOpensThem() {
        val document = document("Contract", pageCount = 12)
        val orders = mutableListOf<List<String>>()
        compose.setContent { ScannerTheme { Document(document, DocumentActions(onReorder = { orders += it })) } }
        compose.onNodeWithContentDescription("Page overview").performClick()
        val second = compose.onNodeWithContentDescription("Page 2 of 12").fetchSemanticsNode()
        val actions = second.config[SemanticsActions.CustomActions]
        assertThat(actions.map { it.label }).containsExactly("Move earlier", "Move later").inOrder()
        compose.runOnIdle { actions.first().action() }
        assertThat(orders.single().take(3)).containsExactly("1", "0", "2").inOrder()

        compose.onNodeWithContentDescription("Page 5 of 12").performClick()
        compose.onNodeWithTag("overview").assertDoesNotExist()
        compose.onNodeWithContentDescription("Page 5 of 12").assertIsDisplayed()
        compose.onNodeWithText("5").assertIsDisplayed()
    }

    @Test
    fun resultsShowWhereTheTextWasFound() {
        val documents = sorted().take(3)
        val filter = DocumentFilter("rent")
        val excerpts = mapOf(
            "0" to Excerpt("p", 2, "…the monthly rent is 1250 euros, due on the first of each month…"),
            "2" to Excerpt("q", 11, "Car Rental, 3 days"),
        )
        val opened = mutableListOf<String>()
        shoot("library_text_search") {
            Library(
                LibraryUiState(documents, documents.size, folders, tags, filter, excerpts = excerpts, unreadCount = 4),
                LibraryActions(onOpen = { opened += it }),
            )
        }
        compose.onNodeWithText("p. 11: Car Rental, 3 days").performClick()
        assertThat(opened).containsExactly("2")
        compose.onNodeWithText("The text on 4 pages is still being read.").assertExists()
    }

    @Test
    fun matchesAreShownInTheDocumentOneAfterTheOther() {
        val texts = mapOf(
            "0" to text(.2f to "nothing of interest"),
            "1" to text(.16f to "The rent is due", .75f to "without RENT or"),
            "2" to text(.4f to "current"),
        )
        val used = mutableListOf<String>()
        shoot("document_matches") {
            Document(
                document("Lease"), DocumentActions(onOpenPage = { used += "open $it" }, onCloseSearch = { used += "close" }),
                texts = texts, query = "rent",
            )
        }
        compose.onNodeWithText("“rent” · 1 of 3").assertIsDisplayed()
        compose.onNodeWithContentDescription("Page 2 of 3").assertIsDisplayed()
        compose.onNodeWithContentDescription("Next match").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("“rent” · 2 of 3").assertIsDisplayed()
        compose.onRoot().captureRoboImage("${System.getProperty("roborazzi.output.dir")}/document_second_match.png")
        repeat(2) { compose.onNodeWithContentDescription("Next match").performClick() }
        compose.onNodeWithText("“rent” · 1 of 3").assertIsDisplayed()
        compose.onNodeWithContentDescription("Previous match").performClick()
        compose.onNodeWithText("“rent” · 3 of 3").assertIsDisplayed()
        compose.onNodeWithContentDescription("Page 3 of 3").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Stop showing matches").performClick()
        assertThat(used).containsExactly("open 2", "close").inOrder()
    }

    @Test
    fun allTextIsCopiedInTheOrderOfThePages() {
        val copied = mutableListOf<Pair<String, Int>>()
        val document = document("Lease", pageCount = 4)
        compose.setContent {
            ScannerTheme {
                Document(
                    document, DocumentActions(onCopyText = { text, unread -> copied += text to unread }),
                    texts = mapOf("2" to text(.1f to "c", .2f to "d"), "0" to text(.1f to "a"), "1" to PageText.Empty),
                )
            }
        }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Copy all text").performClick()
        assertThat(copied).containsExactly("a\n\nc\nd" to 1)
    }
}
