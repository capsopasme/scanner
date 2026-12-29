package com.capsopasme.scanner.feature.library

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** All documents; where the app starts. */
@Serializable
data object LibraryKey : NavKey

/** One document and its pages. With a [query], it shows where that was found. */
@Serializable
data class DocumentKey(val documentId: String, val query: String? = null) : NavKey

/** Where folders and tags are renamed and deleted. */
@Serializable
data object LabelsKey : NavKey

/**
 * @param onScan adds pages to a document, or makes a new one in a folder when `documentId` is null.
 */
fun EntryProviderScope<NavKey>.libraryEntries(
    onScan: (documentId: String?, folderId: String?) -> Unit,
    onRetake: (documentId: String, pageId: String) -> Unit,
    onAdjust: (pageId: String) -> Unit,
    onEnhance: (pageId: String) -> Unit,
    onOpen: (documentId: String, query: String?) -> Unit,
    onOpenPage: (documentId: String, pageId: String, query: String?) -> Unit,
    onManageLabels: () -> Unit,
    onBack: () -> Unit,
) {
    entry<LibraryKey> { LibraryScreen(onScan = { folderId -> onScan(null, folderId) }, onOpen, onManageLabels) }
    entry<LabelsKey> { LabelsScreen(onBack) }
    entry<DocumentKey> { key ->
        DocumentScreen(
            key,
            onOpenPage = { pageId, query -> onOpenPage(key.documentId, pageId, query) },
            onAddPage = { onScan(key.documentId, null) },
            onRetake = { pageId -> onRetake(key.documentId, pageId) },
            onAdjust = onAdjust,
            onEnhance = onEnhance,
            onBack = onBack,
        )
    }
}
