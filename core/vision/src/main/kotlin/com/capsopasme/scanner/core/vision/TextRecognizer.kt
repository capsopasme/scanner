package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.Lead
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.model.TextLine
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.imgcodecs.Imgcodecs

/** Reads the text on finished pages. */
interface TextRecognizer {
    /**
     * Reads the page in [image]. This takes seconds, so [betweenLines] is called again and again, and can
     * hold it up for as long as something else is more important.
     *
     * @throws IOException if the image cannot be read.
     */
    suspend fun read(image: File, betweenLines: suspend () -> Unit = {}): PageText

    /** Gets ready, so that the next page does not take longer than others. */
    suspend fun prepare()

    /** Frees the memory that is kept to be fast. */
    fun rest()
}

@Singleton
internal class DefaultTextRecognizer @Inject constructor(
    private val models: TextModels,
    @param:VisionDispatcher private val dispatcher: CoroutineDispatcher,
) : TextRecognizer {
    private val finder = LineFinder(models)
    private val reader = LineReader(models)

    override suspend fun read(image: File, betweenLines: suspend () -> Unit): PageText = withContext(dispatcher) {
        OpenCv.ensureLoaded()
        matScope {
            val page = own(Imgcodecs.imread(image.path, Imgcodecs.IMREAD_COLOR_BGR))
            if (page.empty()) throw IOException("Cannot read ${image.name}")
            val lines = finder.find(page, LONG_SIDE).mapNotNull { box ->
                betweenLines()
                currentCoroutineContext().ensureActive()
                readLine(page, box)?.let { (read, box) -> box to read }
            }
            arrange(lines, page)
        }
    }

    /** Text that runs up or down the page is read both ways, and the way that makes more sense counts. */
    private fun readLine(page: Mat, box: LineBox): Pair<LineText, LineBox>? =
        (if (box.isTall) listOf(box.turned(1), box.turned(3)) else listOf(box))
            .map { reader.read(page, it) to it }
            .maxBy { (read, _) -> read.confidence }
            .takeIf { (read, _) -> read.confidence >= MIN_CONFIDENCE }

    private fun arrange(lines: List<Pair<LineBox, LineText>>, page: Mat): PageText {
        val isVertical = lines.sumOf { (box, read) -> if (box.isTallOnPage()) read.text.length else -read.text.length } > 0
        val areas = lines.map { (box, _) -> Area.of(if (isVertical) onItsSide(box, page) else box) }
        val order = ReadingOrder.of(areas)
        return PageText(
            order.mapIndexed { i, entry ->
                val (box, read) = lines[entry.index]
                TextLine(read.text, box.normalized(page), read.stops, if (i == 0) Lead.NextRow else entry.lead)
            },
        )
    }

    private fun LineBox.isTallOnPage() =
        kotlin.math.abs(corners[1].y - corners[0].y) > kotlin.math.abs(corners[1].x - corners[0].x)

    /** Turns columns that are read from right to left into rows that are read from top to bottom. */
    private fun onItsSide(box: LineBox, page: Mat) = LineBox(box.corners.map { Point(it.y, page.cols() - it.x) })

    private fun LineBox.normalized(page: Mat): Quad {
        val (a, b, c, d) = corners.map { NormPoint((it.x / page.cols()).toFloat(), (it.y / page.rows()).toFloat()) }
        return Quad(a, b, c, d)
    }

    override suspend fun prepare() = withContext(dispatcher) { models.prepare() }

    override fun rest() = models.release()

    private companion object {
        /** Larger finds a little more small print, but takes much more memory. */
        const val LONG_SIDE = 1280

        /** Below this it is mostly patterns and drawings that were taken for text. */
        const val MIN_CONFIDENCE = 0.5
    }
}
