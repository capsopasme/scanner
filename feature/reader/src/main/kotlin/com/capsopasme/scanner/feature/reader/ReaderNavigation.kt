package com.capsopasme.scanner.feature.reader

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** The pages of a document one at a time, to look at closely and to take text from. Marks [query] on them. */
@Serializable
data class ReaderKey(val documentId: String, val pageId: String, val query: String? = null) : NavKey

fun EntryProviderScope<NavKey>.readerEntry(onClose: () -> Unit) {
    entry<ReaderKey> { key -> ReaderScreen(key, onClose) }
}
