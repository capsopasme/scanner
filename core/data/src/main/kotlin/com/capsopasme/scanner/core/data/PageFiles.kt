package com.capsopasme.scanner.core.data

import java.io.File
import java.io.IOException

/**
 * The image files of every page, in the app's private storage:
 *
 * ```
 * pages/<page id>/original.jpg   the photo as taken, never changed
 * pages/<page id>/page.jpg       the flattened page
 * pages/<page id>/page-2.jpg     the same, after being cropped again twice
 * ```
 *
 * A page that is cropped again gets a new file. The old one stays valid until the database points to
 * the new one, and image caches can never show an outdated picture.
 *
 * [captures] is where a photo waits before it becomes a page.
 */
internal class PageFiles(private val root: File, private val captures: File) {
    fun original(pageId: String) = File(folder(pageId), "original.jpg")

    fun image(pageId: String, revision: Int) =
        File(folder(pageId), if (revision == 0) "page.jpg" else "page-$revision.jpg")

    /** Moves a photo in as the original of a new page. */
    fun adopt(pageId: String, photo: File) {
        val folder = folder(pageId)
        if (!folder.mkdirs() && !folder.isDirectory) throw IOException("Cannot create the folder of page $pageId")
        val target = original(pageId)
        if (!photo.renameTo(target)) {
            // Renaming fails between file systems; the cache can be on another one.
            photo.copyTo(target, overwrite = true)
            photo.delete()
        }
    }

    fun delete(pageId: String) {
        folder(pageId).deleteRecursively()
    }

    /**
     * Deletes photos and folders that belong to no page, left behind if the app was killed mid-scan.
     * Recent ones are spared, because their page may be about to be saved.
     */
    fun sweep(knownPageIds: Set<String>, olderThan: Long) {
        (root.listFiles().orEmpty().filter { it.name !in knownPageIds } + captures.listFiles().orEmpty())
            .filter { it.lastModified() < olderThan }
            .forEach(File::deleteRecursively)
    }

    private fun folder(pageId: String) = File(root, pageId)
}
