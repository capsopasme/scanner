package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Quad
import com.google.common.truth.Truth.assertThat
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Test

class PageGeometryTest {
    private val width = 3000
    private val height = 4000

    /** Projects a [sheetWidth] by [sheetHeight] sheet, tilted away from a camera of known focal length. */
    private fun outline(sheetWidth: Double, sheetHeight: Double, tilt: Double, focal35mm: Double): Quad {
        val focal = focal35mm / 43.27 * hypot(width.toDouble(), height.toDouble())
        val angle = Math.toRadians(tilt)
        fun project(x: Double, y: Double): NormPoint {
            val depth = 2.2 + y * sin(angle)
            return NormPoint(
                (.5 + focal * x / depth / width).toFloat(),
                (.5 + focal * y * cos(angle) / depth / height).toFloat(),
            )
        }
        val x = sheetWidth / 2
        val y = sheetHeight / 2
        return Quad(project(-x, -y), project(x, -y), project(x, y), project(-x, y))
    }

    @Test
    fun `tilting the phone does not change the proportions of the page`() {
        for (tilt in listOf(0.0, 15.0, 30.0, 45.0)) {
            val size = PageGeometry.size(outline(1.0, 1.41421, tilt, 24.0), width, height, 24.0)
            assertThat(size.height.toDouble() / size.width).isWithin(.002).of(1.41421)
        }
    }

    @Test
    fun `unusual shapes keep their own proportions`() {
        val size = PageGeometry.size(outline(.6, 1.6, 25.0, 24.0), width, height, 24.0)
        assertThat(size.height.toDouble() / size.width).isWithin(.02).of(1.6 / .6)
    }

    @Test
    fun `the page is never larger than the limits`() {
        val size = PageGeometry.size(Quad.Full, 9000, 12000)
        assertThat(size.width.toLong() * size.height).isAtMost(12_100_000L)
        assertThat(maxOf(size.width, size.height)).isAtMost(4096)
    }

    @Test
    fun `the whole photo keeps the shape of the photo`() {
        assertThat(PageGeometry.size(Quad.Full, 1200, 1600)).isEqualTo(PageSize(1200, 1600))
    }
}
