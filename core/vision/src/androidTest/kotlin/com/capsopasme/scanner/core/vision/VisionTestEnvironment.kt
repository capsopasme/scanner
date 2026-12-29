package com.capsopasme.scanner.core.vision

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.InputStream

/** Device side of the shared tests: the real OpenCV library and the model from the app's assets. */
internal object VisionTestEnvironment {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    fun prepare() = Unit

    fun openModel(asset: String = CornerModel.ASSET): InputStream = context.assets.open(asset)

    /** Shared by all tests, because loading them takes time. */
    val textModels by lazy { TextModels(::openModel) }

    fun temporaryFolder(): File = context.cacheDir
}
