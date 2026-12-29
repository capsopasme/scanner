package com.capsopasme.scanner.core.data

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoReaderTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var captures: File
    private lateinit var reader: AndroidPhotoReader

    @Before
    fun setUp() {
        captures = File(folder.root, "captures")
        reader = AndroidPhotoReader(ApplicationProvider.getApplicationContext(), captures)
    }

    private fun picture(name: String, format: Bitmap.CompressFormat): File {
        val bitmap = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(30, 120, 200)) }
        return File(folder.root, name).also { file -> file.outputStream().use { bitmap.compress(format, 90, it) } }
    }

    @Test
    fun `a JPEG is copied byte for byte, whatever it is called`() {
        val source = picture("photo.png", Bitmap.CompressFormat.JPEG)
        assertThat(reader.read(Uri.fromFile(source)).readBytes()).isEqualTo(source.readBytes())
    }

    @Test
    fun `other formats are converted to JPEG`() {
        val copy = reader.read(Uri.fromFile(picture("shot.jpg", Bitmap.CompressFormat.PNG)))
        assertThat(copy.readBytes().take(2)).containsExactly(0xFF.toByte(), 0xD8.toByte()).inOrder()
        val bitmap = BitmapFactory.decodeFile(copy.path)
        assertThat(bitmap.width to bitmap.height).isEqualTo(300 to 400)
        assertThat(Color.blue(bitmap.getPixel(150, 200))).isGreaterThan(180)
    }

    @Test
    fun `an unreadable file is reported and leaves nothing behind`() {
        val text = File(folder.root, "note.txt").apply { writeText("hello") }
        assertThrows(IOException::class.java) { reader.read(Uri.fromFile(text)) }
        assertThrows(IOException::class.java) { reader.read(Uri.fromFile(File(folder.root, "missing.jpg"))) }
        assertThat(captures.list()).isEmpty()
    }
}
