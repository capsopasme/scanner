package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageLook
import com.capsopasme.scanner.core.model.Quad
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc

/** The files a page is written to. */
class PageOutput(
    /** A JPEG, for the screen and for most exports. */
    val image: File,
    /** A PNG with one bit per pixel, written for black-and-white pages only. */
    val bilevel: File,
)

/** A page as it was written. [edit] has the values that were found along the way. */
data class RenderedPage(val edit: PageEdit, val size: PageSize)

/** The result of turning a new photo into a page. */
data class ProcessedPage(val page: RenderedPage, val outlineFound: Boolean)

/** Turns photos into flat, clean pages. */
interface PageProcessor {
    /**
     * Finds the page in [photo], flattens it, turns it so that its text is upright and level, and writes it to
     * [output].
     *
     * When no page stands out in the photo, [fallback] is used, and the whole photo if that is null.
     *
     * @throws IOException if the photo cannot be read or the page cannot be written.
     */
    suspend fun process(photo: File, output: PageOutput, fallback: Quad? = null, look: PageLook = PageLook()): ProcessedPage

    /**
     * Makes a page from [photo] exactly as [edit] says. With [straighten], its tilt is worked out anew,
     * which is needed when the outline has changed.
     *
     * @throws IOException if the photo cannot be read or the page cannot be written.
     */
    suspend fun render(photo: File, output: PageOutput, edit: PageEdit, straighten: Boolean = false): RenderedPage

    /**
     * Finds the page in [photo], or returns null when none stands out.
     *
     * @throws IOException if the photo cannot be read.
     */
    suspend fun findOutline(photo: File): Quad?
}

@Singleton
internal class DefaultPageProcessor @Inject constructor(
    private val model: CornerModel,
    private val photos: PhotoOpener,
    text: TextModels,
) : PageProcessor {
    private val orientation = PageOrientation(text)
    private val finder = OutlineFinder(OutlineFinder.Profile.Still)

    override suspend fun process(photo: File, output: PageOutput, fallback: Quad?, look: PageLook): ProcessedPage =
        photos.open(photo) { opened ->
            val found = findOutline(opened.image)
            currentCoroutineContext().ensureActive()
            val edit = PageEdit(found ?: fallback ?: Quad.Full, look = look)
            ProcessedPage(renderTo(output, opened, edit, Straighten.TextUpright), found != null)
        }

    override suspend fun render(photo: File, output: PageOutput, edit: PageEdit, straighten: Boolean): RenderedPage =
        photos.open(photo) { opened -> renderTo(output, opened, edit, if (straighten) Straighten.Tilt else Straighten.No) }

    override suspend fun findOutline(photo: File): Quad? = photos.open(photo) { opened -> findOutline(opened.image) }

    private enum class Straighten { No, Tilt, TextUpright }

    private suspend fun MatScope.renderTo(
        output: PageOutput, photo: OpenPhoto, requested: PageEdit, straighten: Straighten,
    ): RenderedPage {
        val flat = PageGeometry.size(requested.outline, photo.image.cols(), photo.image.rows(), photo.focalLength35mm)
        val edit = if (straighten == Straighten.No) requested else straightened(photo.image, requested, flat, straighten)
        currentCoroutineContext().ensureActive()
        val page = own(PageWarp.flatten(photo.image, edit, flat))
        release(photo.image)
        currentCoroutineContext().ensureActive()
        val enhanced = PageEnhancer.enhance(page, edit.look) { Lighting.of(page) }
        if (enhanced.image !== page) own(enhanced.image)
        enhanced.bilevel?.let(::own)
        if (enhanced.image !== page) release(page)
        currentCoroutineContext().ensureActive()
        enhanced.bilevel?.let { write(it, output.bilevel, Imgcodecs.IMWRITE_PNG_BILEVEL, 1) }
        write(enhanced.image, output.image, Imgcodecs.IMWRITE_JPEG_QUALITY, JPEG_QUALITY, Imgcodecs.IMWRITE_JPEG_OPTIMIZE, 1)
        return RenderedPage(edit, PageWarp.turned(flat, edit))
    }

    private fun straightened(photo: Mat, edit: PageEdit, flat: PageSize, how: Straighten): PageEdit {
        val tilt = preview(photo, edit.outline, flat, TextSkew.LONG_SIDE, ::tilt)
        if (how == Straighten.Tilt) return edit.copy(tilt = tilt)
        val quarterTurns = preview(photo, edit.outline, flat, PageOrientation.LONG_SIDE, orientation::quarterTurns)
        return edit.copy(tilt = tilt, quarterTurns = quarterTurns)
    }

    /** Hands a small copy of the flat page to [look]. */
    private fun <R> preview(photo: Mat, outline: Quad, flat: PageSize, longSide: Int, look: (Mat) -> R): R = matScope {
        val shrink = minOf(1.0, longSide / maxOf(flat.width, flat.height).toDouble())
        val small = mat()
        resize(photo, small, shrink)
        val size = PageSize((flat.width * shrink).roundToInt(), (flat.height * shrink).roundToInt())
        look(own(PageWarp.flatten(small, PageEdit(outline), size)))
    }

    /** How far to turn the page so that its text is level, or 0 when it is, or when there is any doubt. */
    private fun tilt(page: Mat): Float {
        val estimate = TextSkew.estimate(page)
        return if (estimate == null || estimate.confidence < TextSkew.CERTAIN || abs(estimate.tilt) < TextSkew.WORTH_TURNING) {
            0f
        } else {
            estimate.tilt
        }
    }

    private fun findOutline(image: Mat): Quad? = matScope {
        val longSide = maxOf(image.cols(), image.rows()).toDouble()
        val overview = mat()
        resize(image, overview, minOf(1.0, OVERVIEW_SIZE / longSide))
        val input = mat()
        Imgproc.resize(overview, input, Size(CornerModel.INPUT_SIZE, CornerModel.INPUT_SIZE), 0.0, 0.0, Imgproc.INTER_LINEAR)
        val views = List(VIEWS) { turn -> model.run(own(turned(input, -turn))).rotated(turn) }

        val small = mat()
        resize(overview, small, minOf(1.0, EDGE_SIZE / maxOf(overview.cols(), overview.rows())))
        val outline = finder.find(small, views)?.takeIf { it.score >= MIN_SCORE } ?: return@matScope null
        sharpen(image, outline.quad)
    }

    /** Places the corners again on a much larger image, to within about a pixel of the paper's edge. */
    private fun sharpen(image: Mat, outline: Quad): Quad = matScope {
        val large = mat()
        resize(image, large, minOf(1.0, SHARPEN_SIZE / maxOf(image.cols(), image.rows())))
        Imgproc.cvtColor(large, large, Imgproc.COLOR_BGR2Lab)
        Imgproc.GaussianBlur(large, large, Size(5.0, 5.0), 0.0)
        val edges = EdgeMap().apply { load(large) }
        val refined = edges.refine(outline, SHARPEN_REACH)
        // This step only adds precision. A corner that wants to move further has found another edge.
        val better = refined.maxCornerDistance(outline) <= MAX_SHARPEN_SHIFT &&
            edges.support(refined, 1).mean >= edges.support(outline, 1).mean
        if (better) refined else outline
    }

    private fun resize(source: Mat, target: Mat, scale: Double) {
        Imgproc.resize(source, target, Size(), scale, scale, Imgproc.INTER_AREA)
    }

    /** Writes to a temporary file first, so a crash never leaves half a page behind. */
    private fun write(page: Mat, output: File, vararg options: Int) = matScope {
        val partial = File(output.parentFile, "${output.nameWithoutExtension}.partial.${output.extension}")
        if (!Imgcodecs.imwrite(partial.path, page, own(MatOfInt(*options))) || !partial.renameTo(output)) {
            partial.delete()
            throw IOException("Cannot write ${output.name}")
        }
    }

    private companion object {
        const val VIEWS = 4
        const val OVERVIEW_SIZE = 1024.0
        const val EDGE_SIZE = 640.0
        const val SHARPEN_SIZE = 1600.0
        const val SHARPEN_REACH = 4
        const val MAX_SHARPEN_SHIFT = 0.004f
        const val MIN_SCORE = 4.0f
        const val JPEG_QUALITY = 92
    }
}
