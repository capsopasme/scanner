package com.capsopasme.scanner.core.vision

import java.io.File
import java.io.InputStream
import org.junit.Assume.assumeTrue

/** Host side of the shared tests: needs a desktop build of OpenCV, and skips without one. */
internal object VisionTestEnvironment {
    fun prepare() {
        val library = System.getProperty("opencv.desktop.lib")
        assumeTrue("Set OPENCV_DESKTOP_LIB to run the vision tests on this machine", library != null)
        OpenCv.loader = {
            System.load(library!!)
            true
        }
    }

    fun openModel(asset: String = CornerModel.ASSET): InputStream = File("src/main/assets/$asset").inputStream()

    /** Shared by all tests, because loading them takes time. */
    val textModels by lazy { TextModels(::openModel) }

    fun temporaryFolder(): File = File(System.getProperty("java.io.tmpdir")!!)
}
