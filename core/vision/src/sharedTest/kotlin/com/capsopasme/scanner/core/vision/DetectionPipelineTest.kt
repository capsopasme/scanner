package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.Quad
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc

/** Runs the whole vision pipeline, network included, on drawn photos with known outlines. */
class DetectionPipelineTest {
    private lateinit var model: CornerModel
    private lateinit var folder: File

    @Before
    fun setUp() {
        VisionTestEnvironment.prepare()
        OpenCv.ensureLoaded()
        model = CornerModel { VisionTestEnvironment.openModel() }
        folder = File(VisionTestEnvironment.temporaryFolder(), UUID.randomUUID().toString()).apply { mkdirs() }
    }

    @After
    fun tearDown() {
        if (::folder.isInitialized) folder.deleteRecursively()
    }

    private fun processor() = DefaultPageProcessor(model, PhotoOpener(Dispatchers.Default), VisionTestEnvironment.textModels)

    private fun output(name: String = "page") = PageOutput(File(folder, "$name.jpg"), File(folder, "$name.png"))

    private fun process(photo: Mat, fallback: Quad? = null): Pair<ProcessedPage, File> = runBlocking {
        val file = File(folder, "photo.jpg")
        Imgcodecs.imwrite(file.path, photo)
        val output = output()
        processor().process(file, output, fallback) to output.image
    }

    @Test
    fun aPhotoIsCroppedToWithinTwoPixels() {
        for (desk in listOf(Scene.LIGHT_GREY_DESK, Scene.WOOD_DESK)) {
            val shot = Scene(3000, 4000, desk).shoot()
            val (page, _) = process(shot.image)
            assertThat(page.outlineFound).isTrue()
            for (i in 0 until Quad.CORNER_COUNT) {
                assertThat(page.page.edit.outline[i].x * 3000).isWithin(2f).of(shot.outline[i].x * 3000)
                assertThat(page.page.edit.outline[i].y * 4000).isWithin(2f).of(shot.outline[i].y * 4000)
            }
        }
    }

    @Test
    fun aTiltedSheetComesOutWithA4Proportions() {
        val shot = Scene(3000, 4000).shoot(tiltDegrees = 32.0, turnDegrees = 0.0, distance = 1.9)
        val (page, output) = process(shot.image)
        assertThat(page.page.size.height.toDouble() / page.page.size.width).isWithin(.005).of(Scene.A4)
        val image = Imgcodecs.imread(output.path)
        assertThat(image.cols()).isEqualTo(page.page.size.width)
        assertThat(image.rows()).isEqualTo(page.page.size.height)
    }

    @Test
    fun theFlattenedPageIsUprightAndComplete() {
        val (page, output) = process(Scene(3000, 4000).shoot().image)
        val image = Imgcodecs.imread(output.path)
        fun colorAt(x: Double, y: Double) = image.get((y * page.page.size.height).toInt(), (x * page.page.size.width).toInt())
        // The red block near the top-left corner of the sheet, then blank paper at the other corners.
        assertThat(colorAt(220 / Scene.SHEET_WIDTH, 170 / Scene.SHEET_HEIGHT)[2]).isGreaterThan(170.0)
        assertThat(colorAt(220 / Scene.SHEET_WIDTH, 170 / Scene.SHEET_HEIGHT)[0]).isLessThan(90.0)
        for ((x, y) in listOf(.985 to .015, .985 to .985, .015 to .985)) {
            assertThat(colorAt(x, y).take(3).min()).isGreaterThan(235.0)
        }
    }

    @Test
    fun withoutAPageTheFallbackIsUsedAndThenTheWholePhoto() {
        val desk = Scene(1200, 1600).emptyDesk()
        val fallback = Quad(NormPoint(.1f, .1f), NormPoint(.9f, .1f), NormPoint(.9f, .9f), NormPoint(.1f, .9f))
        val (page, _) = process(desk, fallback)
        assertThat(page.outlineFound).isFalse()
        assertThat(page.page.edit).isEqualTo(PageEdit(fallback))
        assertThat(process(desk).first.page.edit.outline).isEqualTo(Quad.Full)
    }

    @Test
    fun aChosenOutlineIsFollowedExactly() {
        val photo = File(folder, "photo.jpg")
        val shot = Scene(1500, 2000).shoot()
        Imgcodecs.imwrite(photo.path, shot.image)
        val processor = processor()

        val (whole, sheet) = runBlocking {
            processor.render(photo, output(), PageEdit(Quad.Full)).size to
                processor.render(photo, output("sheet"), PageEdit(shot.outline)).size
        }
        assertThat(whole).isEqualTo(PageSize(1500, 2000))
        assertThat(sheet.height.toDouble() / sheet.width).isWithin(.005).of(Scene.A4)
        // The desk is in the first picture and not in the second.
        assertThat(Imgcodecs.imread(output().image.path).get(20, 20)[0]).isLessThan(215.0)
        assertThat(Imgcodecs.imread(output("sheet").image.path).get(20, 20)[0]).isGreaterThan(235.0)

        val found = runBlocking { processor.findOutline(photo) }
        assertThat(found!!.maxCornerDistance(shot.outline)).isLessThan(.003f)
    }

    @Test
    fun aHugePhotoIsShrunkInsteadOfFillingTheMemory() {
        val photo = File(folder, "huge.jpg")
        val huge = Mat(8000, 6000, CvType.CV_8UC3, Scalar(200.0, 200.0, 200.0))
        Imgcodecs.imwrite(photo.path, huge)
        huge.release()
        val page = runBlocking { processor().render(photo, output(), PageEdit(Quad.Full)) }
        assertThat(page.size).isEqualTo(PageSize(3000, 4000))
    }

    @Test
    fun anUnreadablePhotoIsReportedAndLeavesNothingBehind() {
        val photo = File(folder, "broken.jpg").apply { writeText("not a photo") }
        assertThrows(IOException::class.java) { runBlocking { processor().process(photo, output()) } }
        assertThat(folder.list()).asList().containsExactly("broken.jpg")
    }

    @Test
    fun thePageIsFoundInLiveFramesAtEverySensorAngle() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val upright = if (rotation % 180 == 0) Scene(640, 480) else Scene(480, 640)
            val shot = upright.shoot(distance = if (rotation % 180 == 0) 2.4 else 1.8)
            val detector = DefaultLiveOutlineDetector(model)
            val frame = Scene.cameraFrame(shot.image, rotation)
            val outline = (0 until 4).firstNotNullOfOrNull { detector.detect(frame) }
            assertThat(outline).isNotNull()
            assertThat(outline!!.maxCornerDistance(shot.outline)).isLessThan(.02f)
        }
    }

    @Test
    fun theClassicDetectorFindsThePageWithoutTheNetwork() {
        for (thorough in listOf(true, false)) {
            val shot = Scene(480, 640, Scene.WOOD_DESK).shoot()
            val lab = Mat()
            Imgproc.cvtColor(shot.image, lab, Imgproc.COLOR_BGR2Lab)
            val outlines = ContourOutlines(thorough).find(lab)
            assertThat(outlines).isNotEmpty()
            assertThat(outlines.minOf { it.maxCornerDistance(shot.outline) }).isLessThan(.02f)
        }
    }

    @Test
    fun anEmptyDeskHasNoPage() {
        val detector = DefaultLiveOutlineDetector(model)
        for (desk in listOf(Scene.LIGHT_GREY_DESK, Scene.WOOD_DESK)) {
            val frame = Scene.cameraFrame(Scene(480, 640, desk).emptyDesk(), 90)
            repeat(4) { assertThat(detector.detect(frame)).isNull() }
        }
    }
}
