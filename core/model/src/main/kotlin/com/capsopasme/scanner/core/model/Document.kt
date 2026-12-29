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
    val folder: Folder? = null,
    val tags: List<Tag> = emptyList(),
)

data class Document(
    val id: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val pages: List<Page>,
    val folder: Folder? = null,
    val tags: List<Tag> = emptyList(),
)

/**
 * A scanned page. The camera's photo is never altered: [edit] records what was done to it, and [image]
 * is the result, which can be made again at any time.
 */
data class Page(
    val id: String,
    val documentId: String,
    val original: File,
    val image: File,
    /** Black-and-white pages only: the same page with one bit per pixel, for export. */
    val bilevel: File?,
    val edit: PageEdit,
    val width: Int,
    val height: Int,
)
