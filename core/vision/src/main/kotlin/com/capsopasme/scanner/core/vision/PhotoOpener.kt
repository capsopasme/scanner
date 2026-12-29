package com.capsopasme.scanner.core.vision

import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.opencv.core.Mat
import org.opencv.imgcodecs.Imgcodecs

/** A photo in memory, turned upright. */
internal class OpenPhoto(val image: Mat, val focalLength35mm: Double?)

/** Reads photos. A 12-megapixel one takes 36 MB, so only one is ever open at a time. */
@Singleton
internal class PhotoOpener @Inject constructor(@param:VisionDispatcher private val dispatcher: CoroutineDispatcher) {
    private val oneAtATime = Mutex()

    /**
     * Runs [block] with the photo, which is gone afterwards. [neededLongSide] can tell from the photo's
     * width and height how many pixels are enough. If it has at least twice as many, it is shrunk while
     * being read, which is several times faster.
     *
     * @throws IOException if the photo cannot be read.
     */
    suspend fun <R> open(
        photo: File,
        neededLongSide: (width: Int, height: Int) -> Int = { _, _ -> Int.MAX_VALUE },
        block: suspend MatScope.(OpenPhoto) -> R,
    ): R =
        oneAtATime.withLock {
            withContext(dispatcher) {
                OpenCv.ensureLoaded()
                val exif = ExifInterface(photo)
                val isSideways = exif.rotationDegrees % 180 != 0
                val stored = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0) to exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
                val (width, height) = if (isSideways) stored.second to stored.first else stored
                val longSide = if (width > 0 && height > 0) neededLongSide(width, height) else Int.MAX_VALUE
                matScope {
                    // Turns the photo upright as its EXIF data says.
                    val image = own(Imgcodecs.imread(photo.path, readMode(width, height, longSide)))
                    if (image.empty()) throw IOException("Cannot read ${photo.name}")
                    val focalLength = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0.0)
                    block(OpenPhoto(image, focalLength.takeIf { it > 0 }))
                }
            }
        }

    private fun readMode(width: Int, height: Int, longSide: Int): Int {
        val pixels = width.toLong() * height
        return reductions.firstOrNull { (factor, _) ->
            pixels > MAX_PIXELS * factor * factor / 4 || maxOf(width, height) / factor >= longSide
        }?.second ?: Imgcodecs.IMREAD_COLOR
    }

    private companion object {
        /**
         * Above what phone cameras deliver by default, 12 megapixels, with room to spare. A photo of 200
         * megapixels would take 600 MB.
         */
        const val MAX_PIXELS = 25_000_000L

        val reductions = listOf(
            8 to Imgcodecs.IMREAD_REDUCED_COLOR_8,
            4 to Imgcodecs.IMREAD_REDUCED_COLOR_4,
            2 to Imgcodecs.IMREAD_REDUCED_COLOR_2,
        )
    }
}
