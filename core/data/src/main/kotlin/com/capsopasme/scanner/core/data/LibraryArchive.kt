package com.capsopasme.scanner.core.data

import android.content.Context
import android.database.SQLException
import android.util.Log
import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.Transaction
import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.capsopasme.scanner.core.model.PageFilter
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class PageFile(val id: String, val revision: Int, val filter: String) {
    val hasBilevel get() = filter == PageFilter.BlackWhite.key
}

@Dao
internal interface BackupDao {
    @Query(
        """
        SELECT p.id, p.revision, p.filter FROM pages p JOIN documents d ON d.id = p.document_id
        WHERE p.deleted_at IS NULL AND d.deleted_at IS NULL ORDER BY d.created_at, d.id, p.position
        """,
    )
    suspend fun pageFiles(): List<PageFile>

    @Transaction
    @Query("SELECT * FROM documents WHERE deleted_at IS NULL ORDER BY created_at, id")
    suspend fun documents(): List<DocumentWithPages>

    /** Those that are being deleted included. */
    @Query("SELECT id FROM documents")
    suspend fun documentIds(): List<String>

    @Query("SELECT id FROM pages")
    suspend fun pageIds(): List<String>

    @Query("SELECT t.* FROM page_texts t JOIN pages p ON p.id = t.page_id WHERE p.document_id = :documentId")
    suspend fun texts(documentId: String): List<PageTextEntity>

    @Insert
    suspend fun insert(document: DocumentEntity)

    @Insert
    suspend fun insertPages(pages: List<PageEntity>)

    @Insert
    suspend fun insertTags(tags: List<DocumentTagEntity>)

    @Insert
    suspend fun insertTexts(texts: List<PageTextEntity>)

    @Transaction
    suspend fun insert(document: DocumentEntity, pages: List<PageEntity>, tags: List<DocumentTagEntity>, texts: List<PageTextEntity>) {
        insert(document)
        insertPages(pages)
        insertTags(tags)
        insertTexts(texts)
    }
}

/**
 * Everything the app has, in a ZIP file that other programs can open as well:
 *
 * ```
 * scanner.db                     a copy of the database
 * pages/<page id>/original.jpg   and all other files of each page, as in [PageFiles]
 * ```
 *
 * The database comes first, so that a backup can be read from its start to its end in one go. It keeps the
 * version it was made with, and is brought up to date when it is read, just like the app's own.
 *
 * Nothing is compressed, because pictures already are. Each file has a checksum, though, and a damaged one
 * does not keep the files after it from being read.
 */
internal class LibraryArchive @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val database: ScannerDatabase,
    private val dao: BackupDao,
    private val labels: LabelDao,
    private val files: PageFiles,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) {
    suspend fun size(): Long = withContext(io) {
        // Its file says little, because what was written last is in another one.
        val database = database.useReaderConnection { connection ->
            listOf("PRAGMA page_count", "PRAGMA page_size").map { sql ->
                connection.usePrepared(sql) {
                    it.step()
                    it.getLong(0)
                }
            }
        }
        database[0] * database[1] + dao.pageFiles().flatMap(::filesOf).sumOf(File::length)
    }

    suspend fun write(output: OutputStream, onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }) = withContext(io) {
        files.changes.withLock {
            val folder = files.newIncoming()
            try {
                val copy = File(folder, DATABASE)
                val pages = copyDatabase(copy)
                val pageFiles = pages.flatMap { page -> filesOf(page).map { "$PAGES/${page.id}/${it.name}" to it } }
                    // Nothing should ever be missing. But if it is, that is no reason to have no backup of the rest.
                    .filter { (name, file) -> file.exists().also { if (!it) Log.w(TAG, "$name is missing") } }
                val all = listOf(DATABASE to copy) + pageFiles
                val total = all.sumOf { it.second.length() }
                var done = 0L
                val zip = ZipOutputStream(output.buffered(BUFFER))
                zip.setMethod(ZipOutputStream.STORED)
                for ((name, file) in all) {
                    onProgress(done, total)
                    zip.add(name, file)
                    done += file.length()
                }
                zip.finish()
                zip.flush()
                onProgress(total, total)
            } finally {
                folder.deleteRecursively()
            }
        }
    }

    private fun filesOf(page: PageFile) = files.all(page.id, page.revision, page.hasBilevel)

    /** Copies the database, and returns the pages that are in it. Nothing is written to it between the two. */
    private suspend fun copyDatabase(target: File): List<PageFile> = database.useWriterConnection { connection ->
        connection.usePrepared("VACUUM INTO ?") {
            it.bindText(1, target.path)
            it.step()
        }
        dao.pageFiles()
    }

    private suspend fun ZipOutputStream.add(name: String, file: File) {
        val buffer = ByteArray(BUFFER)
        val checksum = CheckedInputStream(file.inputStream(), CRC32()).use { input ->
            while (input.read(buffer) >= 0) currentCoroutineContext().ensureActive()
            input.checksum.value
        }
        val entry = ZipEntry(name)
        entry.size = file.length()
        entry.compressedSize = entry.size
        entry.crc = checksum
        entry.time = file.lastModified()
        putNextEntry(entry)
        file.inputStream().use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                write(buffer, 0, count)
            }
        }
        closeEntry()
    }

    /**
     * Adds the documents that are not here yet, without the pages that are damaged.
     *
     * @throws BackupException if the backup cannot be read at all. Nothing has been changed then.
     */
    suspend fun read(input: InputStream): RestoreResult = withContext(io) {
        val folder = files.newIncoming()
        try {
            ZipInputStream(input.buffered(BUFFER)).use { zip ->
                val copy = File(folder, DATABASE)
                val first = zip.next()
                if (first?.name != DATABASE) throw BackupException(BackupException.Reason.NotABackup)
                if (!zip.extract(copy)) throw BackupException(BackupException.Reason.Damaged)
                checkVersion(copy)
                val backup = Room.databaseBuilder<ScannerDatabase>(context, copy.path)
                    .setDriver(BundledSQLiteDriver())
                    .setQueryCoroutineContext(io)
                    .build()
                try {
                    val documents = documentsOf(backup)
                    val known = dao.documentIds().toSet()
                    val (old, new) = documents.partition { it.document.id in known }
                    val complete = extractPages(zip, folder, new.flatMap(DocumentWithPages::pages))
                    // From here on it is quick, and must not be left half done.
                    withContext(NonCancellable) { add(new, complete, folder, backup.backups(), alreadyHere = old.size) }
                } finally {
                    backup.close()
                }
            }
        } finally {
            withContext(NonCancellable) { folder.deleteRecursively() }
        }
    }

    private fun checkVersion(copy: File) {
        val version = try {
            val connection = BundledSQLiteDriver().open(copy.path)
            try {
                connection.prepare("PRAGMA user_version").use {
                    it.step()
                    it.getLong(0)
                }
            } finally {
                connection.close()
            }
        } catch (e: SQLException) {
            throw BackupException(BackupException.Reason.Damaged, e)
        }
        if (version > ScannerDatabase.VERSION) throw BackupException(BackupException.Reason.TooNew)
        if (version < 1) throw BackupException(BackupException.Reason.NotABackup)
    }

    private suspend fun documentsOf(backup: ScannerDatabase): List<DocumentWithPages> = try {
        backup.backups().documents().map { it.copy(pages = it.pages.filter { page -> page.deletedAt == null }) }
    } catch (e: SQLException) {
        throw BackupException(BackupException.Reason.Damaged, e)
    } catch (e: IllegalStateException) {
        // It has other tables than ours.
        throw BackupException(BackupException.Reason.NotABackup, e)
    }

    /** Puts the files of these pages into [folder], and returns the ids of those that are complete. */
    private suspend fun extractPages(zip: ZipInputStream, folder: File, pages: List<PageEntity>): Set<String> {
        val taken = dao.pageIds().toSet()
        // The names in the archive are never used as paths. Only what the database knows is unpacked, and the
        // database has to stick to harmless names.
        val wanted = pages.filter { it.id !in taken && HARMLESS.matches(it.id) }.associate { page ->
            page.id to filesOf(PageFile(page.id, page.revision, page.filter)).map { "$PAGES/${page.id}/${it.name}" }.toMutableSet()
        }
        val ids = wanted.flatMap { (id, names) -> names.map { it to id } }.toMap()
        while (true) {
            currentCoroutineContext().ensureActive()
            val name = zip.next()?.name ?: break
            val id = ids[name] ?: continue
            val target = File(folder, name)
            val parent = target.parentFile!!
            if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Cannot create a folder")
            if (zip.extract(target)) wanted.getValue(id) -= name
        }
        return wanted.filterValues { it.isEmpty() }.keys
    }

    private suspend fun add(
        documents: List<DocumentWithPages>, complete: Set<String>, folder: File, backup: BackupDao, alreadyHere: Int,
    ): RestoreResult {
        var added = 0
        for (document in documents) {
            val pages = document.pages.filter { it.id in complete }
            if (pages.isEmpty()) continue
            val folderId = document.folder?.let { labels.folder(it.name, UUID.randomUUID().toString()).id }
            val tags = document.tags.map { DocumentTagEntity(document.document.id, labels.tag(it.name, UUID.randomUUID().toString()).id) }
            val texts = backup.texts(document.document.id).filter { it.pageId in complete }
            try {
                pages.forEach { files.adoptFolder(it.id, File(folder, "$PAGES/${it.id}")) }
                dao.insert(document.document.copy(folderId = folderId), pages, tags, texts)
            } catch (e: Exception) {
                pages.forEach { files.delete(it.id) }
                throw if (e is SQLException) IOException("A document could not be recorded", e) else e
            }
            added++
        }
        return RestoreResult(added, alreadyHere, damagedPages = documents.sumOf { it.pages.size } - complete.size)
    }

    /** Null at the end, or where the rest cannot be read. */
    private fun ZipInputStream.next(): ZipEntry? = try {
        nextEntry
    } catch (e: IOException) {
        Log.w(TAG, "The backup ends too early", e)
        null
    }

    /** Returns false when the file in the archive is damaged. */
    private suspend fun ZipInputStream.extract(target: File): Boolean {
        val buffer = ByteArray(BUFFER)
        target.outputStream().use { output ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = try {
                    read(buffer)
                } catch (e: IOException) {
                    Log.w(TAG, "${target.name} is damaged", e)
                    return false
                }
                if (count < 0) return true
                output.write(buffer, 0, count)
            }
        }
    }

    private companion object {
        const val TAG = "LibraryArchive"
        const val DATABASE = "scanner.db"
        const val PAGES = "pages"
        const val BUFFER = 1 shl 16
        val HARMLESS = Regex("[A-Za-z0-9-]{1,64}")
    }
}
