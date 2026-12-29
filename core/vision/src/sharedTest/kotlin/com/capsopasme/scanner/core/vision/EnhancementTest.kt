package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.PageLook
import com.capsopasme.scanner.core.model.Quad
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.UUID
import kotlin.math.exp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.geometry.Geometry
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc

/** Filters, straightening and turns on drawn pages, where the right answer is known. */
class EnhancementTest {
    private lateinit var folder: File

    @Before
    fun setUp() {
        VisionTestEnvironment.prepare()
        OpenCv.ensureLoaded()
        folder = File(VisionTestEnvironment.temporaryFolder(), UUID.randomUUID().toString()).apply { mkdirs() }
    }

    @After
    fun tearDown() {
        if (::folder.isInitialized) folder.deleteRecursively()
    }

    /** A page with a red block, lines of text, a grey picture in the lower half, and a dark blue heading. */
    private fun page(): Mat = Scene.sheet().also {
        Imgproc.rectangle(it, PICTURE.tl(), PICTURE.br(), Scalar.all(150.0), -1)
        Imgproc.rectangle(it, HEADING.tl(), HEADING.br(), Scalar(110.0, 50.0, 25.0), -1)
        for (word in 0 until 6) {
            Imgproc.rectangle(it, Point(480.0 + word * 100, 150.0), Point(550.0 + word * 100, 170.0), Scalar.all(245.0), -1)
        }
    }

    /** The upper right of the page lies in the shadow of a hand, lit only by the blue sky. */
    private fun shaded(page: Mat): Mat {
        val shadow = Mat(page.size(), CvType.CV_32FC3, Scalar.all(1.0))
        val shape = MatOfPoint(Point(700.0, 0.0), Point(1240.0, 0.0), Point(1240.0, 1100.0))
        Imgproc.fillConvexPoly(shadow, shape, Scalar(.44, .38, .33))
        Imgproc.GaussianBlur(shadow, shadow, Size(9.0, 9.0), 0.0)
        val values = Mat()
        page.convertTo(values, CvType.CV_32F)
        Core.multiply(values, shadow, values)
        return Mat().also { values.convertTo(it, CvType.CV_8U) }
    }

    private fun enhance(page: Mat, filter: PageFilter, brightness: Int = 0, contrast: Int = 0): EnhancedPage {
        val copy = page.clone()
        return PageEnhancer.enhance(copy, PageLook(filter, brightness, contrast)) { Lighting.of(copy) }
    }

    /** The mean colour, blue green red, of a square around a spot. */
    private fun Mat.at(x: Int, y: Int, radius: Int = 6): List<Double> =
        Core.mean(submat(Rect(x - radius, y - radius, 2 * radius, 2 * radius))).`val`.take(channels())

    private fun Mat.darkest(area: Rect): Double {
        val gray = Mat()
        if (channels() == 3) Imgproc.cvtColor(submat(area), gray, Imgproc.COLOR_BGR2GRAY) else submat(area).copyTo(gray)
        return Core.minMaxLoc(gray).minVal
    }

    @Test
    fun shadowsDisappearAndPrintStays() {
        val photo = shaded(page())
        val magic = enhance(photo, PageFilter.Magic).image
        val natural = enhance(photo, PageFilter.NoShadow).image
        for ((x, y) in listOf(IN_LIGHT, IN_SHADOW)) {
            assertThat(magic.at(x, y).min()).isGreaterThan(250.0)
            assertThat(natural.at(x, y).min()).isGreaterThan(225.0)
        }
        for (c in 0..2) assertThat(natural.at(IN_SHADOW.first, IN_SHADOW.second)[c]).isWithin(6.0).of(natural.at(IN_LIGHT.first, IN_LIGHT.second)[c])
        // The picture has paper all around it, so it is not taken for a shadow.
        assertThat(natural.at(620, 1400).average()).isWithin(15.0).of(150.0)
        assertThat(magic.at(620, 1400).average()).isLessThan(175.0)
        // Red is still red, and the heading is still blue.
        val (blue, green, red) = magic.at(220, 170)
        assertThat(red).isGreaterThan(180.0)
        assertThat(maxOf(blue, green)).isLessThan(70.0)
        assertThat(magic.at(440, 120).let { it[0] - it[2] }).isGreaterThan(40.0)
        // Text is as dark in the shadow as outside.
        assertThat(magic.darkest(TEXT_IN_LIGHT)).isLessThan(40.0)
        assertThat(magic.darkest(TEXT_IN_SHADOW)).isLessThan(60.0)
    }

    @Test
    fun aReflectionNoLongerWashesOutText() {
        val page = page()
        page.convertTo(page, CvType.CV_8U, .72)
        val glare = Mat(page.size(), CvType.CV_32F)
        val row = FloatArray(page.cols())
        for (y in 0 until page.rows()) {
            for (x in row.indices) {
                val dx = (x - 600) / 170.0
                val dy = (y - 620) / 170.0
                row[x] = (75 * exp(-(dx * dx + dy * dy) / 2)).toFloat()
            }
            glare.put(y, 0, row)
        }
        val layers = Mat()
        Core.merge(listOf(glare, glare, glare), layers)
        val photo = Mat()
        page.convertTo(photo, CvType.CV_32F)
        Core.add(photo, layers, photo)
        photo.convertTo(photo, CvType.CV_8U)

        val spot = Rect(520, 540, 160, 160)
        assertThat(photo.darkest(spot)).isGreaterThan(90.0)
        assertThat(enhance(photo, PageFilter.Magic).image.darkest(spot)).isLessThan(45.0)
        assertThat(enhance(photo, PageFilter.NoShadow).image.darkest(spot)).isLessThan(75.0)
    }

    @Test
    fun blackAndWhiteKeepsFaintLinesAndLightTextOnDark() {
        val page = page()
        // A pale line right between two lines of dark text.
        Imgproc.line(page, Point(110.0, 349.0), Point(1100.0, 349.0), Scalar.all(185.0), 2)
        val result = enhance(shaded(page), PageFilter.BlackWhite)
        val bilevel = result.bilevel!!
        assertThat(bilevel.size()).isEqualTo(Size(2 * Scene.SHEET_WIDTH, 2 * Scene.SHEET_HEIGHT))
        val gray = Mat()
        Core.inRange(bilevel, Scalar(1.0), Scalar(254.0), gray)
        assertThat(Core.countNonZero(gray)).isEqualTo(0)

        val image = result.image
        assertThat(image.size()).isEqualTo(page.size())
        assertThat(image.at(IN_LIGHT.first, IN_LIGHT.second)).containsExactly(255.0)
        assertThat(image.at(IN_SHADOW.first, IN_SHADOW.second)).containsExactly(255.0)
        assertThat(image.at(440, 120)).containsExactly(0.0)
        assertThat(image.at(515, 160)).containsExactly(255.0)
        val line = image.submat(Rect(200, 345, 400, 9))
        val columns = Mat()
        Core.reduce(line, columns, 0, Core.REDUCE_MIN)
        assertThat(Core.mean(columns).`val`[0]).isLessThan(60.0)
        // The slider drops it on request.
        val lighter = enhance(shaded(page), PageFilter.BlackWhite, brightness = 80).image.submat(Rect(200, 345, 400, 9))
        Core.reduce(lighter, columns, 0, Core.REDUCE_MIN)
        assertThat(Core.mean(columns).`val`[0]).isGreaterThan(200.0)
    }

    @Test
    fun greyscaleHasOneChannelAndEvenLight() {
        val gray = enhance(shaded(page()), PageFilter.Grayscale).image
        assertThat(gray.channels()).isEqualTo(1)
        assertThat(gray.at(IN_SHADOW.first, IN_SHADOW.second)[0]).isWithin(4.0).of(gray.at(IN_LIGHT.first, IN_LIGHT.second)[0])
        assertThat(gray.at(620, 1400)[0]).isWithin(25.0).of(150.0)
    }

    @Test
    fun aPhotographWithoutPaperIsNotTreatedAsShadow() {
        // Dark on every side, with a bright middle.
        val photo = Mat(900, 1200, CvType.CV_8UC3, Scalar(60.0, 90.0, 40.0))
        Imgproc.circle(photo, Point(600.0, 450.0), 150, Scalar(200.0, 220.0, 235.0), -1)
        val image = enhance(photo, PageFilter.NoShadow).image
        assertThat(image.at(100, 100).average()).isLessThan(110.0)
    }

    @Test
    fun brightnessAndContrastMoveTonesTheRightWay() {
        val page = Mat(400, 300, CvType.CV_8UC3, Scalar.all(200.0))
        Imgproc.rectangle(page, Point(50.0, 50.0), Point(150.0, 150.0), Scalar.all(60.0), -1)
        fun tones(brightness: Int, contrast: Int) = enhance(page, PageFilter.Original, brightness, contrast).image
            .let { it.at(100, 100)[0] to it.at(230, 300)[0] }
        assertThat(tones(0, 0)).isEqualTo(60.0 to 200.0)
        val (darkUp, lightUp) = tones(50, 0)
        assertThat(darkUp).isGreaterThan(80.0)
        assertThat(lightUp).isGreaterThan(220.0)
        val (darkContrast, lightContrast) = tones(0, 50)
        assertThat(darkContrast).isLessThan(40.0)
        assertThat(lightContrast).isGreaterThan(220.0)
        val (darkFlat, lightFlat) = tones(0, -50)
        assertThat(darkFlat).isGreaterThan(70.0)
        assertThat(lightFlat).isLessThan(185.0)
    }

    private fun turnedBy(page: Mat, clockwise: Double): Mat {
        val centre = Point(page.cols() / 2.0, page.rows() / 2.0)
        val turn = Geometry.getRotationMatrix2D(centre, -clockwise, 1.0)
        return Mat().also {
            Imgproc.warpAffine(page, it, turn, page.size(), Imgproc.INTER_CUBIC, Core.BORDER_CONSTANT, Scalar(246.0, 249.0, 250.0))
        }
    }

    @Test
    fun tiltedTextIsMeasuredInBothDirections() {
        for (angle in listOf(-7.0, -2.3, -.6, 0.0, 1.4, 5.5)) {
            val upright = turnedBy(Scene.sheet(), angle)
            val sideways = Mat().also { Core.rotate(upright, it, Core.ROTATE_90_CLOCKWISE) }
            for (page in listOf(upright, sideways)) {
                val scale = TextSkew.LONG_SIDE / Scene.SHEET_HEIGHT
                val small = Mat().also { Imgproc.resize(page, it, Size(), scale, scale, Imgproc.INTER_AREA) }
                val estimate = TextSkew.estimate(small)!!
                assertThat(estimate.tilt).isWithin(.1f).of(-angle.toFloat())
                assertThat(estimate.confidence).isGreaterThan(TextSkew.CERTAIN)
            }
        }
        assertThat(TextSkew.estimate(Mat(1000, 700, CvType.CV_8UC3, Scalar.all(240.0)))).isNull()
    }

    private fun processor() =
        DefaultPageProcessor(
            CornerModel { VisionTestEnvironment.openModel() }, PhotoOpener(Dispatchers.Default), VisionTestEnvironment.textModels,
        )

    private fun output(name: String) = PageOutput(File(folder, "$name.jpg"), File(folder, "$name.png"))

    @Test
    fun aCrookedlyPrintedPageIsStraightenedWithoutShowingTheDesk() {
        val photo = File(folder, "photo.jpg")
        // The desk is dark, and the sheet's text runs 3 degrees off its edges.
        val desk = Mat(2000, 1500, CvType.CV_8UC3, Scalar(40.0, 50.0, 60.0))
        turnedBy(Scene.sheet(), 3.0).copyTo(desk.submat(Rect(130, 123, 1240, 1754)))
        Imgcodecs.imwrite(photo.path, desk)
        val outline = Quad(
            NormPoint(130f / 1500, 123f / 2000), NormPoint(1370f / 1500, 123f / 2000),
            NormPoint(1370f / 1500, 1877f / 2000), NormPoint(130f / 1500, 1877f / 2000),
        )
        val page = runBlocking { processor().render(photo, output("page"), PageEdit(outline), straighten = true) }
        assertThat(page.edit.tilt).isWithin(.15f).of(-3f)
        val image = Imgcodecs.imread(output("page").image.path)
        val gray = Mat().also { Imgproc.cvtColor(image, it, Imgproc.COLOR_BGR2GRAY) }
        // No desk along any edge.
        for (edge in listOf(Rect(0, 0, image.cols(), 12), Rect(0, image.rows() - 12, image.cols(), 12), Rect(0, 0, 12, image.rows()), Rect(image.cols() - 12, 0, 12, image.rows()))) {
            assertThat(gray.darkest(edge)).isGreaterThan(200.0)
        }
        // The red block is back where it was drawn.
        assertThat(image.at(220, 170)[2]).isGreaterThan(170.0)
        assertThat(image.at(220, 170)[0]).isLessThan(90.0)
    }

    @Test
    fun quarterTurnsMoveTheTopLeftCornerClockwise() {
        val photo = File(folder, "photo.png")
        Imgcodecs.imwrite(photo.path, Scene.sheet())
        val spots = listOf(220 to 170, 1754 - 170 to 220, 1240 - 220 to 1754 - 170, 170 to 1240 - 220)
        for ((turns, spot) in spots.withIndex()) {
            val page = runBlocking { processor().render(photo, output("$turns"), PageEdit(Quad.Full, quarterTurns = turns)) }
            assertThat(page.size).isEqualTo(if (turns % 2 == 0) PageSize(1240, 1754) else PageSize(1754, 1240))
            val image = Imgcodecs.imread(output("$turns").image.path)
            assertThat(image.size()).isEqualTo(Size(page.size.width.toDouble(), page.size.height.toDouble()))
            assertThat(image.at(spot.first, spot.second)[2]).isGreaterThan(170.0)
            assertThat(image.at(spot.first, spot.second)[0]).isLessThan(90.0)
        }
    }

    @Test
    fun onlyBlackAndWhitePagesGetAOneBitFile() {
        val photo = File(folder, "photo.png")
        Imgcodecs.imwrite(photo.path, Scene.sheet())
        runBlocking {
            processor().render(photo, output("bw"), PageEdit(Quad.Full, look = PageLook(PageFilter.BlackWhite)))
            processor().render(photo, output("gray"), PageEdit(Quad.Full, look = PageLook(PageFilter.Grayscale)))
        }
        assertThat(output("gray").bilevel.exists()).isFalse()
        val header = output("bw").bilevel.readBytes()
        // Width, height, bits per pixel, and 0 for grey.
        assertThat(header.sliceArray(16..25).toList()).isEqualTo(listOf<Byte>(0, 0, 9, (0xB0).toByte(), 0, 0, 13, (0xB4).toByte(), 1, 0))
        assertThat(header.size).isLessThan(150_000)
        assertThat(Imgcodecs.imread(output("gray").image.path, Imgcodecs.IMREAD_UNCHANGED).channels()).isEqualTo(1)
        assertThat(folder.list()!!.filter { "partial" in it }).isEmpty()
    }

    private companion object {
        val PICTURE = Rect(330, 1250, 600, 300)
        val HEADING = Rect(400, 90, 700, 150)
        val IN_LIGHT = 60 to 900
        val IN_SHADOW = 1190 to 300
        val TEXT_IN_LIGHT = Rect(110, 900, 300, 200)
        val TEXT_IN_SHADOW = Rect(950, 320, 180, 200)
    }
}
