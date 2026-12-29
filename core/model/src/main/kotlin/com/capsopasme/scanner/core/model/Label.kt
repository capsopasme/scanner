package com.capsopasme.scanner.core.model

/** A name documents are sorted under. */
sealed interface Label {
    val id: String
    val name: String
}

/** A document is in one folder at most. */
data class Folder(override val id: String, override val name: String) : Label

/** A document can have any number of tags. */
data class Tag(override val id: String, override val name: String) : Label
