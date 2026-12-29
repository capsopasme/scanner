package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.model.searchWords
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc

/** Reads drawn pages with the real networks. */
class TextTest {
    private lateinit var folder: File
    private val models get() = VisionTestEnvironment.textModels
    private val recognizer by lazy { DefaultTextRecognizer(models, Dispatchers.Default) }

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

    private val lines = listOf(
        "Rental agreement", "between Ada Lovelace and Grace Hopper", "The monthly rent is 1250 euros.",
        "It is due on the first of each month.", "Pets are allowed with permission.",
    )

    private fun page(): Mat = Mat(1754, 1240, CvType.CV_8UC3, Scalar(246.0, 250.0, 252.0)).also { page ->
        lines.forEachIndexed { i, line -> write(page, line, 120.0, 300.0 + i * 90) }
    }

    private fun write(page: Mat, text: String, x: Double, y: Double) =
        Imgproc.putText(page, text, Point(x, y), Imgproc.FONT_HERSHEY_SIMPLEX, 1.3, Scalar(40.0, 40.0, 40.0), 3, Imgproc.LINE_AA)

    private fun save(page: Mat) = File(folder, "page.jpg").also { Imgcodecs.imwrite(it.path, page) }

    private fun read(page: Mat): PageText = runBlocking { recognizer.read(save(page)) }

    @Test
    fun aPageIsReadLineByLine() {
        assertThat(read(page()).text).isEqualTo(lines.joinToString("\n\n"))
    }

    @Test
    fun wordsAreFoundWhereTheyArePrinted() {
        val place = read(page()).find(searchWords("1250")).single().single()
        // Drawn in the third line, 20 characters in.
        val start = 120 + Imgproc.getTextSize("The monthly rent is ", Imgproc.FONT_HERSHEY_SIMPLEX, 1.3, 3, IntArray(1)).width
        val width = Imgproc.getTextSize("1250", Imgproc.FONT_HERSHEY_SIMPLEX, 1.3, 3, IntArray(1)).width
        assertThat(place.topLeft.x * 1240).isWithin(16f).of(start.toFloat())
        assertThat(place.topRight.x * 1240).isWithin(16f).of((start + width).toFloat())
        assertThat(place.topLeft.y * 1754).isWithin(22f).of(440f)
        assertThat(place.bottomLeft.y * 1754).isWithin(22f).of(490f)
    }

    @Test
    fun pagesWithoutTextAreEmpty() {
        assertThat(read(Mat(1754, 1240, CvType.CV_8UC3, Scalar.all(250.0))).lines).isEmpty()
        assertThat(read(Mat(40, 1240, CvType.CV_8UC3, Scalar.all(20.0))).lines).isEmpty()
    }

    @Test
    fun orientationIsFoundByReading() {
        val orientation = PageOrientation(models)
        val upright = page()
        assertThat(orientation.quarterTurns(upright)).isEqualTo(0)
        for ((turn, needed) in listOf(Core.ROTATE_90_CLOCKWISE to 3, Core.ROTATE_180 to 2, Core.ROTATE_90_COUNTERCLOCKWISE to 1)) {
            val turned = Mat().also { Core.rotate(upright, it, turn) }
            assertThat(orientation.quarterTurns(turned)).isEqualTo(needed)
        }
        assertThat(orientation.quarterTurns(Mat(960, 700, CvType.CV_8UC3, Scalar.all(250.0)))).isEqualTo(0)
    }

    @Test
    fun aPageThatWasPhotographedUpsideDownComesOutUpright() {
        val photo = Mat().also { Core.rotate(page(), it, Core.ROTATE_180) }
        Core.copyMakeBorder(photo, photo, 150, 150, 150, 150, Core.BORDER_CONSTANT, Scalar(70.0, 75.0, 85.0)) // On a desk.
        val file = File(folder, "photo.jpg").also { Imgcodecs.imwrite(it.path, photo) }
        val processor = DefaultPageProcessor(CornerModel { VisionTestEnvironment.openModel() }, PhotoOpener(Dispatchers.Default), models)
        val output = PageOutput(File(folder, "out.jpg"), File(folder, "out.png"))
        val processed = runBlocking { processor.process(file, output) }
        assertThat(processed.page.edit.quarterTurns).isEqualTo(2)
        assertThat(runBlocking { recognizer.read(output.image) }.text).contains("Rental agreement")
    }

    @Test
    fun readingWorksAgainAfterARest() {
        read(page())
        recognizer.rest()
        assertThat(read(page()).lines).hasSize(lines.size)
    }

    @Test
    fun readingCanBeCancelledBetweenLines() {
        val file = save(page())
        var asked = 0
        assertThrows(CancellationException::class.java) {
            runBlocking { recognizer.read(file) { if (++asked == 3) throw CancellationException("Enough") } }
        }
        assertThat(asked).isEqualTo(3)
    }

    @Test
    fun aBrokenFileIsReported() {
        val file = File(folder, "broken.jpg").apply { writeText("not a picture") }
        assertThrows(IOException::class.java) { runBlocking { recognizer.read(file) } }
    }
}
