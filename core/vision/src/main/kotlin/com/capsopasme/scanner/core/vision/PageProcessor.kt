package com.capsopasme.scanner.core.vision

import androidx.exifinterface.media.ExifInterface
import com.capsopasme.scanner.core.model.Quad
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.geometry.Geometry
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc

/** The result of turning a photo into a flat page. */
data class ProcessedPage(val outline: Quad, val width: Int, val height: Int, val outlineFound: Boolean)

/** Turns photos of pages into flat page images. */
interface PageProcessor {
    /**
     * Finds the page in [photo], flattens it and writes it to [output] as a JPEG.
     *
     * When no page stands out in the photo, [fallback] is used, and the whole photo if that is null.
     *
     * @throws IOException if the photo cannot be read or the page cannot be written.
     */
    suspend fun process(photo: File, output: File, fallback: Quad? = null): ProcessedPage

    /**
     * Flattens [photo] along the given [outline] and writes the page to [output] as a JPEG.
     *
     * @throws IOException if the photo cannot be read or the page cannot be written.
     */
    suspend fun crop(photo: File, output: File, outline: Quad): PageSize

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
    @param:VisionDispatcher private val dispatcher: CoroutineDispatcher,
) : PageProcessor {
    private val finder = OutlineFinder(OutlineFinder.Profile.Still)

    /** A 12-megapixel photo takes 36 MB, so only one is ever open at a time. */
    private val oneAtATime = Mutex()

    override suspend fun process(photo: File, output: File, fallback: Quad?): ProcessedPage = open(photo) { opened ->
        val found = findOutline(opened.image)
        currentCoroutineContext().ensureActive()
        val outline = found ?: fallback ?: Quad.Full
        val size = cropTo(output, opened, outline)
        ProcessedPage(outline, size.width, size.height, found != null)
    }

    override suspend fun crop(photo: File, output: File, outline: Quad): PageSize =
        open(photo) { opened -> cropTo(output, opened, outline) }

    override suspend fun findOutline(photo: File): Quad? = open(photo) { opened -> findOutline(opened.image) }

    private class OpenPhoto(val image: Mat, val focalLength35mm: Double?)

    private suspend fun <R> open(photo: File, block: suspend MatScope.(OpenPhoto) -> R): R = oneAtATime.withLock {
        withContext(dispatcher) {
            OpenCv.ensureLoaded()
            val exif = ExifInterface(photo)
            val pixels = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0).toLong() *
                exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
            matScope {
                // Turns the photo upright as its EXIF data says.
                val image = own(Imgcodecs.imread(photo.path, readMode(pixels)))
                if (image.empty()) throw IOException("Cannot read ${photo.name}")
                block(OpenPhoto(image, exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0.0).takeIf { it > 0 }))
            }
        }
    }

    /** A 200-megapixel photo would take 600 MB, so very large ones are shrunk while being decoded. */
    private fun readMode(pixels: Long): Int = when {
        pixels <= MAX_PIXELS -> Imgcodecs.IMREAD_COLOR
        pixels <= MAX_PIXELS * 4 -> Imgcodecs.IMREAD_REDUCED_COLOR_2
        pixels <= MAX_PIXELS * 16 -> Imgcodecs.IMREAD_REDUCED_COLOR_4
        else -> Imgcodecs.IMREAD_REDUCED_COLOR_8
    }

    private suspend fun MatScope.cropTo(output: File, photo: OpenPhoto, outline: Quad): PageSize {
        val size = PageGeometry.size(outline, photo.image.cols(), photo.image.rows(), photo.focalLength35mm)
        val page = own(flatten(photo.image, outline, size))
        release(photo.image)
        currentCoroutineContext().ensureActive()
        write(page, output)
        return size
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

    private fun flatten(image: Mat, outline: Quad, size: PageSize): Mat = matScope {
        val width = image.cols().toDouble()
        val height = image.rows().toDouble()
        val from = own(MatOfPoint2f(*outline.corners.map { Point(it.x * width, it.y * height) }.toTypedArray()))
        val right = size.width.toDouble()
        val bottom = size.height.toDouble()
        val to = own(MatOfPoint2f(Point(0.0, 0.0), Point(right, 0.0), Point(right, bottom), Point(0.0, bottom)))
        val transform = own(Geometry.getPerspectiveTransform(from, to))
        // Outlines describe the edges of pixels, while OpenCV measures from their centres.
        val toCentre = own(shift(-0.5))
        val fromCentre = own(shift(0.5))
        val centred = mat()
        val nothing = mat()
        Core.gemm(transform, fromCentre, 1.0, nothing, 0.0, centred)
        Core.gemm(toCentre, centred, 1.0, nothing, 0.0, transform)
        val page = Mat()
        Imgproc.warpPerspective(
            image, page, transform, Size(right, bottom), Imgproc.INTER_CUBIC, Core.BORDER_REPLICATE,
        )
        page
    }

    private fun shift(by: Double): Mat = Mat.eye(3, 3, CvType.CV_64F).apply {
        put(0, 2, by)
        put(1, 2, by)
    }

    /** Writes to a temporary file first, so a crash never leaves half a page behind. */
    private fun write(page: Mat, output: File) = matScope {
        val partial = File(output.parentFile, "${output.nameWithoutExtension}.partial.jpg")
        val quality = own(MatOfInt(Imgcodecs.IMWRITE_JPEG_QUALITY, JPEG_QUALITY, Imgcodecs.IMWRITE_JPEG_OPTIMIZE, 1))
        if (!Imgcodecs.imwrite(partial.path, page, quality) || !partial.renameTo(output)) {
            partial.delete()
            throw IOException("Cannot write ${output.name}")
        }
    }

    private companion object {
        /** Above what phone cameras deliver by default, 12 megapixels, with room to spare. */
        const val MAX_PIXELS = 25_000_000L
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
