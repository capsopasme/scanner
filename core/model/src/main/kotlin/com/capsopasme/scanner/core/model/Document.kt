package com.capsopasme.scanner.core.model

import java.io.File
import java.time.Instant

/** One row of the document list. */
data class DocumentSummary(
    val id: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val pageCount: Int,
    /** The first page, or null while the document has none. */
    val cover: File?,
)

data class Document(
    val id: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val pages: List<Page>,
)

/**
 * A scanned page. The camera's photo is never altered: [outline] records how it was cropped,
 * and [image] is the result, which can be made again at any time.
 */
data class Page(
    val id: String,
    val documentId: String,
    val original: File,
    val image: File,
    val outline: Quad,
    val width: Int,
    val height: Int,
)
