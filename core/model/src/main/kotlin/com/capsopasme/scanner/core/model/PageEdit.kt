package com.capsopasme.scanner.core.model

/** How a page's picture is cleaned up. */
enum class PageFilter(
    /** What is stored for a page, so it must never change. */
    val key: String,
) {
    /** The photo's own colours. */
    Original("original"),

    /** White paper, dark ink, strong colours. */
    Magic("magic"),

    /** Natural colours, without shadows and reflections. */
    NoShadow("no_shadow"),
    Grayscale("grayscale"),

    /** Black ink on white paper, and nothing in between. */
    BlackWhite("black_white"),
    ;

    companion object {
        /** A key from a newer version of the app shows the page as it was photographed. */
        fun of(key: String): PageFilter = entries.firstOrNull { it.key == key } ?: Original
    }
}

/** A filter with its fine-tuning. [brightness] and [contrast] run from -100 to 100. */
data class PageLook(val filter: PageFilter = PageFilter.Original, val brightness: Int = 0, val contrast: Int = 0) {
    init {
        require(brightness in Range && contrast in Range) { "Out of range: $this" }
    }

    companion object {
        val Range = -100..100
    }
}

/** Everything that turns a photo into a page. The photo itself is never changed, so all of it can be undone. */
data class PageEdit(
    val outline: Quad,
    /** Clockwise, from 0 to 3. */
    val quarterTurns: Int = 0,
    /** Degrees the page is turned clockwise, on top of the quarter turns, to make its text level. */
    val tilt: Float = 0f,
    val look: PageLook = PageLook(),
) {
    init {
        require(quarterTurns in 0..3) { "Out of range: $quarterTurns quarter turns" }
        require(tilt in -MAX_TILT..MAX_TILT) { "Out of range: a tilt of $tilt" }
    }

    companion object {
        const val MAX_TILT = 10f
    }
}
