package com.capsopasme.scanner.core.data

import android.net.Uri
import com.capsopasme.scanner.core.model.PageFilter
import java.io.IOException

/** [documentId] is null when not one photo could be read. */
data class ImportResult(val documentId: String?, val failed: Int)

/** Adds several photos in the order given. A photo that cannot be read is counted and skipped. */
suspend fun ScanSession.importAll(
    photos: List<Uri>, filter: PageFilter, onProgress: (done: Int) -> Unit,
): ImportResult {
    var documentId: String? = null
    var failed = 0
    photos.forEachIndexed { index, photo ->
        try {
            documentId = import(photo, filter).documentId
        } catch (_: IOException) {
            failed++
        }
        onProgress(index + 1)
    }
    return ImportResult(documentId, failed)
}
