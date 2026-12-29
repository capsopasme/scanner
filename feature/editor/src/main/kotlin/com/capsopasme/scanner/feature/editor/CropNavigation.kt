package com.capsopasme.scanner.feature.editor

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** Setting the corners of one page by hand. */
@Serializable
data class CropKey(val pageId: String) : NavKey

fun EntryProviderScope<NavKey>.cropEntry(onClose: () -> Unit) {
    entry<CropKey> { key -> CropScreen(key.pageId, onClose) }
}
