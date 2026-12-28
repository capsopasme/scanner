package com.capsopasme.scanner.core.vision

import org.opencv.android.OpenCVLoader
import org.opencv.core.Core
import org.opencv.core.Mat

/** Loads OpenCV once per process. */
internal object OpenCv {
    /**
     * Live analysis runs for minutes at a time. Two threads keep it on two cores, which costs little
     * speed on small frames and leaves the rest of the chip free for the viewfinder.
     */
    private const val THREADS = 2

    private var loaded = false

    /** Replaced by host tests, which load a desktop build. */
    internal var loader: () -> Boolean = OpenCVLoader::initLocal

    @Synchronized
    fun ensureLoaded() {
        if (loaded) return
        check(loader()) { "OpenCV could not be loaded" }
        Core.setNumThreads(THREADS)
        loaded = true
    }
}

/**
 * Collects the native images made during one operation and frees them together.
 *
 * A Mat holds its pixels outside the Java heap, where the garbage collector cannot see how large
 * they are, so waiting for it to clean up is how scanner apps run out of memory.
 */
internal class MatScope : AutoCloseable {
    private val owned = ArrayList<Mat>()

    fun mat(): Mat = own(Mat())

    fun <T : Mat> own(mat: T): T {
        owned += mat
        return mat
    }

    /** Frees [mat] now rather than at the end, for images too large to keep around. */
    fun release(mat: Mat) {
        mat.release()
        owned -= mat
    }

    override fun close() {
        owned.forEach(Mat::release)
        owned.clear()
    }
}

internal inline fun <R> matScope(block: MatScope.() -> R): R = MatScope().use(block)
