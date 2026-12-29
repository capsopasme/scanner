package com.capsopasme.scanner.feature.library

import com.capsopasme.scanner.core.data.TextMatches
import com.capsopasme.scanner.core.model.DocumentSummary
import com.capsopasme.scanner.core.model.FoldedText
import com.capsopasme.scanner.core.model.Label
import com.capsopasme.scanner.core.model.searchWords
import java.text.Collator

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
 * Keeps documents that have every word of the query somewhere: in their title, their folder's name, their
 * tags, or in the text of their pages, as [texts] says. Words may be parts of words, which is also what
 * makes this work for Chinese.
 */
internal fun List<DocumentSummary>.matching(filter: DocumentFilter, texts: TextMatches = TextMatches()): List<DocumentSummary> {
    if (!filter.isActive) return this
    val words = searchWords(filter.query)
    return filter { document ->
        (filter.folderId == null || document.folder?.id == filter.folderId) &&
            document.tags.count { it.id in filter.tagIds } == filter.tagIds.size &&
            (words.isEmpty() || document.has(words, texts))
    }
}

private fun DocumentSummary.has(words: List<String>, texts: TextMatches): Boolean {
    val names = (listOfNotNull(title, folder?.name) + tags.map { it.name }).map(::FoldedText)
    return words.all { word -> names.any { word in it } || id in texts.documentsByWord[word].orEmpty() }
}

/** The parts of [text] to highlight for a query, in order and without overlaps. */
internal fun highlights(text: String, query: String): List<IntRange> {
    val marked = BooleanArray(text.length)
    val folded = FoldedText(text)
    for (word in searchWords(query)) for (part in folded.find(word)) marked.fill(true, part.first, part.last + 1)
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
