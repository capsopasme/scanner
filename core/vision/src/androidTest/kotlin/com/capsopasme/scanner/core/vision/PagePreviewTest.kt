package com.capsopasme.scanner.core.vision

import android.graphics.Bitmap
import android.graphics.Color
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.PageLook
import com.capsopasme.scanner.core.model.Quad
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.geometry.Geometry
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc

/** Previews are Android bitmaps, so this runs on devices only. */
class PagePreviewTest {
    private lateinit var folder: File
    private lateinit var shot: Scene.Shot
    private lateinit var photo: File
    private val photos = PhotoOpener(Dispatchers.Default)

    @Before
    fun setUp() {
        VisionTestEnvironment.prepare()
        OpenCv.ensureLoaded()
        folder = File(VisionTestEnvironment.temporaryFolder(), UUID.randomUUID().toString()).apply { mkdirs() }
        shot = Scene(3000, 4000).shoot()
        photo = File(folder, "photo.jpg").also { Imgcodecs.imwrite(it.path, shot.image) }
    }

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    private fun open(outline: Quad = shot.outline) = runBlocking { DefaultPagePreviews(photos, Dispatchers.Default).open(photo, outline) }

    @Test
    fun whatIsShownIsWhatIsSaved() = runBlocking {
        val preview = open()
        val processor = DefaultPageProcessor(CornerModel { VisionTestEnvironment.openModel() }, photos, VisionTestEnvironment.textModels)
        for (look in PageFilter.entries.map { PageLook(it) } + PageLook(PageFilter.Magic, brightness = -30, contrast = 40)) {
            val output = PageOutput(File(folder, "page.jpg"), File(folder, "page.png"))
            processor.render(photo, output, PageEdit(shot.outline, look = look))
            val shown = preview.render(look).bitmap
            assertThat(maxOf(shown.width, shown.height)).isEqualTo(1600)
            assertWithMessage("$look").that(difference(shown, output.image)).isLessThan(2.0)
        }
    }

    /** The mean difference in brightness, in steps of 256, on a grid coarse enough to ignore single pixels. */
    private fun difference(shown: Bitmap, saved: File): Double = matScope {
        val pixels = IntArray(shown.width * shown.height).also { shown.getPixels(it, 0, shown.width, 0, 0, shown.width, shown.height) }
        val preview = own(Mat(shown.height, shown.width, CvType.CV_8UC3))
        preview.put(
            0, 0,
            ByteArray(pixels.size * 3) { i ->
                val pixel = pixels[i / 3]
                (if (i % 3 == 0) Color.blue(pixel) else if (i % 3 == 1) Color.green(pixel) else Color.red(pixel)).toByte()
            },
        )
        val images = listOf(preview, own(Imgcodecs.imread(saved.path))).map { image ->
            mat().also {
                Imgproc.cvtColor(image, it, Imgproc.COLOR_BGR2GRAY)
                Imgproc.resize(it, it, Size(100.0, 141.0), 0.0, 0.0, Imgproc.INTER_AREA)
            }
        }
        Core.norm(images[0], images[1], Core.NORM_L1) / images[0].total()
    }

    @Test
    fun aSmallPageInALargePhotoIsShownInFullDetail() {
        shot = Scene(3000, 4000).shoot(distance = 2.6)
        Imgcodecs.imwrite(photo.path, shot.image)
        val flat = PageGeometry.size(shot.outline, 3000, 4000)
        val shown = runBlocking { open().render(PageLook()).bitmap }
        assertThat(maxOf(shown.width, shown.height)).isWithin(2).of(minOf(1600, maxOf(flat.width, flat.height)))
    }

    @Test
    fun thumbnailsAndTheColourOfThePaper() = runBlocking {
        val preview = open()
        val small = preview.render(PageLook(PageFilter.Magic), maxSide = 320)
        assertThat(maxOf(small.bitmap.width, small.bitmap.height)).isEqualTo(320)
        assertThat(Color.red(small.paper)).isGreaterThan(250)
        val gray = preview.render(PageLook(PageFilter.Grayscale), maxSide = 320)
        assertThat(Color.red(gray.bitmap.getPixel(100, 100))).isEqualTo(Color.blue(gray.bitmap.getPixel(100, 100)))
    }

    @Test
    fun theTiltIsFoundOnRequest() = runBlocking {
        val sheet = Scene.sheet()
        val turn = Geometry.getRotationMatrix2D(Point(620.0, 877.0), 4.0, 1.0)
        val tilted = Mat()
        Imgproc.warpAffine(sheet, tilted, turn, sheet.size(), Imgproc.INTER_CUBIC, Core.BORDER_CONSTANT, Scalar(246.0, 249.0, 250.0))
        Imgcodecs.imwrite(photo.path, tilted)
        // Turned 4 degrees to the left, so it has to go 4 degrees to the right.
        assertThat(open(Quad.Full).findTilt()).isWithin(.1f).of(4f)
        Imgcodecs.imwrite(photo.path, Scene(1200, 1600).emptyDesk())
        assertThat(open(Quad.Full).findTilt()).isNull()
    }
}
