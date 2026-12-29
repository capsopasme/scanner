package com.capsopasme.scanner.core.vision

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/**
 * Multiplies each pixel of a page by one value and subtracts another, both taken from small maps that
 * are enlarged on the way.
 *
 * Works through the page in strips. In one go, the numbers in between would take 350 MB for a
 * 12-megapixel page.
 */
internal object Levels {
    private const val STRIP = 256

    /**
     * Evens out the light on [page], then stretches what is [black] or darker to black, and what is
     * [white] or brighter to [top]. Both are shares of the brightness of paper.
     *
     * The result replaces [page], since a second copy would double the memory. Only with [asGray] it is
     * a new, smaller image, and [page] stays as it was.
     */
    fun stretch(
        page: Mat, lighting: Lighting, black: Float, white: Float, top: FloatArray = FloatArray(3) { 255f },
        asGray: Boolean = false,
    ): Mat = matScope {
        val pixels = lighting.width * lighting.height
        val factors = FloatArray(pixels * 3)
        val offsets = FloatArray(pixels * 3)
        val range = white - black
        for (i in 0 until pixels) {
            val veil = lighting.veil?.get(i) ?: 0f
            for (c in 0..2) {
                factors[i * 3 + c] = top[c] / (lighting.white[i * 3 + c] * (1 - veil) * range)
                offsets[i * 3 + c] = top[c] * (veil / (1 - veil) + black) / range
            }
        }
        val factorMap = own(Mat(lighting.height, lighting.width, CvType.CV_32FC3)).apply { put(0, 0, factors) }
        val offsetMap = own(Mat(lighting.height, lighting.width, CvType.CV_32FC3)).apply { put(0, 0, offsets) }
        val result = if (asGray) Mat(page.rows(), page.cols(), CvType.CV_8UC1) else page
        val values = mat()
        val factor = mat()
        val offset = mat()
        strips(page.rows()) { from, to ->
            own(page.rowRange(from, to)).convertTo(values, CvType.CV_32F)
            enlarge(factorMap, factor, page.size(), from, to)
            enlarge(offsetMap, offset, page.size(), from, to)
            Core.multiply(values, factor, values)
            Core.subtract(values, offset, values)
            if (asGray) Imgproc.cvtColor(values, values, Imgproc.COLOR_BGR2GRAY)
            values.convertTo(own(result.rowRange(from, to)), CvType.CV_8U)
        }
        result
    }

    /** The brightness of everything on the page, with paper at 255 everywhere. */
    fun evenGray(page: Mat, lighting: Lighting): Mat = stretch(page, lighting, 0f, 1f, asGray = true)

    /** Calls [block] for each strip of an image with [rows] rows. */
    inline fun strips(rows: Int, size: Int = STRIP, block: (from: Int, to: Int) -> Unit) {
        for (from in 0 until rows step size) block(from, minOf(from + size, rows))
    }

    /** Enlarges [map] to [size], but only the rows between [from] and [to], so that strips meet without a seam. */
    fun enlarge(map: Mat, target: Mat, size: Size, from: Int, to: Int, interpolation: Int = Imgproc.INTER_LINEAR) = matScope {
        val x = map.cols() / size.width
        val y = map.rows() / size.height
        val back = own(Mat(2, 3, CvType.CV_64F))
        back.put(0, 0, x, 0.0, x / 2 - .5, 0.0, y, y * (from + .5) - .5)
        Imgproc.warpAffine(
            map, target, back, Size(size.width, (to - from).toDouble()),
            interpolation or Imgproc.WARP_INVERSE_MAP, Core.BORDER_REPLICATE,
        )
    }
}
