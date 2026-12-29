package com.capsopasme.scanner.feature.library

import android.app.Application
import android.net.Uri
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshots.Snapshot
import com.capsopasme.scanner.core.data.Deletion
import com.capsopasme.scanner.core.data.Deletions
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.data.Excerpt
import com.capsopasme.scanner.core.data.LabelRepository
import com.capsopasme.scanner.core.data.PageTexts
import com.capsopasme.scanner.core.data.SavedPage
import com.capsopasme.scanner.core.data.ScanOptions
import com.capsopasme.scanner.core.data.ScanPreferences
import com.capsopasme.scanner.core.data.ScanSession
import com.capsopasme.scanner.core.data.TextMatches
import com.capsopasme.scanner.core.model.Document
import com.capsopasme.scanner.core.model.DocumentSummary
import com.capsopasme.scanner.core.model.Folder
import com.capsopasme.scanner.core.model.Page
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.PageLook
import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.model.Tag
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LibraryViewModelTest {
    private val taxes = Folder("f1", "Taxes")
    private val home = Folder("f2", "Home")
    private val receipt = Tag("t1", "receipt")
    private val documents = MutableStateFlow(
        listOf(document("lease", home), document("bill", taxes, receipt), document("ticket", null, receipt), document("letter")),
    )
    private val labels = FakeLabels()
    private val deletions = FakeDeletions()
    private val repository = FakeRepository()
    private val texts = FakeTexts()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun document(id: String, folder: Folder? = null, vararg tags: Tag) =
        DocumentSummary(id, id, Instant.EPOCH, Instant.EPOCH, 1, File(id), folder, tags.toList())

    private fun TestScope.viewModel() = LibraryViewModel(repository, labels, deletions, texts, FakePreferences()).also { viewModel ->
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.state.collect {} }
    }

    private val LibraryViewModel.shown get() = state.value.documents!!.map { it.id }
    private val LibraryViewModel.selected get() = state.value.selection.map { it.id }

    private fun LibraryViewModel.type(text: String) {
        query.setTextAndPlaceCursorAtEnd(text)
        Snapshot.sendApplyNotifications()
    }

    @Test
    fun `search, folder and tags work together and are cleared together`() = runTest {
        val viewModel = viewModel()
        viewModel.toggleTag("t1")
        assertThat(viewModel.shown).containsExactly("bill", "ticket").inOrder()
        viewModel.toggleFolder("f1")
        assertThat(viewModel.shown).containsExactly("bill")
        viewModel.type("ticket")
        assertThat(viewModel.shown).isEmpty()
        assertThat(viewModel.state.value.totalCount).isEqualTo(4)
        viewModel.toggleFolder("f1")
        assertThat(viewModel.shown).containsExactly("ticket")
        viewModel.clearFilter()
        Snapshot.sendApplyNotifications()
        assertThat(viewModel.shown).hasSize(4)
        assertThat(viewModel.state.value.filter.isActive).isFalse()
    }

    @Test
    fun `choosing another folder replaces the first`() = runTest {
        val viewModel = viewModel()
        viewModel.toggleFolder("f1")
        viewModel.toggleFolder("f2")
        assertThat(viewModel.shown).containsExactly("lease")
    }

    @Test
    fun `a filter goes away with its folder or tag`() = runTest {
        val viewModel = viewModel()
        viewModel.toggleFolder("f1")
        viewModel.toggleTag("t1")
        labels.folders.value = listOf(home)
        assertThat(viewModel.shown).containsExactly("bill", "ticket").inOrder()
        labels.tags.value = emptyList()
        assertThat(viewModel.shown).hasSize(4)
    }

    @Test
    fun `only selected documents that can be seen are deleted`() = runTest {
        val viewModel = viewModel()
        viewModel.selectAll()
        assertThat(viewModel.selected).hasSize(4)
        viewModel.toggleSelected("ticket")
        viewModel.toggleTag("t1")
        assertThat(viewModel.selected).containsExactly("bill")
        viewModel.deleteSelected()
        assertThat(deletions.deleted).containsExactly(setOf("bill"))
        assertThat(viewModel.selected).isEmpty()
        // The rest is not selected behind the scenes either.
        viewModel.clearFilter()
        assertThat(viewModel.selected).isEmpty()
        viewModel.deleteSelected()
        assertThat(deletions.deleted).hasSize(1)
    }

    @Test
    fun `selected documents are moved and renamed`() = runTest {
        val viewModel = viewModel()
        viewModel.toggleSelected("lease")
        viewModel.toggleSelected("letter")
        viewModel.moveSelected("f1")
        viewModel.toggleSelected("bill")
        viewModel.moveSelected(null)
        viewModel.toggleSelected("bill")
        viewModel.moveSelectedToNew("Work")
        viewModel.toggleSelected("bill")
        viewModel.renameSelected("Invoice")
        assertThat(labels.changes).containsExactly("[lease, letter] in f1", "[bill] in null", "[bill] in new Work").inOrder()
        assertThat(repository.renamed).containsExactly("bill" to "Invoice")
        assertThat(viewModel.selected).isEmpty()
    }

    @Test
    fun `documents can be tagged further when the change hides them`() = runTest {
        val viewModel = viewModel()
        viewModel.toggleTag("t1")
        viewModel.selectAll()
        viewModel.startTagging()
        viewModel.setTag("t1", isSet = false)
        documents.update { all -> all.map { it.copy(tags = emptyList()) } }
        assertThat(viewModel.shown).isEmpty()
        assertThat(viewModel.state.value.tagging!!.map { it.id }).containsExactly("bill", "ticket")
        viewModel.setTag("t1", isSet = true)
        viewModel.setNewTag("2026")
        assertThat(labels.changes)
            .containsExactly("[bill, ticket] t1 false", "[bill, ticket] t1 true", "[bill, ticket] new 2026 true").inOrder()
        viewModel.stopTagging()
        assertThat(viewModel.state.value.tagging).isNull()
    }

    @Test
    fun `imported photos go into the folder that is shown`() = runTest {
        val viewModel = viewModel()
        viewModel.toggleFolder("f2")
        viewModel.import(listOf(Uri.EMPTY))
        assertThat(repository.target).isEqualTo("f2")
        assertThat((viewModel.import.value as ImportState.Finished).result.failed).isEqualTo(1)
    }

    @Test
    fun `words can be in the text or in the names, and nothing is missing before it was looked for`() = runTest {
        val lease = Excerpt("p", 1, "the rent")
        texts.matches["rent"] = MutableStateFlow(TextMatches(mapOf("rent" to setOf("lease", "letter")), mapOf("lease" to lease)))
        texts.matches["rent home"] = MutableStateFlow(TextMatches(mapOf("rent" to setOf("lease", "letter"), "home" to emptySet())))
        texts.matches["slow"] = MutableSharedFlow()
        val viewModel = viewModel()
        viewModel.type("rent")
        assertThat(viewModel.shown).containsExactly("lease", "letter").inOrder()
        assertThat(viewModel.state.value.excerpts).containsExactly("lease", lease)
        viewModel.type("rent home")
        assertThat(viewModel.shown).containsExactly("lease") // By its folder's name.
        viewModel.type("slow")
        assertThat(viewModel.shown).containsExactly("lease")
        assertThat(viewModel.state.value.filter.query).isEqualTo("rent home")
        texts.unreadCount.value = 7
        viewModel.type("")
        assertThat(viewModel.shown).hasSize(4)
        assertThat(viewModel.state.value.unreadCount).isEqualTo(7)
    }

    private class FakeTexts : PageTexts {
        val matches = mutableMapOf<String, Flow<TextMatches>>()
        override val unreadCount = MutableStateFlow(0)
        override fun ofDocument(documentId: String): Flow<Map<String, PageText>> = emptyFlow()
        override fun find(words: List<String>): Flow<TextMatches> = matches[words.joinToString(" ")] ?: flowOf(TextMatches())
        override fun setCameraOpen(isOpen: Boolean) = Unit
        override suspend fun readNow(documentIds: Set<String>, onProgress: (done: Int, total: Int) -> Unit) = Unit
        override suspend fun keepReading() = Unit
    }

    private inner class FakeLabels : LabelRepository {
        override val folders = MutableStateFlow(listOf(taxes, home))
        override val tags = MutableStateFlow(listOf(receipt))
        val changes = mutableListOf<String>()
        override suspend fun createFolder(name: String) = Folder("new $name", name)
        override suspend fun createTag(name: String) = Tag("new $name", name)
        override suspend fun renameFolder(folderId: String, name: String) = true
        override suspend fun renameTag(tagId: String, name: String) = true
        override suspend fun deleteFolder(folderId: String) = Unit
        override suspend fun deleteTag(tagId: String) = Unit
        override suspend fun setFolder(documentIds: Set<String>, folderId: String?) {
            changes += "$documentIds in $folderId"
        }
        override suspend fun setTag(documentIds: Set<String>, tagId: String, isSet: Boolean) {
            changes += "$documentIds $tagId $isSet"
        }
    }

    private class FakeDeletions : Deletions {
        val deleted = mutableListOf<Set<String>>()
        override val undoable = MutableStateFlow<Deletion?>(null)
        override suspend fun deletePage(pageId: String) = Unit
        override suspend fun deleteDocuments(documentIds: Set<String>) {
            deleted += documentIds
        }
        override suspend fun undo(deletion: Deletion) = Unit
        override suspend fun finishNow() = Unit
        override suspend fun finishLeftovers() = Unit
    }

    private class FakePreferences : ScanPreferences {
        override val options = MutableStateFlow(ScanOptions())
        override suspend fun update(change: (ScanOptions) -> ScanOptions) = options.update(change)
    }

    private object NoSession : ScanSession {
        override suspend fun add(photo: File, liveOutline: Quad?, filter: PageFilter): SavedPage = error("Not used")
        override suspend fun import(photo: Uri, filter: PageFilter): SavedPage = throw IOException("unreadable")
    }

    private inner class FakeRepository : DocumentRepository {
        val renamed = mutableListOf<Pair<String, String>>()
        var target: String? = null
        override val documents get() = this@LibraryViewModelTest.documents
        override fun startSession(documentId: String?, folderId: String?): ScanSession {
            target = folderId
            return NoSession
        }
        override suspend fun rename(documentId: String, title: String) {
            renamed += documentId to title
        }
        override fun document(id: String): Flow<Document?> = emptyFlow()
        override suspend fun page(pageId: String): Page? = null
        override suspend fun reorderPages(documentId: String, pageIds: List<String>) = Unit
        override suspend fun replacePage(pageId: String, photo: File, liveOutline: Quad?): SavedPage = error("Not used")
        override suspend fun setOutline(pageId: String, outline: Quad) = Unit
        override suspend fun setEdit(pageId: String, edit: PageEdit) = Unit
        override suspend fun setLook(documentId: String, look: PageLook, onProgress: (Int, Int) -> Unit) = Unit
        override suspend fun findOutline(pageId: String): Quad? = null
        override suspend fun cleanUp() = Unit
    }
}
