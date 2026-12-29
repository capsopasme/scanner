package com.capsopasme.scanner.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class QuadTest {
    private val quad = Quad(NormPoint(.1f, .1f), NormPoint(.9f, .2f), NormPoint(.8f, .9f), NormPoint(.2f, .8f))

    @Test
    fun `the full image has an area of one`() {
        assertThat(Quad.Full.area).isWithin(1e-6f).of(1f)
    }

    @Test
    fun `an outline survives being stored as text`() {
        assertThat(Quad.decode(quad.encode())).isEqualTo(quad)
    }

    @Test
    fun `corners given in any order are sorted clockwise from the top left`() {
        val corners = quad.corners
        for (shuffled in listOf(corners.reversed(), listOf(corners[2], corners[0], corners[3], corners[1]))) {
            assertThat(Quad.ofUnordered(shuffled)).isEqualTo(quad)
        }
    }

    @Test
    fun `corner distance reports the corner that moved furthest`() {
        val moved = quad.copy(bottomRight = NormPoint(.8f, .7f))
        assertThat(quad.maxCornerDistance(moved)).isWithin(1e-5f).of(.2f)
    }

    @Test
    fun `lerp ends exactly on the target`() {
        assertThat(quad.lerp(Quad.Full, 1f).maxCornerDistance(Quad.Full)).isWithin(1e-6f).of(0f)
        assertThat(quad.lerp(Quad.Full, 0f)).isEqualTo(quad)
    }

    @Test
    fun `a corner cannot leave the image`() {
        assertThat(quad.withCorner(2, NormPoint(1.4f, -.2f)).bottomRight).isEqualTo(NormPoint(1f, 0f))
        assertThat(quad.withCorner(2, NormPoint(.7f, .7f)).topLeft).isEqualTo(quad.topLeft)
    }

    @Test
    fun `dented, crossed and flattened outlines cannot be cropped`() {
        assertThat(quad.isCroppable).isTrue()
        assertThat(Quad.Full.isCroppable).isTrue()
        assertThat(quad.withCorner(2, NormPoint(.3f, .3f)).isCroppable).isFalse() // dented
        assertThat(quad.withCorner(0, NormPoint(.95f, .6f)).isCroppable).isFalse() // crossed
        assertThat(quad.copy(bottomRight = NormPoint(.9f, .21f), bottomLeft = NormPoint(.1f, .11f)).isCroppable).isFalse()
    }
}
