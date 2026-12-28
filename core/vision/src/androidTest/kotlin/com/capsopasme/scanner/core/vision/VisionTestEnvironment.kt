package com.capsopasme.scanner.core.vision

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.InputStream

/** Device side of the shared tests: the real OpenCV library and the model from the app's assets. */
internal object VisionTestEnvironment {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    fun prepare() = Unit

    fun openModel(): InputStream = context.assets.open(CornerModel.ASSET)

    fun temporaryFolder(): File = context.cacheDir
}
