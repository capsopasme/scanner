package com.capsopasme.scanner.feature.editor

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** Setting the corners of one page by hand. */
@Serializable
data class CropKey(val pageId: String) : NavKey

/** Choosing a page's filter, fine-tuning it, and turning the page. */
@Serializable
data class EnhanceKey(val pageId: String) : NavKey

fun EntryProviderScope<NavKey>.editorEntries(onClose: () -> Unit) {
    entry<CropKey> { key -> CropScreen(key.pageId, onClose) }
    entry<EnhanceKey> { key -> EnhanceScreen(key.pageId, onClose) }
}
