package com.capsopasme.scanner.feature.library

import com.capsopasme.scanner.core.model.DocumentSummary
import com.capsopasme.scanner.core.model.Label
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** Which documents are shown. */
internal data class DocumentFilter(
    val query: String = "",
    val folderId: String? = null,
    /** Documents need all of them. */
    val tagIds: Set<String> = emptySet(),
) {
    val isActive: Boolean get() = query.isNotBlank() || folderId != null || tagIds.isNotEmpty()
}

/**
 * Keeps documents that have every word of the query somewhere in their title, their folder's name or
 * their tags. Words may be parts of words, which is also what makes this work for Chinese.
 */
internal fun List<DocumentSummary>.matching(filter: DocumentFilter): List<DocumentSummary> {
    if (!filter.isActive) return this
    val words = words(filter.query)
    return filter { document ->
        (filter.folderId == null || document.folder?.id == filter.folderId) &&
            document.tags.count { it.id in filter.tagIds } == filter.tagIds.size &&
            (words.isEmpty() || searchable(document).let { text -> words.all(text::contains) })
    }
}

// Line breaks keep a word from matching across the end of one name and the start of the next.
private fun searchable(document: DocumentSummary): String =
    simplified((listOfNotNull(document.title, document.folder?.name) + document.tags.map { it.name }).joinToString("\n"))

private fun words(query: String): List<String> = simplified(query).split(Regex("\\s+")).filter(String::isNotEmpty)

/** Makes "Ｒésumé" and "resume" the same: no accents, no capitals, no full-width letters. */
private fun simplified(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFKD).replace(Regex("\\p{Mn}+"), "").lowercase(Locale.ROOT)

/** The parts of [text] to highlight for a query, in order and without overlaps. */
internal fun highlights(text: String, query: String): List<IntRange> {
    val marked = BooleanArray(text.length)
    for (word in query.split(Regex("\\s+")).filter(String::isNotEmpty)) {
        var at = text.indexOf(word, ignoreCase = true)
        while (at >= 0) {
            marked.fill(true, at, at + word.length)
            at = text.indexOf(word, at + word.length, ignoreCase = true)
        }
    }
    val ranges = mutableListOf<IntRange>()
    var start = -1
    for (i in 0..text.length) {
        val isMarked = i < text.length && marked[i]
        if (isMarked && start < 0) start = i
        if (!isMarked && start >= 0) {
            ranges += start until i
            start = -1
        }
    }
    return ranges
}

/** In the order of the user's language: Chinese names by their pronunciation, for example. */
internal fun <T : Label> List<T>.inReadingOrder(): List<T> {
    val collator = Collator.getInstance()
    return sortedWith { a, b -> collator.compare(a.name, b.name) }
}
