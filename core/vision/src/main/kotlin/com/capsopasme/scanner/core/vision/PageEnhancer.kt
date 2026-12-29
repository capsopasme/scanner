package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.PageLook
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/** The result of a filter. The caller frees both. */
internal class EnhancedPage(
    /** In colour this is the page that was passed in, changed in place. */
    val image: Mat,
    /** Black-and-white pages only: the same page with nothing but black and white, often in finer detail. */
    val bilevel: Mat? = null,
)

/** Applies filters to flattened pages. What each one is meant to do, and how well, is in docs/enhancement.md. */
internal object PageEnhancer {
    /**
     * Uses up [page]: afterwards, only the result is of use. [lighting] is asked for only by filters that
     * need it, and can be kept to try several on copies of one page.
     */
    inline fun enhance(page: Mat, look: PageLook, lighting: () -> Lighting): EnhancedPage = when (look.filter) {
        PageFilter.Original -> EnhancedPage(tuned(page, look))
        PageFilter.Magic -> EnhancedPage(tuned(magic(page, lighting()), look))
        PageFilter.NoShadow -> EnhancedPage(tuned(noShadow(page, lighting()), look))
        PageFilter.Grayscale -> EnhancedPage(tuned(grayscale(page, lighting()), look))
        PageFilter.BlackWhite -> blackWhite(page, lighting(), look.brightness / 100f)
    }

    fun magic(page: Mat, lighting: Lighting): Mat = matScope {
        val result = Levels.stretch(page, lighting, lighting.ink, MAGIC_WHITE)
        val soft = mat()
        Imgproc.GaussianBlur(result, soft, Size(), maxOf(.8, longSide(page) / 1600))
        Core.addWeighted(result, 1 + SHARPEN, soft, -SHARPEN, 0.0, result)
        result
    }

    /** Keeps the colour of the paper, only brighter if the photo was dark. */
    fun noShadow(page: Mat, lighting: Lighting): Mat {
        val brighten = (GOOD_LIGHT / lighting.paper.average().toFloat()).coerceIn(1f, MAX_BRIGHTEN)
        return Levels.stretch(page, lighting, 0f, 1f, FloatArray(3) { min(lighting.paper[it] * brighten, 250f) })
    }

    fun grayscale(page: Mat, lighting: Lighting): Mat =
        Levels.stretch(page, lighting, lighting.ink * .6f, GRAY_WHITE, asGray = true)

    /**
     * Decides for every spot whether it is ink, halfway between the paper and the darkest ink nearby.
     * That is where the edge of a blurred stroke really is, so strokes keep their width.
     *
     * [lighter], from -1 to 1, moves the decision: up to drop faint marks, down to keep more of them.
     */
    fun blackWhite(page: Mat, lighting: Lighting, lighter: Float): EnhancedPage = matScope {
        val tone = own(inkTone(page, lighting))
        val (limits, paleLimits) = thresholds(tone, lighting, lighter)
        own(limits)
        own(paleLimits)
        // Pale lines are only a little darker than what is right beside them. The neighbourhood is no
        // wider than a stroke, so that the blurred edges of dark strokes do not count as pale lines.
        val beside = mat()
        Imgproc.GaussianBlur(tone, beside, Size(), maxOf(1.0, longSide(tone) / 1400))
        // Opens the gaps between the strokes of small letters and characters.
        val sharp = mat()
        Core.addWeighted(tone, 2.0, beside, -1.0, 0.0, sharp)
        val step = .05f + if (lighter > 0) .20f * lighter else .03f * lighter
        Core.subtract(beside, Scalar.all(step * 255.0), beside)
        // Edges are placed between pixels: twice the detail makes letters smooth, and costs little in a PDF.
        val scale = if (tone.total() * 4 <= MAX_BILEVEL_PIXELS) 2 else 1
        val size = Size(tone.cols() * scale.toDouble(), tone.rows() * scale.toDouble())
        val bilevel = Mat(size, CvType.CV_8UC1)
        val fine = mat()
        val limit = mat()
        val pale = mat()
        val paleLimit = mat()
        Levels.strips(bilevel.rows()) { from, to ->
            Levels.enlarge(sharp, fine, size, from, to, Imgproc.INTER_CUBIC)
            Levels.enlarge(beside, pale, size, from, to)
            Levels.enlarge(paleLimits, paleLimit, size, from, to)
            Core.min(pale, paleLimit, pale)
            Levels.enlarge(limits, limit, size, from, to)
            Core.max(limit, pale, limit)
            Core.compare(fine, limit, own(bilevel.rowRange(from, to)), Core.CMP_GT)
        }
        val image = Mat()
        // On the screen, soft edges look sharper than jagged ones.
        Imgproc.resize(bilevel, image, tone.size(), 0.0, 0.0, Imgproc.INTER_AREA)
        EnhancedPage(image, bilevel)
    }

    /** Brightness, but with coloured ink nearly as dark as black: yellow text must not vanish. */
    private fun inkTone(page: Mat, lighting: Lighting): Mat = matScope {
        val even = Levels.stretch(page, lighting, 0f, 1f)
        val tone = Mat(even.rows(), even.cols(), CvType.CV_8UC1)
        val gray = mat()
        val darkest = mat()
        val channel = mat()
        Levels.strips(even.rows()) { from, to ->
            val strip = own(even.rowRange(from, to))
            Imgproc.cvtColor(strip, gray, Imgproc.COLOR_BGR2GRAY)
            Core.extractChannel(strip, darkest, 0)
            for (c in 1..2) {
                Core.extractChannel(strip, channel, c)
                Core.min(darkest, channel, darkest)
            }
            Core.addWeighted(gray, .5, darkest, .5, 0.0, own(tone.rowRange(from, to)))
        }
        // Not needed any more, and the largest image by far.
        even.release()
        Imgproc.GaussianBlur(tone, tone, Size(), maxOf(.5, longSide(tone) / 2500))
        tone
    }

    /**
     * Small maps of the brightness, from 0 to 255, below which a spot is ink: one for all of it, and one
     * for spots that are also darker than what is right beside them.
     */
    private fun thresholds(tone: Mat, lighting: Lighting, lighter: Float): Pair<Mat, Mat> = matScope {
        val shrink = min(1.0, MAP_SIZE / longSide(tone))
        val spots = mat()
        Imgproc.resize(tone, spots, Size(), shrink, shrink, Imgproc.INTER_NEAREST)
        val average = mat()
        Imgproc.resize(tone, average, Size(), shrink, shrink, Imgproc.INTER_AREA)
        val size = longSide(spots)
        val brush = own(ellipse((size / 70).toInt()))
        val spread = brush.cols() / 3.0

        val darkest = mat()
        Imgproc.erode(spots, darkest, brush)
        Imgproc.GaussianBlur(darkest, darkest, Size(), spread)
        val brightest = mat()
        Imgproc.erode(spots, brightest, own(ellipse(3)))
        Imgproc.dilate(brightest, brightest, brush)
        Imgproc.GaussianBlur(brightest, brightest, Size(), spread)
        // What most of the surroundings look like: paper, or the inside of a coloured box.
        val ground = own(surroundings(average, size))
        // The same without its text, for paper that is densely printed.
        val cleared = mat()
        Imgproc.morphologyEx(average, cleared, Imgproc.MORPH_CLOSE, own(ellipse((size / 90).toInt())))
        val clearGround = own(surroundings(cleared, size))

        val dark = shares(darkest)
        val bright = shares(brightest)
        val base = shares(ground)
        val blank = shares(clearGround)
        val noise = noise(lighting, spots.size())
        val faint = 1 - lighting.ink
        // Each limit is a share of the darkness of the page's strongest ink.
        val clear = (.28f + .2f * lighter) * faint
        val pale = (.13f + if (lighter > 0) .4f * lighter else .08f * lighter) * faint
        val middle = .5f - .25f * lighter
        val limits = FloatArray(base.size) { i ->
            val paper = base[i]
            val below = paper - dark[i]
            val above = bright[i] - paper
            val onLight = min(dark[i] + below * middle, paper - clear * min(1f, paper / .7f))
            val onDark = when {
                // Light text on a dark area.
                above > below -> max(paper + above * middle, paper + .12f)
                // Dark text on a coloured box.
                below > .12f -> dark[i] + below * middle
                else -> middle
            }
            val isLight = smoothStep(.5f, .62f, paper)
            (onLight * isLight + onDark * (1 - isLight)) * 255
        }
        val paleLimits = FloatArray(base.size) { i -> if (base[i] > .5f) (max(base[i], blank[i]) - pale * noise[i]) * 255 else 0f }
        map(limits, spots.size()) to map(paleLimits, spots.size())
    }

    /** How much grainier each spot is than well-lit paper. Brightening a shadow brightens its noise as well. */
    private fun noise(lighting: Lighting, size: Size): FloatArray = matScope {
        val well = lighting.paper.sum()
        val grain = FloatArray(lighting.width * lighting.height) { i ->
            val light = lighting.white[i * 3] + lighting.white[i * 3 + 1] + lighting.white[i * 3 + 2]
            sqrt(well / light).coerceIn(1f, 2.5f)
        }
        val map = own(Mat(lighting.height, lighting.width, CvType.CV_32F)).apply { put(0, 0, grain) }
        Imgproc.resize(map, map, size, 0.0, 0.0, Imgproc.INTER_LINEAR)
        FloatArray(map.total().toInt()).also { map.get(0, 0, it) }
    }

    private fun map(values: FloatArray, size: Size): Mat = matScope {
        val map = own(Mat(size, CvType.CV_32F)).apply { put(0, 0, values) }
        Mat().also { map.convertTo(it, CvType.CV_8U) }
    }

    private fun surroundings(tone: Mat, size: Double): Mat = Mat().also {
        Imgproc.medianBlur(tone, it, (size * 31 / 1000).toInt().coerceAtLeast(3) or 1)
        Imgproc.GaussianBlur(it, it, Size(), size / 200)
    }

    private fun shares(map: Mat): FloatArray {
        val bytes = ByteArray(map.total().toInt()).also { map.get(0, 0, it) }
        return FloatArray(bytes.size) { (bytes[it].toInt() and 0xFF) / 255f }
    }

    /** Applies brightness and contrast to [page] itself. */
    fun tuned(page: Mat, look: PageLook): Mat = matScope {
        if (look.brightness == 0 && look.contrast == 0) return@matScope page
        val contrast = 1 + look.contrast / 100.0 * if (look.contrast > 0) 1.0 else .6
        val brightness = look.brightness / 100.0 * 70
        val table = own(Mat(1, 256, CvType.CV_8UC1))
        table.put(0, 0, ByteArray(256) { ((it - 128) * contrast + 128 + brightness).toInt().coerceIn(0, 255).toByte() })
        Core.LUT(page, table, page)
        page
    }

    private fun longSide(image: Mat) = maxOf(image.cols(), image.rows()).toDouble()

    /** Slightly grey paper, its texture and show-through from the back all become white. */
    private const val MAGIC_WHITE = .93f
    private const val GRAY_WHITE = .97f
    private const val SHARPEN = .6

    /** The brightness of paper in good light, and how far a dark photo is brightened to get there. */
    private const val GOOD_LIGHT = 238f
    private const val MAX_BRIGHTEN = 1.6f
    private const val MAP_SIZE = 1000.0
    private const val MAX_BILEVEL_PIXELS = 36_000_000L
}
