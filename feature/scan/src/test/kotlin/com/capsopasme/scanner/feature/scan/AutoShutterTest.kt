package com.capsopasme.scanner.feature.scan

import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Quad
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AutoShutterTest {
    private val shutter = AutoShutter()
    private val page = Quad(NormPoint(.2f, .2f), NormPoint(.8f, .2f), NormPoint(.8f, .8f), NormPoint(.2f, .8f))
    private var now = 0L

    private fun scene(kind: Int) = SceneSample(FloatArray(192) { if ((it + kind * 3) % 7 < 3) 60f else 200f })

    private fun Quad.moved(by: Float) = Quad(
        NormPoint(topLeft.x + by, topLeft.y),
        NormPoint(topRight.x + by, topRight.y),
        NormPoint(bottomRight.x + by, bottomRight.y),
        NormPoint(bottomLeft.x + by, bottomLeft.y),
    )

    /** Shows [quad] for [ms], ten times a second, and returns the last state. */
    private fun show(quad: Quad?, ms: Long, kind: Int = 0, drift: Float = 0f): AutoShutter.State {
        var state = AutoShutter.State()
        for (step in 0..ms / 100) {
            state = shutter.update(quad?.moved(drift * step), scene(kind), now)
            now += 100
        }
        return state
    }

    @Test
    fun `a page that lies still is due after the holding time`() {
        assertThat(show(page, 400).progress).isWithin(.01f).of(.5f)
        assertThat(show(page, 400).progress).isEqualTo(1f)
    }

    @Test
    fun `a moving phone never triggers`() {
        assertThat(show(page, 2_000, drift = .012f).progress).isLessThan(.4f)
    }

    @Test
    fun `slight sway does not start over`() {
        repeat(9) {
            shutter.update(page.moved(if (it % 2 == 0) .006f else -.006f), scene(0), now)
            now += 100
        }
        assertThat(show(page, 0).progress).isEqualTo(1f)
    }

    @Test
    fun `one missed detection is forgiven and two are not`() {
        show(page, 400)
        shutter.update(null, scene(0), now)
        assertThat(show(page, 0).progress).isGreaterThan(.4f)
        repeat(2) { shutter.update(null, scene(0), now) }
        assertThat(show(page, 0).progress).isEqualTo(0f)
    }

    @Test
    fun `pages that are cut off or far away are left to the user`() {
        val cutOff = page.copy(topLeft = NormPoint(0f, .2f), bottomLeft = NormPoint(0f, .8f))
        val far = Quad(NormPoint(.4f, .4f), NormPoint(.6f, .4f), NormPoint(.6f, .6f), NormPoint(.4f, .6f))
        assertThat(show(cutOff, 2_000).progress).isEqualTo(0f)
        assertThat(show(far, 2_000).progress).isEqualTo(0f)
    }

    @Test
    fun `the same page is not taken twice, and the next one is`() {
        show(page, 900)
        assertThat(shutter.onPhotoTaken().isWaitingForNextPage).isTrue()
        val waiting = show(page, 5_000)
        assertThat(waiting.isWaitingForNextPage).isTrue()
        assertThat(waiting.progress).isEqualTo(0f)
        // Turning the page: a hand passes, then another page lies in the very same place.
        show(null, 200, kind = 1)
        assertThat(show(page, 800).progress).isEqualTo(1f)
    }

    @Test
    fun `exposure changes are not a new page`() {
        val dark = SceneSample(FloatArray(192) { if (it % 7 < 3) 42f else 140f })
        assertThat(scene(0).difference(dark)).isLessThan(1f)
        assertThat(scene(0).difference(scene(1))).isGreaterThan(AutoShutter.NEW_SCENE)
    }
}
