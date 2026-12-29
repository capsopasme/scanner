package com.capsopasme.scanner.feature.scan

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * The camera. New pages go to the end of [documentId], or into a new document in [folderId] when it is
 * null. With [replacePageId], one photo takes the place of that page.
 */
@Serializable
data class ScanKey(
    val documentId: String? = null,
    val replacePageId: String? = null,
    val folderId: String? = null,
) : NavKey

/**
 * @param onSaved called when scanning is done. `reviewPageId` is a page in which no outline was found, so
 * that the user can set its corners.
 */
fun EntryProviderScope<NavKey>.scanEntry(
    onClose: () -> Unit,
    onSaved: (documentId: String, reviewPageId: String?) -> Unit,
) {
    entry<ScanKey> { key -> ScanScreen(key, onClose, onSaved) }
}
