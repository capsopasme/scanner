package com.capsopasme.scanner.core.vision

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageLook
import com.capsopasme.scanner.core.model.Quad
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/** What a page would look like. [paper] is the colour of its background. */
data class PreviewImage(val bitmap: Bitmap, val paper: Int)

/** Shows changes to a page before they are made. */
interface PagePreviews {
    /**
     * Prepares the page that [outline] marks in [photo], at about the size of a phone's screen.
     *
     * @throws IOException if the photo cannot be read.
     */
    suspend fun open(photo: File, outline: Quad): PagePreview
}

/** One page, without turns or tilt, which are cheaper to apply while drawing. Holds no resources to be closed. */
interface PagePreview {
    /** Made with the same steps as the final page. No larger than [maxSide]. */
    suspend fun render(look: PageLook, maxSide: Int = Int.MAX_VALUE): PreviewImage

    /** The tilt that makes the page's text level, or null when no clear lines were found. */
    suspend fun findTilt(): Float?
}

internal class DefaultPagePreviews @Inject constructor(
    private val photos: PhotoOpener,
    @param:VisionDispatcher private val dispatcher: CoroutineDispatcher,
) : PagePreviews {
    override suspend fun open(photo: File, outline: Quad): PagePreview = photos.open(
        photo,
        neededLongSide = { width, height ->
            // The page may fill only part of the photo.
            val page = PageGeometry.size(outline, width, height)
            (SIZE.toDouble() * maxOf(width, height) / maxOf(page.width, page.height)).toInt()
        },
    ) { opened ->
        val full = PageGeometry.size(outline, opened.image.cols(), opened.image.rows(), opened.focalLength35mm)
        val flat = own(PageWarp.flatten(opened.image, PageEdit(outline), full))
        val shrink = minOf(1.0, SIZE / maxOf(full.width, full.height).toDouble())
        val small = mat()
        Imgproc.resize(flat, small, Size(), shrink, shrink, Imgproc.INTER_AREA)
        // Kept on the Java heap, so that nothing leaks however the screen is left.
        val pixels = ByteArray(small.total().toInt() * 3).also { small.get(0, 0, it) }
        DefaultPagePreview(pixels, small.cols(), small.rows(), dispatcher)
    }

    private companion object {
        const val SIZE = 1600
    }
}

private class DefaultPagePreview(
    private val pixels: ByteArray,
    private val width: Int,
    private val height: Int,
    private val dispatcher: CoroutineDispatcher,
) : PagePreview {
    private val lighting by lazy { use { Lighting.of(it) } }

    override suspend fun render(look: PageLook, maxSide: Int): PreviewImage = withContext(dispatcher) {
        use { page ->
            val enhanced = PageEnhancer.enhance(page, look) { lighting }
            enhanced.bilevel?.release()
            val image = if (enhanced.image === page) page else own(enhanced.image)
            val shrink = maxSide / maxOf(width, height).toDouble()
            if (shrink < 1) Imgproc.resize(image, image, Size(), shrink, shrink, Imgproc.INTER_AREA)
            val paper = PageWarp.paperColor(image).`val`.map(Double::toInt)
            val isGray = image.channels() == 1
            PreviewImage(
                bitmap(image, isGray),
                if (isGray) Color.rgb(paper[0], paper[0], paper[0]) else Color.rgb(paper[2], paper[1], paper[0]),
            )
        }
    }

    override suspend fun findTilt(): Float? = withContext(dispatcher) {
        use { page ->
            val shrink = TextSkew.LONG_SIDE / maxOf(width, height).toDouble()
            val small = mat()
            Imgproc.resize(page, small, Size(), shrink, shrink, if (shrink < 1) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR)
            TextSkew.estimate(small)?.takeIf { it.confidence >= TextSkew.LIKELY }?.tilt
        }
    }

    private inline fun <R> use(block: MatScope.(Mat) -> R): R = matScope {
        block(own(Mat(height, width, CvType.CV_8UC3)).apply { put(0, 0, pixels) })
    }

    private fun MatScope.bitmap(image: Mat, isGray: Boolean): Bitmap {
        val colors = mat()
        Imgproc.cvtColor(image, colors, if (isGray) Imgproc.COLOR_GRAY2RGBA else Imgproc.COLOR_BGR2RGBA)
        val bytes = ByteArray(colors.total().toInt() * 4).also { colors.get(0, 0, it) }
        val bitmap = createBitmap(colors.cols(), colors.rows())
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
        return bitmap
    }
}
