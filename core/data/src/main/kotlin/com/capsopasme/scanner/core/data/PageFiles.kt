package com.capsopasme.scanner.core.data

import com.capsopasme.scanner.core.vision.PageOutput
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.sync.Mutex

/**
 * The image files of every page, in the app's private storage:
 *
 * ```
 * pages/<page id>/original.jpg   the photo as taken, never changed
 * pages/<page id>/page.jpg       the flattened page
 * pages/<page id>/page-2.jpg     the same, after two changes
 * pages/<page id>/page-2.png     black-and-white pages only: with one bit per pixel, for export
 * ```
 *
 * A page that is changed gets a new file. The old one stays valid until the database points to
 * the new one, and image caches can never show an outdated picture.
 *
 * [captures] is where a photo waits before it becomes a page, and [incoming] where a backup is unpacked.
 */
internal class PageFiles(
    private val root: File, private val captures: File, private val incoming: File = File(root.parentFile, "incoming"),
) {
    /**
     * Held while the files of a page are replaced. Otherwise two changes could start from the same revision
     * and write to the same file, for example while a whole document is getting a new look in the background.
     * A backup holds it from beginning to end, so that no file goes away before it was copied.
     */
    val changes = Mutex()

    fun original(pageId: String) = File(folder(pageId), "original.jpg")

    fun image(pageId: String, revision: Int) = File(folder(pageId), "${name(revision)}.jpg")

    fun bilevel(pageId: String, revision: Int) = File(folder(pageId), "${name(revision)}.png")

    fun output(pageId: String, revision: Int) = PageOutput(image(pageId, revision), bilevel(pageId, revision))

    /** Deletes what a page looked like before its latest change. */
    fun deleteRevision(pageId: String, revision: Int) {
        image(pageId, revision).delete()
        bilevel(pageId, revision).delete()
    }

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

    /** All files of a page, in the order in which a backup has them. */
    fun all(pageId: String, revision: Int, hasBilevel: Boolean): List<File> =
        listOfNotNull(original(pageId), image(pageId, revision), if (hasBilevel) bilevel(pageId, revision) else null)

    /** A new folder for files that belong to nothing yet. */
    fun newIncoming(): File = File(incoming, UUID.randomUUID().toString()).also {
        if (!it.mkdirs()) throw IOException("Cannot create a folder")
    }

    /** Moves in the folder of a page that is not in the database. */
    fun adoptFolder(pageId: String, files: File) {
        val target = folder(pageId)
        // Left behind when a scan was cut short.
        target.deleteRecursively()
        target.parentFile?.mkdirs()
        if (!files.renameTo(target)) throw IOException("Cannot move the files of page $pageId")
    }

    fun delete(pageId: String) {
        folder(pageId).deleteRecursively()
    }

    /**
     * Deletes photos and folders that belong to no page, left behind if the app was killed mid-scan.
     * Recent ones are spared, because their page may be about to be saved.
     */
    fun sweep(knownPageIds: Set<String>, olderThan: Long) {
        (root.listFiles().orEmpty().filter { it.name !in knownPageIds } + captures.listFiles().orEmpty() + incoming.listFiles().orEmpty())
            .filter { it.lastModified() < olderThan }
            .forEach(File::deleteRecursively)
    }

    private fun name(revision: Int) = if (revision == 0) "page" else "page-$revision"

    private fun folder(pageId: String) = File(root, pageId)
}
