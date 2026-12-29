package com.capsopasme.scanner.core.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Puts exported files where people and other apps can get at them. None of this needs a permission: the user
 * picks the place, or the files are new ones in the shared picture folder.
 *
 * All functions throw an [IOException] when something cannot be written, and then leave nothing behind.
 */
interface ExportStorage {
    /** Writes [file] to a document the user has created. */
    suspend fun saveTo(target: Uri, file: File)

    /** Writes [files] into a folder the user has picked. */
    suspend fun saveInto(folder: Uri, files: List<File>)

    /** Adds pictures to the gallery, in the folder [GALLERY_FOLDER]. */
    suspend fun saveToGallery(files: List<File>)

    companion object {
        const val GALLERY_FOLDER = "Scanner"
    }
}

internal class AndroidExportStorage @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : ExportStorage {
    private val resolver get() = context.contentResolver

    override suspend fun saveTo(target: Uri, file: File) = write(target) { output -> file.inputStream().use { it.copyTo(output) } }

    /** Has [content] write the document that the user has created. */
    suspend fun write(target: Uri, content: suspend (OutputStream) -> Unit) = writing { created ->
        open(target).use {
            // It may be an older file that the user wants to replace. Until it was opened, it was intact.
            created += target
            content(it)
        }
    }

    override suspend fun saveInto(folder: Uri, files: List<File>) = writing { created ->
        val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        for (file in files) {
            ensureActive()
            val target = DocumentsContract.createDocument(resolver, parent, file.mimeType, file.name) ?: throw IOException("Cannot create ${file.name}")
            created += target
            copy(file, target)
        }
    }

    override suspend fun saveToGallery(files: List<File>) = writing { created ->
        val pictures = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        for (file in files) {
            ensureActive()
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, file.mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/${ExportStorage.GALLERY_FOLDER}")
                // Nobody else sees them before all of them are complete.
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val target = resolver.insert(pictures, values) ?: throw IOException("Cannot create ${file.name}")
            created += target
            copy(file, target)
        }
        val complete = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        created.forEach { resolver.update(it, complete, null, null) }
    }

    private fun copy(file: File, target: Uri) = open(target).use { output -> file.inputStream().use { it.copyTo(output) } }

    /** "wt": when an existing file is replaced, nothing of a longer one may be left at its end. */
    private fun open(target: Uri): OutputStream = resolver.openOutputStream(target, "wt") ?: throw FileNotFoundException("$target")

    private val File.mimeType get() = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"

    /**
     * Runs [write], which lists the files it creates. They are deleted when it does not get to its end.
     * Apps that provide storage fail in all kinds of ways.
     */
    private suspend fun writing(write: suspend CoroutineScope.(created: MutableList<Uri>) -> Unit): Unit = withContext(io) {
        val created = mutableListOf<Uri>()
        try {
            write(created)
        } catch (e: Exception) {
            for (file in created) runCatching {
                if (file.authority == MediaStore.AUTHORITY) resolver.delete(file, null, null) else DocumentsContract.deleteDocument(resolver, file)
            }
            throw when (e) {
                is SecurityException, is IllegalArgumentException, is UnsupportedOperationException -> IOException("Not possible there", e)
                else -> e
            }
        }
    }
}
