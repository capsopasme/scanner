package com.capsopasme.scanner

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.annotation.RequiresApi
import java.io.File

/**
 * Android's own reader can search and copy since version 15. On its own here, because older versions refuse
 * to load a test class that mentions what they do not have.
 */
@RequiresApi(35)
internal object PdfText {
    fun read(pdf: File): String = firstPage(pdf) { page -> page.textContents.joinToString("") { it.text } }

    /** The top left corner of the only place where [word] is, as parts of the page's width and height. */
    fun find(pdf: File, word: String): Pair<Float, Float> = firstPage(pdf) { page ->
        val place = page.searchText(word).single().bounds.single()
        place.left / page.width to place.top / page.height
    }

    private fun <T> firstPage(pdf: File, action: (PdfRenderer.Page) -> T): T =
        ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { file ->
            PdfRenderer(file).use { reader -> reader.openPage(0).use(action) }
        }
}
