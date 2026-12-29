package com.capsopasme.scanner.feature.library

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** All documents; where the app starts. */
@Serializable
data object LibraryKey : NavKey

/** One document and its pages. */
@Serializable
data class DocumentKey(val documentId: String) : NavKey

fun EntryProviderScope<NavKey>.libraryEntries(
    onScan: (documentId: String?) -> Unit,
    onRetake: (documentId: String, pageId: String) -> Unit,
    onAdjust: (pageId: String) -> Unit,
    onEnhance: (pageId: String) -> Unit,
    onOpen: (documentId: String) -> Unit,
    onBack: () -> Unit,
) {
    entry<LibraryKey> { LibraryScreen(onScan = { onScan(null) }, onOpen = onOpen) }
    entry<DocumentKey> { key ->
        DocumentScreen(
            key.documentId,
            onAddPage = { onScan(key.documentId) },
            onRetake = { pageId -> onRetake(key.documentId, pageId) },
            onAdjust = onAdjust,
            onEnhance = onEnhance,
            onBack = onBack,
        )
    }
}
