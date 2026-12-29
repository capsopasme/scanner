package com.capsopasme.scanner.core.pdf

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A page size in PDF points (1/72 inch). */
data class PdfPageSize(val width: Double, val height: Double) {
    /** This sheet, turned so that an image of the given size fits best. */
    fun orientedLike(imageWidth: Int, imageHeight: Int): PdfPageSize =
        if ((imageWidth > imageHeight) == (width > height)) this else PdfPageSize(height, width)

    companion object {
        val A4 = PdfPageSize(595.276, 841.89)
        val Letter = PdfPageSize(612.0, 792.0)

        /** How far a scan's proportions may be off and still count as a standard sheet. */
        private const val TOLERANCE = 0.02

        /**
         * Picks the sheet a scan was most likely made from. Anything that is neither A4 nor Letter
         * keeps its own proportions, as long as the long side of an A4 sheet.
         */
        fun forImage(width: Int, height: Int): PdfPageSize {
            require(width > 0 && height > 0) { "Image has no size: $width x $height" }
            val landscape = width > height
            val ratio = max(width, height).toDouble() / min(width, height)
            val portrait = listOf(A4, Letter)
                .map { it to abs(ratio / (it.height / it.width) - 1) }
                .filter { (_, error) -> error <= TOLERANCE }
                .minByOrNull { (_, error) -> error }?.first
                ?: PdfPageSize(A4.height / ratio, A4.height)
            return if (landscape) PdfPageSize(portrait.height, portrait.width) else portrait
        }
    }
}
