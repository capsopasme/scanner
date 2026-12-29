package com.capsopasme.scanner.core.data

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import kotlin.math.sqrt

/** Copies photos from other apps into the app's own storage. */
internal fun interface PhotoReader {
    /**
     * Returns the photo as a JPEG file, which belongs to the caller.
     *
     * @throws IOException if the photo cannot be read.
     */
    fun read(photo: Uri): File
}

internal class AndroidPhotoReader @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:CaptureFolder private val folder: File,
) : PhotoReader {
    override fun read(photo: Uri): File {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create the capture folder")
        val file = File(folder, "${UUID.randomUUID()}.jpg")
        try {
            val resolver = context.contentResolver
            // JPEGs are copied as they are, which keeps their quality and the lens data in them.
            if (resolver.isJpeg(photo)) resolver.copy(photo, file) else convert(ImageDecoder.createSource(resolver, photo), file)
            return file
        } catch (e: IOException) {
            file.delete()
            throw e
        } catch (e: SecurityException) {
            // The other app has taken back its permission to read the photo.
            file.delete()
            throw IOException("No access to the photo", e)
        }
    }

    private fun ContentResolver.open(photo: Uri) = openInputStream(photo) ?: throw IOException("The photo is gone")

    /** Looks at the content, since the type another app claims is not always right. */
    private fun ContentResolver.isJpeg(photo: Uri): Boolean = open(photo).use { input ->
        JPEG_START.all { input.read() == it }
    }

    private fun ContentResolver.copy(photo: Uri, file: File) =
        open(photo).use { input -> file.outputStream().use { input.copyTo(it) } }

    /** HEIC, WebP, PNG and whatever else the phone can show. */
    private fun convert(source: ImageDecoder.Source, file: File) {
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            // Pixels are read back for saving, which a hardware bitmap does not allow.
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val pixels = info.size.width.toDouble() * info.size.height
            if (pixels > MAX_PIXELS) {
                val scale = sqrt(MAX_PIXELS / pixels)
                decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
            }
        }
        try {
            val written = file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
            if (!written) throw IOException("Cannot convert the photo")
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        val JPEG_START = intArrayOf(0xFF, 0xD8, 0xFF)
        const val MAX_PIXELS = 16_000_000.0
        const val QUALITY = 95
    }
}
