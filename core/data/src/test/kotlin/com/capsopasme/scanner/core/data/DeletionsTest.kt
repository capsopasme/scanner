package com.capsopasme.scanner.core.data

import android.app.Application
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class DeletionsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var database: ScannerDatabase
    private lateinit var files: PageFiles
    private var undoMillis = 60_000L
    private val start = Instant.parse("2026-12-29T08:00:00Z")
    private val clock = Clock.fixed(start, ZoneOffset.UTC)
    private val later = Clock.offset(clock, Duration.ofSeconds(1))

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder<ScannerDatabase>(ApplicationProvider.getApplicationContext<Application>())
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        files = PageFiles(File(folder.root, "pages"), File(folder.root, "captures"))
    }

    @After
    fun tearDown() = database.close()

    /** As after a start of the app. */
    private fun deletions(clock: Clock = this.clock) =
        DefaultDeletions(database.deletions(), files, { undoMillis }, clock, CoroutineScope(Dispatchers.Default), Dispatchers.IO)

    /** A document with pages called "a0", "a1" and so on, each with a file. */
    private suspend fun document(id: String, pageCount: Int, updatedAt: Long = 0) {
        for (i in 0 until pageCount) {
            val page = PageEntity("$id$i", id, 0, "0,0;1,0;1,1;0,1", 210, 297, updatedAt)
            database.documents().append(page, if (i == 0) DocumentEntity(id, "Title $id", updatedAt, updatedAt) else null)
            files.original(page.id).apply { parentFile!!.mkdirs(); writeText(page.id) }
        }
    }

    private suspend fun shown() = database.documents().observeAll().first().associate { it.document.id to it.pageCount }
    private suspend fun pages(id: String) = database.documents().get(id)!!.toDocument(files).pages.map { it.id }
    private fun stored() = File(folder.root, "pages").list().orEmpty().toList()
    private suspend fun eventually(condition: suspend () -> Boolean) = withTimeout(5_000) { while (!condition()) delay(5) }

    @Test
    fun `a deleted page is hidden, and comes back to its place`() = runBlocking<Unit> {
        document("a", 3)
        val deletions = deletions()
        deletions.deletePage("a1")
        assertThat(pages("a")).containsExactly("a0", "a2").inOrder()
        assertThat(shown()).containsExactly("a", 2)
        assertThat(database.documents().page("a1")).isNull()
        assertThat(stored()).hasSize(3)

        val deletion = deletions.undoable.value!!
        assertThat(deletion).isEqualTo(Deletion.OfPage("a1", number = 2))
        deletions.undo(deletion)
        assertThat(deletions.undoable.value).isNull()
        assertThat(pages("a")).containsExactly("a0", "a1", "a2").inOrder()
    }

    @Test
    fun `it comes back to its place even if the others were moved around it`() = runBlocking<Unit> {
        document("a", 4)
        val deletions = deletions()
        deletions.deletePage("a1")
        database.documents().reorder("a", listOf("a3", "a2", "a0"), 1)
        deletions.undo(deletions.undoable.value!!)
        assertThat(pages("a")).containsExactly("a3", "a1", "a2", "a0").inOrder()
    }

    @Test
    fun `deleting the last page hides the document, and undoing shows both`() = runBlocking<Unit> {
        document("a", 2)
        val deletions = deletions()
        deletions.deletePage("a0")
        deletions.deletePage("a1")
        assertThat(shown()).isEmpty()
        assertThat(deletions.undoable.value).isEqualTo(Deletion.OfDocuments(setOf("a"), "Title a"))
        deletions.undo(deletions.undoable.value!!)
        // The first page was final once the second one was deleted.
        assertThat(pages("a")).containsExactly("a1")
        assertThat(stored()).containsExactly("a1")
    }

    @Test
    fun `several documents go and come back together`() = runBlocking<Unit> {
        document("a", 2, updatedAt = 1)
        document("b", 1, updatedAt = 3)
        document("c", 1, updatedAt = 2)
        val deletions = deletions()
        deletions.deleteDocuments(setOf("a", "b", "missing"))
        assertThat(shown()).containsExactly("c", 1)
        assertThat(deletions.undoable.value).isEqualTo(Deletion.OfDocuments(setOf("a", "b"), "Title b"))
        deletions.undo(deletions.undoable.value!!)
        assertThat(shown()).containsExactly("a", 2, "b", 1, "c", 1)
        assertThat(stored()).hasSize(4)
    }

    @Test
    fun `after a while photos are removed for good`() = runBlocking<Unit> {
        document("a", 2)
        document("b", 1)
        undoMillis = 30
        val deletions = deletions()
        deletions.deleteDocuments(setOf("a"))
        val deletion = deletions.undoable.value
        eventually { stored() == listOf("b0") }
        assertThat(deletions.undoable.value).isNull()
        assertThat(database.documents().pageIds()).containsExactly("b0")
        // Too late, and harmless.
        if (deletion != null) deletions.undo(deletion)
        assertThat(shown()).containsExactly("b", 1)
    }

    @Test
    fun `a new deletion makes the one before it final`() = runBlocking<Unit> {
        document("a", 1)
        document("b", 1)
        val deletions = deletions()
        deletions.deleteDocuments(setOf("a"))
        val first = deletions.undoable.value!!
        deletions.deleteDocuments(setOf("b"))
        assertThat(stored()).containsExactly("b0")
        deletions.undo(first)
        assertThat(shown()).isEmpty()
        deletions.undo(deletions.undoable.value!!)
        assertThat(shown()).containsExactly("b", 1)
    }

    @Test
    fun `undoing at the last moment brings back all or nothing`() = runBlocking<Unit> {
        undoMillis = 3
        repeat(40) { round ->
            val id = "r$round-"
            document(id, 2)
            val deletions = deletions()
            deletions.deleteDocuments(setOf(id))
            delay(round % 7L)
            listOf(
                async(Dispatchers.Default) { deletions.undoable.value?.let { deletions.undo(it) } },
                async(Dispatchers.Default) { deletions.undoable.value?.let { deletions.undo(it) } },
            ).awaitAll()
            eventually { deletions.undoable.value == null }
            val isBack = id in shown()
            eventually { stored().count { it.startsWith(id) } == if (isBack) 2 else 0 }
            assertThat(database.documents().pageIds().count { it.startsWith(id) }).isEqualTo(if (isBack) 2 else 0)
        }
    }

    @Test
    fun `if the app is closed too early, the next start finishes the job`() = runBlocking<Unit> {
        document("a", 2)
        document("b", 3)
        deletions().apply {
            deletePage("b1")
            // The app ends here, before the page is final.
        }
        database.deletions().markDocuments(listOf("a"), start.toEpochMilli())

        val restarted = deletions(later)
        restarted.finishLeftovers()
        assertThat(stored()).containsExactly("b0", "b2")
        assertThat(database.documents().pageIds()).containsExactly("b0", "b2")
        assertThat(pages("b")).containsExactly("b0", "b2").inOrder()
    }

    @Test
    fun `starting up does not touch what was just deleted`() = runBlocking<Unit> {
        document("a", 1)
        val deletions = deletions()
        deletions.deleteDocuments(setOf("a"))
        deletions.finishLeftovers()
        deletions.undo(deletions.undoable.value!!)
        assertThat(shown()).containsExactly("a", 1)
        assertThat(stored()).containsExactly("a0")
    }

    @Test
    fun `a page scanned into a hidden document comes back with it`() = runBlocking<Unit> {
        document("a", 1)
        val deletions = deletions()
        deletions.deleteDocuments(setOf("a"))
        database.documents().append(PageEntity("late", "a", 0, "0,0;1,0;1,1;0,1", 210, 297, 5), newDocument = null)
        deletions.undo(deletions.undoable.value!!)
        assertThat(pages("a")).containsExactly("a0", "late").inOrder()
    }

    @Test
    fun `deleting what is gone does nothing`() = runBlocking<Unit> {
        val deletions = deletions()
        deletions.deletePage("missing")
        deletions.deleteDocuments(setOf("missing"))
        assertThat(deletions.undoable.value).isNull()
    }
}
