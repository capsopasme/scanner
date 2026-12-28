package com.capsopasme.scanner.feature.scan

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** The camera. New pages go to the end of [documentId], or into a new document when it is null. */
@Serializable
data class ScanKey(val documentId: String? = null) : NavKey

fun EntryProviderScope<NavKey>.scanEntry(onClose: () -> Unit, onSaved: (documentId: String) -> Unit) {
    entry<ScanKey> { key -> ScanScreen(key.documentId, onClose, onSaved) }
}
