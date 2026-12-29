package com.capsopasme.scanner.core.data

import android.app.Application
import android.net.Uri
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import com.capsopasme.scanner.core.model.Document
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.PageLook
import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.model.TextLine
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.Clock
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class BackupsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var old: Phone
    private lateinit var new: Phone
    private val file by lazy { File(folder.root, "backup.zip") }

    /** All that a phone has. */
    private inner class Phone(name: String) {
        val root = File(folder.root, name)
        val database = Room.inMemoryDatabaseBuilder<ScannerDatabase>(context)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        val files = PageFiles(File(root, "pages"), File(root, "captures"))
        val deletions =
            DefaultDeletions(database.deletions(), files, { 60_000 }, Clock.systemUTC(), CoroutineScope(Dispatchers.Default), Dispatchers.IO)
        val labels = DefaultLabelRepository(database.labels())
        val archive = LibraryArchive(context, database, database.backups(), database.labels(), files, Dispatchers.IO)
        val backups = DefaultBackups(context, archive, AndroidExportStorage(context, Dispatchers.IO), deletions, Dispatchers.IO)

        suspend fun document(id: String, vararg pageIds: String, filter: PageFilter = PageFilter.Magic, time: Long = 1_000) {
            pageIds.forEachIndexed { index, pageId ->
                val new = DocumentEntity(id, "Title of $id", time, time).takeIf { index == 0 }
                database.documents().append(PageEntity(pageId, id, 0, Quad.Full.encode(), 210, 297, time, filter = filter.key), new)
                files.original(pageId).apply { parentFile!!.mkdirs() }.writeText("photo $pageId ".repeat(50))
                files.image(pageId, 0).writeText("page $pageId ".repeat(50))
                if (filter == PageFilter.BlackWhite) files.bilevel(pageId, 0).writeText("bits $pageId ".repeat(50))
            }
        }

        suspend fun text(pageId: String, text: String) = database.texts().save(
            PageTextEntity(pageId, 0, PageTextCodec.encode(PageText(listOf(TextLine(text, Quad.Full, List(text.length + 1) { 0f })))), text),
        )

        suspend fun get(id: String): Document? = database.documents().get(id)?.toDocument(files)
        fun stored() = File(root, "pages").list().orEmpty().toList()
        fun leftovers() = File(root, "incoming").list().orEmpty().toList()

        suspend fun backUp() = file.outputStream().use { archive.write(it) }
        suspend fun restore() = file.inputStream().use { archive.read(it) }
    }

    @Before
    fun setUp() {
        old = Phone("old")
        new = Phone("new")
    }

    @After
    fun tearDown() {
        old.database.close()
        new.database.close()
    }

    @Test
    fun `a new phone gets everything the old one had`() = runBlocking<Unit> {
        old.document("a", "a1", "a2", time = 1_000)
        old.document("b", "b1", filter = PageFilter.BlackWhite, time = 2_000)
        old.text("a1", "合同")
        old.labels.setFolder(setOf("a"), old.labels.createFolder("Contracts").id)
        old.labels.setTag(setOf("a", "b"), old.labels.createTag("2026").id, isSet = true)
        old.database.documents().reorder("a", listOf("a2", "a1"), 3_000)
        old.backUp()

        assertThat(new.restore()).isEqualTo(RestoreResult(added = 2, alreadyHere = 0, damagedPages = 0))
        val document = new.get("a")!!
        assertThat(document.title).isEqualTo("Title of a")
        assertThat(document.createdAt.toEpochMilli()).isEqualTo(1_000)
        assertThat(document.updatedAt.toEpochMilli()).isEqualTo(3_000)
        assertThat(document.pages.map { it.id }).containsExactly("a2", "a1").inOrder()
        assertThat(document.pages[0].image.readText()).startsWith("page a2")
        assertThat(document.pages[0].original.readText()).startsWith("photo a2")
        assertThat(document.folder!!.name).isEqualTo("Contracts")
        assertThat(document.tags.map { it.name }).containsExactly("2026")
        assertThat(new.get("b")!!.pages.single().bilevel!!.readText()).startsWith("bits b1")
        // Text that was read once does not have to be read again.
        assertThat(new.database.texts().unread().first().map(UnreadPage::id)).containsExactly("a2", "b1")
        assertThat(new.database.texts().find("合同").first().single().pageId).isEqualTo("a1")
        assertThat(old.leftovers() + new.leftovers()).isEmpty()
    }

    @Test
    fun `other programs can open a backup, and find the photos in it`() = runBlocking<Unit> {
        old.document("a", "a1")
        old.backUp()
        ZipFile(file).use { zip ->
            assertThat(zip.entries().asSequence().map(ZipEntry::getName).toList())
                .containsExactly("scanner.db", "pages/a1/original.jpg", "pages/a1/page.jpg").inOrder()
            assertThat(zip.getInputStream(zip.getEntry("pages/a1/original.jpg")).readBytes()).isEqualTo(old.files.original("a1").readBytes())
        }
    }

    @Test
    fun `what is here already stays as it is`() = runBlocking<Unit> {
        old.document("a", "a1")
        old.document("b", "b1")
        old.labels.setFolder(setOf("b"), old.labels.createFolder("taxes").id)
        old.backUp()
        new.document("a", "a1", "a9")
        new.files.image("a1", 0).writeText("changed")
        val taxes = new.labels.createFolder("Taxes")
        assertThat(new.restore()).isEqualTo(RestoreResult(added = 1, alreadyHere = 1, damagedPages = 0))
        assertThat(new.get("a")!!.pages.map { it.id }).containsExactly("a1", "a9")
        assertThat(new.files.image("a1", 0).readText()).isEqualTo("changed")
        // The folder with the same name is used, whatever its id.
        assertThat(new.get("b")!!.folder).isEqualTo(taxes)
        assertThat(new.restore()).isEqualTo(RestoreResult(added = 0, alreadyHere = 2, damagedPages = 0))
    }

    @Test
    fun `deleted things are not in a backup`() = runBlocking<Unit> {
        old.document("a", "a1", "a2")
        old.document("b", "b1")
        old.deletions.deletePage("a1")
        old.database.deletions().deleteDocuments(listOf("b"), 1)
        old.backUp()
        assertThat(ZipFile(file).use { it.size() }).isEqualTo(3)
        assertThat(new.restore()).isEqualTo(RestoreResult(added = 1, alreadyHere = 0, damagedPages = 0))
        assertThat(new.get("a")!!.pages.map { it.id }).containsExactly("a2")
    }

    @Test
    fun `a document that was just deleted can be restored`() = runBlocking<Unit> {
        old.document("a", "a1")
        old.backups.create(Uri.fromFile(file)) {}
        old.deletions.deleteDocuments(setOf("a"))
        assertThat(old.backups.restore(Uri.fromFile(file)) {}.added).isEqualTo(1)
        assertThat(old.deletions.undoable.value).isNull()
        assertThat(old.get("a")!!.pages.single().image.exists()).isTrue()
    }

    @Test
    fun `a damaged file costs one page, not all of them`() = runBlocking<Unit> {
        old.document("a", "a1", "a2", "a3")
        old.document("b", "b1")
        old.backUp()
        val bytes = file.readBytes()
        val place = String(bytes, Charsets.ISO_8859_1).indexOf("photo a2")
        bytes[place]++
        file.writeBytes(bytes)
        assertThat(new.restore()).isEqualTo(RestoreResult(added = 2, alreadyHere = 0, damagedPages = 1))
        assertThat(new.get("a")!!.pages.map { it.id }).containsExactly("a1", "a3").inOrder()
        assertThat(new.stored()).containsExactly("a1", "a3", "b1")
        assertThat(new.leftovers()).isEmpty()
    }

    @Test
    fun `half a backup is better than none`() = runBlocking<Unit> {
        old.document("a", "a1", time = 1)
        old.document("b", "b1", time = 2)
        old.backUp()
        val bytes = file.readBytes()
        file.writeBytes(bytes.copyOf(String(bytes, Charsets.ISO_8859_1).indexOf("page b1") + 10))
        assertThat(new.restore()).isEqualTo(RestoreResult(added = 1, alreadyHere = 0, damagedPages = 1))
        assertThat(new.get("a")).isNotNull()
        assertThat(new.get("b")).isNull()
    }

    private fun failure(content: ByteArray): BackupException.Reason {
        file.writeBytes(content)
        val failure = assertThrows(BackupException::class.java) { runBlocking { new.restore() } }
        assertThat(new.leftovers()).isEmpty()
        return failure.reason
    }

    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { output ->
        ZipOutputStream(output).use { zip ->
            for ((name, content) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
            }
        }
    }.toByteArray()

    private fun database(vararg statements: String): ByteArray {
        val file = File(folder.root, "made-${System.nanoTime()}.db")
        val connection = BundledSQLiteDriver().open(file.path)
        statements.forEach(connection::execSQL)
        connection.close()
        return file.readBytes()
    }

    @Test
    fun `other files are recognized as such`() = runBlocking<Unit> {
        old.document("a", "a1")
        old.backUp()
        val good = file.readBytes()
        assertThat(failure(ByteArray(0))).isEqualTo(BackupException.Reason.NotABackup)
        assertThat(failure("%PDF-1.7 and so on".toByteArray())).isEqualTo(BackupException.Reason.NotABackup)
        assertThat(failure(zip("letter.txt" to ByteArray(9)))).isEqualTo(BackupException.Reason.NotABackup)
        assertThat(failure(good.copyOf(5_000))).isEqualTo(BackupException.Reason.Damaged)
        assertThat(failure(zip("scanner.db" to ByteArray(5_000) { 7 }))).isEqualTo(BackupException.Reason.Damaged)
        assertThat(failure(zip("scanner.db" to database("CREATE TABLE a (b)")))).isEqualTo(BackupException.Reason.NotABackup)
        assertThat(failure(zip("scanner.db" to database("CREATE TABLE a (b)", "PRAGMA user_version = 5")))).isEqualTo(BackupException.Reason.NotABackup)
        assertThat(failure(zip("scanner.db" to database("CREATE TABLE a (b)", "PRAGMA user_version = 6")))).isEqualTo(BackupException.Reason.TooNew)
    }

    @Test
    fun `backups from older versions of the app can be read`() = runBlocking<Unit> {
        val name = MigrationTest().create(
            3,
            "INSERT INTO documents VALUES ('d', '合同', 1000, 2000)",
            "INSERT INTO pages VALUES ('p', 'd', 0, '0,0;1,0;1,1;0,1', 2100, 2970, 1000, 4, 'black_white', 10, 0, 1, 0.5)",
        )
        file.writeBytes(
            zip(
                "scanner.db" to context.getDatabasePath(name).readBytes(),
                "pages/p/original.jpg" to ByteArray(1), "pages/p/page-4.jpg" to ByteArray(2), "pages/p/page-4.png" to ByteArray(3),
            ),
        )
        assertThat(new.restore().added).isEqualTo(1)
        val page = new.get("d")!!.pages.single()
        assertThat(page.edit).isEqualTo(PageEdit(Quad.Full, 1, .5f, PageLook(PageFilter.BlackWhite, brightness = 10)))
        assertThat(page.bilevel!!.length()).isEqualTo(3)
    }

    @Test
    fun `a backup cannot write anywhere else`() = runBlocking<Unit> {
        old.document("a", "a1")
        old.document("../../evil", "../evil")
        old.backUp()
        val result = new.restore()
        assertThat(result).isEqualTo(RestoreResult(added = 1, alreadyHere = 0, damagedPages = 1))
        assertThat(new.root.list()!!.toList()).containsExactly("pages", "incoming")
        assertThat(new.stored()).containsExactly("a1")
    }

    @Test
    fun `failing or being cancelled leaves nothing behind`() = runBlocking<Unit> {
        old.document("a", "a1", "a2")
        val full = object : OutputStream() {
            private var count = 0
            override fun write(b: Int) {
                if (++count > 70_000) throw IOException("No space left on device")
            }
        }
        repeat(70) { old.document("d$it", "p$it") }
        assertThrows(IOException::class.java) { runBlocking { old.archive.write(full) } }
        assertThat(old.leftovers()).isEmpty()
        assertThrows(CancellationException::class.java) {
            runBlocking { old.backups.create(Uri.fromFile(file)) { if (it!! > .5f) throw CancellationException() } }
        }
        assertThat(old.leftovers()).isEmpty()
        // Changes can go on.
        assertThat(old.files.changes.isLocked).isFalse()
        old.backUp()
        assertThrows(CancellationException::class.java) {
            runBlocking { new.backups.restore(Uri.fromFile(file)) { if (it!! > .5f) throw CancellationException() } }
        }
        assertThat(new.leftovers() + new.stored()).isEmpty()
        assertThat(new.database.backups().documentIds()).isEmpty()
    }

    @Test
    fun `progress goes from beginning to end`() = runBlocking<Unit> {
        repeat(20) { old.document("d$it", "p$it") }
        val creating = CopyOnWriteArrayList<Float?>()
        old.backups.create(Uri.fromFile(file), creating::add)
        assertThat(creating.map { it!! }).isInOrder()
        assertThat(creating.first()).isEqualTo(0f)
        assertThat(creating.last()).isEqualTo(1f)
        val restoring = CopyOnWriteArrayList<Float?>()
        new.backups.restore(Uri.fromFile(file), restoring::add)
        assertThat(restoring.map { it!! }).isInOrder()
        assertThat(restoring.last()).isGreaterThan(.9f)
        // Only the names and dates in the archive are missing.
        assertThat(old.backups.size().toDouble()).isWithin(20_000.0).of(file.length().toDouble())
    }
}
