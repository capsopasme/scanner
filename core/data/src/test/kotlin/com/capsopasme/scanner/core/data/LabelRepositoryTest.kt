package com.capsopasme.scanner.core.data

import android.app.Application
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LabelRepositoryTest {
    private lateinit var database: ScannerDatabase
    private lateinit var labels: DefaultLabelRepository
    private val files = PageFiles(File("pages"), File("captures"))

    @Before
    fun setUp() = runBlocking<Unit> {
        database = Room.inMemoryDatabaseBuilder<ScannerDatabase>(ApplicationProvider.getApplicationContext<Application>())
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        labels = DefaultLabelRepository(database.labels())
        for (id in listOf("a", "b", "c")) database.documents().insert(DocumentEntity(id, id, 0, 0))
    }

    @After
    fun tearDown() = database.close()

    private suspend fun folderOf(id: String) = database.documents().get(id)!!.toDocument(files).folder?.name
    private suspend fun tagsOf(id: String) = database.documents().get(id)!!.toDocument(files).tags.map { it.name }

    @Test
    fun `documents are moved into folders and out again`() = runBlocking<Unit> {
        val work = labels.createFolder(" Work ")
        val home = labels.createFolder("Home")
        assertThat(labels.folders.first()).containsExactly(home, work).inOrder()
        labels.setFolder(setOf("a", "b"), work.id)
        labels.setFolder(setOf("b"), home.id)
        assertThat(listOf("a", "b", "c").map { folderOf(it) }).containsExactly("Work", "Home", null).inOrder()
        labels.setFolder(setOf("a"), null)
        assertThat(folderOf("a")).isNull()
    }

    @Test
    fun `documents have any number of tags`() = runBlocking<Unit> {
        val tax = labels.createTag("tax")
        val year = labels.createTag("2026")
        labels.setTag(setOf("a", "b"), tax.id, isSet = true)
        labels.setTag(setOf("a"), year.id, isSet = true)
        // Setting it twice is not an error: some of the chosen documents may have it already.
        labels.setTag(setOf("a", "c"), tax.id, isSet = true)
        assertThat(tagsOf("a")).containsExactly("tax", "2026")
        assertThat(tagsOf("c")).containsExactly("tax")
        labels.setTag(setOf("a", "b"), tax.id, isSet = false)
        assertThat(tagsOf("a")).containsExactly("2026")
        val row = database.documents().observeAll().first().single { it.document.id == "a" }
        assertThat(row.tags.map { it.name }).containsExactly("2026")
    }

    @Test
    fun `there is one label for each name`() = runBlocking<Unit> {
        val folder = labels.createFolder("Work")
        assertThat(labels.createFolder("work")).isEqualTo(folder)
        // Folders and tags do not get in each other's way.
        assertThat(labels.createTag("Work").id).isNotEqualTo(folder.id)
        val made = List(8) { async(Dispatchers.Default) { labels.createTag("合同") } }.awaitAll()
        assertThat(made.toSet()).hasSize(1)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { labels.createTag("  ") } }
    }

    @Test
    fun `renaming keeps the documents and refuses a name that is taken`() = runBlocking<Unit> {
        val work = labels.createFolder("Work")
        val home = labels.createFolder("Home")
        labels.setFolder(setOf("a"), work.id)
        assertThat(labels.renameFolder(work.id, "HOME")).isFalse()
        assertThat(labels.renameFolder(work.id, "WORK")).isTrue()
        assertThat(labels.renameFolder(work.id, "Office")).isTrue()
        assertThat(folderOf("a")).isEqualTo("Office")
        assertThat(labels.folders.first().map { it.name }).containsExactly("Home", "Office").inOrder()

        val tax = labels.createTag("tax")
        labels.createTag("bills")
        assertThat(labels.renameTag(tax.id, "Bills")).isFalse()
        assertThat(labels.renameTag(tax.id, "taxes")).isTrue()
        assertThat(home.name).isEqualTo("Home")
    }

    @Test
    fun `deleting a label keeps its documents`() = runBlocking<Unit> {
        val work = labels.createFolder("Work")
        val tax = labels.createTag("tax")
        labels.setFolder(setOf("a"), work.id)
        labels.setTag(setOf("a", "b"), tax.id, isSet = true)
        labels.deleteFolder(work.id)
        labels.deleteTag(tax.id)
        assertThat(labels.folders.first()).isEmpty()
        assertThat(labels.tags.first()).isEmpty()
        assertThat(folderOf("a")).isNull()
        assertThat(tagsOf("b")).isEmpty()
        assertThat(database.documents().observeAll().first()).hasSize(3)
    }

    @Test
    fun `labels hide and come back with their documents`() = runBlocking<Unit> {
        val work = labels.createFolder("Work")
        labels.setFolder(setOf("a"), work.id)
        database.deletions().markDocuments(listOf("a"), 1)
        labels.deleteFolder(work.id)
        database.deletions().markDocuments(listOf("a"), null)
        // The folder is gone in the meantime, so the document is simply in none.
        assertThat(folderOf("a")).isNull()
    }
}
