package com.capsopasme.scanner.feature.scan

import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Quad
import com.google.common.truth.Truth.assertThat
import kotlin.math.sin
import org.junit.Test

class OutlineTrackerTest {
    private val tracker = OutlineTracker()
    private val page = Quad(NormPoint(.2f, .2f), NormPoint(.8f, .2f), NormPoint(.8f, .8f), NormPoint(.2f, .8f))
    private val poster = Quad(NormPoint(.0f, .0f), NormPoint(.4f, .0f), NormPoint(.4f, .5f), NormPoint(.0f, .5f))

    private fun Quad.moved(dx: Float, dy: Float) =
        Quad(topLeft.by(dx, dy), topRight.by(dx, dy), bottomRight.by(dx, dy), bottomLeft.by(dx, dy))

    private fun NormPoint.by(dx: Float, dy: Float) = NormPoint(x + dx, y + dy)

    @Test
    fun `one detection alone is not shown`() {
        assertThat(tracker.update(page)).isNull()
        assertThat(tracker.update(null)).isNull()
        assertThat(tracker.update(poster)).isNull()
        assertThat(tracker.update(page)).isNull()
    }

    @Test
    fun `two agreeing detections are`() {
        tracker.update(page)
        assertThat(tracker.update(page.moved(.01f, 0f))).isNotNull()
    }

    @Test
    fun `short gaps are bridged and long ones are not`() {
        repeat(2) { tracker.update(page) }
        repeat(4) { assertThat(tracker.update(null)).isEqualTo(page) }
        assertThat(tracker.update(null)).isNull()
    }

    @Test
    fun `a single wrong detection does not move the outline`() {
        repeat(2) { tracker.update(page) }
        assertThat(tracker.update(poster)).isEqualTo(page)
        assertThat(tracker.update(page)).isEqualTo(page)
    }

    @Test
    fun `a different page takes over once it is certain`() {
        repeat(2) { tracker.update(page) }
        tracker.update(poster)
        assertThat(tracker.update(poster)).isEqualTo(poster)
    }

    @Test
    fun `jitter is reduced to less than half`() {
        repeat(2) { tracker.update(page) }
        var largest = 0f
        repeat(40) { i ->
            val shown = tracker.update(page.moved(.004f * sin(i * 2.4f), 0f))!!
            if (i > 5) largest = maxOf(largest, shown.maxCornerDistance(page))
        }
        assertThat(largest).isLessThan(.002f)
    }

    @Test
    fun `real movement is followed closely`() {
        repeat(2) { tracker.update(page) }
        for (step in 1..10) {
            val target = page.moved(.02f * step, 0f)
            assertThat(tracker.update(target)!!.maxCornerDistance(target)).isLessThan(.005f)
        }
    }
}
