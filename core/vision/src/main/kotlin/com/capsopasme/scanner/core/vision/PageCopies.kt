package com.capsopasme.scanner.core.vision

import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.opencv.core.MatOfInt
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc

/** Writes pages again, smaller or in another format. */
interface PageCopies {
    /**
     * Writes [page] to [target] as a JPEG of the given [quality], from 1 to 100. It is shrunk to [longSide]
     * pixels if it is larger.
     *
     * @throws IOException if the page cannot be read, or storage is full.
     */
    suspend fun jpeg(page: File, target: File, longSide: Int, quality: Int)

    /** The same as a PNG, which loses nothing more. */
    suspend fun png(page: File, target: File, longSide: Int)
}

internal class DefaultPageCopies @Inject constructor(@param:VisionDispatcher private val dispatcher: CoroutineDispatcher) : PageCopies {
    override suspend fun jpeg(page: File, target: File, longSide: Int, quality: Int) =
        copy(page, target, longSide, Imgcodecs.IMWRITE_JPEG_QUALITY, quality, Imgcodecs.IMWRITE_JPEG_OPTIMIZE, 1)

    override suspend fun png(page: File, target: File, longSide: Int) = copy(page, target, longSide, Imgcodecs.IMWRITE_PNG_COMPRESSION, 6)

    private suspend fun copy(page: File, target: File, longSide: Int, vararg options: Int) = withContext(dispatcher) {
        OpenCv.ensureLoaded()
        matScope {
            // Pages without colour stay that way, and take less space for it.
            val image = own(Imgcodecs.imread(page.path, Imgcodecs.IMREAD_ANYCOLOR))
            if (image.empty()) throw IOException("Cannot read ${page.name}")
            val scale = longSide / maxOf(image.cols(), image.rows()).toDouble()
            if (scale < 1) Imgproc.resize(image, image, Size(), scale, scale, Imgproc.INTER_AREA)
            if (!Imgcodecs.imwrite(target.path, image, own(MatOfInt(*options)))) throw IOException("Cannot write ${target.name}")
        }
    }
}
