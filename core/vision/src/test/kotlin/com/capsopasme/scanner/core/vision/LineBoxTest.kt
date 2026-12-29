package com.capsopasme.scanner.core.vision

import com.google.common.truth.Truth.assertThat
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Test
import org.opencv.core.Point

class LineBoxTest {
    /** A box turned clockwise around its middle. Its corners start at the top left before turning. */
    private fun corners(width: Double, height: Double, degrees: Double): List<Point> {
        val sine = sin(Math.toRadians(degrees))
        val cosine = cos(Math.toRadians(degrees))
        return listOf(-1 to -1, 1 to -1, 1 to 1, -1 to 1).map { (x, y) ->
            val dx = x * width / 2
            val dy = y * height / 2
            Point(500 + dx * cosine - dy * sine, 500 + dx * sine + dy * cosine)
        }
    }

    @Test
    fun `corners are sorted whatever their order and slant`() {
        for ((width, height) in listOf(600.0 to 20.0, 20.0 to 600.0, 100.0 to 90.0)) {
            for (degrees in listOf(-40.0, -12.0, -2.0, 0.0, 2.0, 12.0, 40.0)) {
                val right = corners(width, height, degrees)
                for (first in 0..3) {
                    val turned = List(4) { right[(first + it) % 4] }
                    assertThat(LineBox.uprightCorners(turned)).isEqualTo(right)
                    assertThat(LineBox.uprightCorners(turned.reversed())).isEqualTo(right)
                }
            }
        }
    }

    @Test
    fun `turning a box starts it at another corner`() {
        val box = LineBox(corners(20.0, 600.0, 0.0))
        assertThat(box.isTall).isTrue()
        // On a page that has to be turned clockwise, lines start at the bottom.
        assertThat(box.turned(1).corners.first()).isEqualTo(box.corners[3])
        assertThat(box.turned(3).corners.first()).isEqualTo(box.corners[1])
        assertThat(box.turned(1).isWide).isTrue()
    }
}
