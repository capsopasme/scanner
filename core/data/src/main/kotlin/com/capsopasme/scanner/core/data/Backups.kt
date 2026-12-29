package com.capsopasme.scanner.core.data

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

data class RestoreResult(
    /** How many documents were added. */
    val added: Int,
    /** How many were left alone, because they are here already. */
    val alreadyHere: Int,
    /** How many pages are missing from the added documents, because the backup is damaged. */
    val damagedPages: Int,
)

/** A file cannot be restored, for a reason the user should know. */
class BackupException(val reason: Reason, cause: Throwable? = null) : IOException("$reason", cause) {
    enum class Reason { NotABackup, Damaged, TooNew }
}

/**
 * Puts everything into one file, and gets it back from there.
 *
 * Progress is told as a part of 1, or as null when it is not known how much there is to do.
 */
interface Backups {
    /** About how many bytes a backup takes. */
    suspend fun size(): Long

    /**
     * Writes all documents to a file the user has created, which is deleted when that fails.
     *
     * @throws IOException if storage is full, or the file cannot be written.
     */
    suspend fun create(target: Uri, onProgress: (Float?) -> Unit)

    /**
     * Adds the documents of a backup that are not here. Those that are stay as they are, even if they look
     * different in the backup.
     *
     * @throws BackupException if this is not a backup, or one that cannot be read.
     * @throws IOException if storage is full, or the file cannot be opened. Nothing has been added then.
     */
    suspend fun restore(source: Uri, onProgress: (Float?) -> Unit): RestoreResult
}

internal class DefaultBackups @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val archive: LibraryArchive,
    private val storage: AndroidExportStorage,
    private val deletions: Deletions,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : Backups {
    override suspend fun size(): Long = archive.size()

    override suspend fun create(target: Uri, onProgress: (Float?) -> Unit) =
        storage.write(target) { output -> archive.write(output) { done, total -> onProgress(part(done, total)) } }

    override suspend fun restore(source: Uri, onProgress: (Float?) -> Unit): RestoreResult = withContext(io) {
        val file = try {
            context.contentResolver.openAssetFileDescriptor(source, "r") ?: throw FileNotFoundException("$source")
        } catch (e: SecurityException) {
            throw IOException("Not allowed", e)
        }
        file.use {
            // What is about to be deleted for good would count as "already here", and be gone a moment later.
            deletions.finishNow()
            var lastPart = -1f
            val input = CountingInput(it.createInputStream()) { count ->
                val part = part(count, it.length)
                // This is called for every few kilobytes.
                if (part == null || part - lastPart >= .005f) onProgress(part)
                if (part != null && part - lastPart >= .005f) lastPart = part
            }
            archive.read(input)
        }
    }

    private fun part(done: Long, total: Long): Float? = if (total > 0) (done / total.toFloat()).coerceIn(0f, 1f) else null

    private class CountingInput(private val input: InputStream, private val onRead: (count: Long) -> Unit) : InputStream() {
        private var count = 0L

        override fun read(): Int = input.read().also { if (it >= 0) counted(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = input.read(b, off, len).also { if (it > 0) counted(it) }
        override fun close() = input.close()

        private fun counted(bytes: Int) {
            count += bytes
            onRead(count)
        }
    }
}
