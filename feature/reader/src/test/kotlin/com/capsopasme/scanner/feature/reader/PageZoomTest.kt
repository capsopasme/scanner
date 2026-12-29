package com.capsopasme.scanner.feature.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.capsopasme.scanner.core.model.NormPoint
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PageZoomTest {
    /** A page that is fitted into the height of its frame, with 100 pixels free on both sides. */
    private val zoom = PageZoom().apply { layOut(Size(1000f, 1600f), Size(800f, 1600f)) }

    private fun assertNear(actual: Offset, x: Float, y: Float) {
        assertThat(actual.x).isWithin(.01f).of(x)
        assertThat(actual.y).isWithin(.01f).of(y)
    }

    @Test
    fun `places on the page and in the frame belong together`() {
        assertNear(zoom.toFrame(NormPoint(0f, 0f)), 100f, 0f)
        assertNear(zoom.toFrame(NormPoint(1f, .5f)), 900f, 800f)
        zoom.transform(Offset(300f, 400f), Offset(20f, -30f), 3f)
        val point = zoom.toPage(Offset(640f, 210f))
        assertNear(zoom.toFrame(point), 640f, 210f)
    }

    @Test
    fun `what is between the fingers stays there`() {
        val fingers = Offset(500f, 700f)
        val before = zoom.toPage(fingers)
        zoom.transform(fingers, Offset.Zero, 2f)
        assertThat(zoom.scale).isEqualTo(2f)
        assertNear(zoom.toFrame(before), 500f, 700f)
    }

    @Test
    fun `the page cannot be lost`() {
        // Fitted, there is nowhere to go.
        assertThat(zoom.transform(Offset(500f, 800f), Offset(300f, 300f), 1f)).isFalse()
        assertThat(zoom.transform(Offset(500f, 800f), Offset.Zero, .2f)).isFalse()
        assertThat(zoom.canMoveSideways(Offset(-50f, 0f))).isFalse()
        zoom.transform(Offset(500f, 800f), Offset.Zero, 2f)
        assertThat(zoom.canMoveSideways(Offset(-50f, 0f))).isTrue()
        zoom.transform(Offset(500f, 800f), Offset(-9_000f, 9_000f), 1f)
        // Its right and top edges are at the edges of the frame.
        assertNear(zoom.toFrame(NormPoint(1f, 0f)), 1000f, 0f)
        assertThat(zoom.canMoveSideways(Offset(-50f, 0f))).isFalse()
        assertThat(zoom.canMoveSideways(Offset(50f, 0f))).isTrue()
        zoom.transform(Offset(500f, 800f), Offset.Zero, 100f)
        assertThat(zoom.scale).isEqualTo(PageZoom.MAX_SCALE)
    }

    @Test
    fun `a turned phone keeps the page in its new frame`() {
        zoom.transform(Offset(500f, 800f), Offset(0f, 9_000f), 2f)
        zoom.layOut(Size(1600f, 1000f), Size(500f, 1000f))
        assertThat(zoom.toFrame(NormPoint(0f, 0f)).y).isAtMost(.01f)
        assertThat(zoom.toFrame(NormPoint(1f, 1f)).y).isAtLeast(999.9f)
    }
}
