package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Quad
import com.google.common.truth.Truth.assertThat
import kotlin.math.exp
import org.junit.Test

class CornerPeaksTest {
    private val corners = listOf(NormPoint(.2f, .25f), NormPoint(.8f, .2f), NormPoint(.85f, .8f), NormPoint(.15f, .75f))

    private fun heatmap(points: List<NormPoint>): CornerHeatmap {
        val size = CornerHeatmap.SIZE
        return CornerHeatmap(
            FloatArray(size * size) { i ->
                points.maxOf {
                    val dx = i % size + .5f - it.x * size
                    val dy = i / size + .5f - it.y * size
                    exp(-(dx * dx + dy * dy) / 8)
                }
            },
        )
    }

    @Test
    fun `peaks are placed more finely than one heatmap cell`() {
        val peaks = CornerPeaks.find(heatmap(corners))
        assertThat(peaks).hasSize(4)
        for (corner in corners) assertThat(peaks.minOf { it.distanceTo(corner) }).isLessThan(.25f / CornerHeatmap.SIZE)
    }

    @Test
    fun `four quarter turns bring a heatmap back`() {
        val map = heatmap(corners)
        assertThat(map.rotated(1).rotated(1).rotated(1).rotated(1).values).isEqualTo(map.values)
        assertThat(map.rotated(3).rotated(1).values).isEqualTo(map.values)
        assertThat(map.rotated(2).values).isEqualTo(map.rotated(1).rotated(1).values)
    }

    @Test
    fun `turning clockwise moves the left edge to the top`() {
        val turned = heatmap(listOf(NormPoint(.1f, .4f))).rotated(1)
        assertThat(CornerPeaks.find(turned).single().distanceTo(NormPoint(.6f, .1f))).isLessThan(.01f)
    }

    @Test
    fun `impossible page shapes are rejected`() {
        fun plausible(vararg p: Pair<Float, Float>) =
            OutlineShape.isPlausible(Quad.ofUnordered(p.map { NormPoint(it.first, it.second) }), .75f)
        assertThat(plausible(.1f to .1f, .9f to .12f, .88f to .9f, .12f to .88f)).isTrue()
        assertThat(plausible(.1f to .1f, .2f to .1f, .2f to .2f, .1f to .2f)).isFalse() // tiny
        assertThat(plausible(.1f to .1f, .9f to .1f, .5f to .45f, .5f to .9f)).isFalse() // dented
        assertThat(plausible(.45f to .1f, .55f to .1f, .95f to .9f, .05f to .9f)).isFalse() // far too steep
    }
}
