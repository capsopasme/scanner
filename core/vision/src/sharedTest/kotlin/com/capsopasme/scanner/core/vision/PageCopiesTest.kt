package com.capsopasme.scanner.core.vision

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
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc

class PageCopiesTest {
    private lateinit var folder: File
    private val copies = DefaultPageCopies(Dispatchers.Default)
    private val target get() = File(folder, "copy.jpg")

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

    private fun page(type: Int = CvType.CV_8UC3): File {
        val page = Mat(1200, 800, type, Scalar(200.0, 220.0, 240.0))
        repeat(40) { Imgproc.line(page, Point(80.0, 60.0 + it * 27), Point(720.0, 60.0 + it * 27), Scalar.all(30.0), 3) }
        return File(folder, "page.jpg").also { Imgcodecs.imwrite(it.path, page) }
    }

    private fun read(file: File) = Imgcodecs.imread(file.path, Imgcodecs.IMREAD_UNCHANGED)

    @Test
    fun largePagesAreShrunk() = runBlocking {
        val page = page()
        copies.jpeg(page, target, longSide = 600, quality = 60)
        val copy = read(target)
        assertThat(copy.rows()).isEqualTo(600)
        assertThat(copy.cols()).isEqualTo(400)
        assertThat(target.length()).isLessThan(page.length() / 2)
    }

    @Test
    fun smallPagesKeepTheirSize() = runBlocking {
        copies.jpeg(page(), target, longSide = 5_000, quality = 80)
        assertThat(read(target).rows()).isEqualTo(1200)
    }

    @Test
    fun pagesWithoutColourStayThatWay() = runBlocking {
        copies.jpeg(page(CvType.CV_8UC1), target, longSide = 600, quality = 60)
        assertThat(read(target).channels()).isEqualTo(1)
    }

    @Test
    fun aPngLosesNothing() = runBlocking {
        val page = page()
        val png = File(folder, "copy.png")
        copies.png(page, png, longSide = Int.MAX_VALUE)
        assertThat(Core.norm(read(page), read(png), Core.NORM_INF)).isEqualTo(0.0)
    }

    @Test
    fun whatCannotBeReadIsReported() {
        val broken = File(folder, "broken.jpg").apply { writeText("not a picture") }
        assertThrows(IOException::class.java) { runBlocking { copies.jpeg(broken, target, 600, 60) } }
    }
}
