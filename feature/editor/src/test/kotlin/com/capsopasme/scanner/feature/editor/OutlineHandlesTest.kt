package com.capsopasme.scanner.feature.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Quad
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OutlineHandlesTest {
    private val handles = OutlineHandles(Size(600f, 800f))
    private val quad = Quad(NormPoint(.1f, .1f), NormPoint(.9f, .1f), NormPoint(.9f, .9f), NormPoint(.1f, .9f))

    @Test
    fun `the nearest handle within reach is grabbed`() {
        assertThat(handles.at(quad, Offset(80f, 100f), reach = 60f)).isEqualTo(Handle.Corner(0))
        assertThat(handles.at(quad, Offset(310f, 70f), reach = 60f)).isEqualTo(Handle.Side(0))
        assertThat(handles.at(quad, Offset(300f, 400f), reach = 60f)).isNull()
    }

    @Test
    fun `on a small outline corners win over sides`() {
        val small = Quad(NormPoint(.4f, .4f), NormPoint(.5f, .4f), NormPoint(.5f, .5f), NormPoint(.4f, .5f))
        assertThat(handles.at(small, Offset(256f, 320f), reach = 60f)).isEqualTo(Handle.Corner(0))
    }

    @Test
    fun `a corner moves as far as the finger, and stops at the edge of the photo`() {
        val moved = handles.move(quad, Handle.Corner(2), Offset(-60f, -80f))
        assertThat(moved.bottomRight.distanceTo(NormPoint(.8f, .8f))).isLessThan(1e-5f)
        assertThat(moved.topLeft).isEqualTo(quad.topLeft)
        assertThat(handles.move(quad, Handle.Corner(2), Offset(500f, 500f)).bottomRight).isEqualTo(NormPoint(1f, 1f))
    }

    @Test
    fun `a side moves only across itself`() {
        val moved = handles.move(quad, Handle.Side(1), Offset(-60f, 300f))
        assertThat(moved.topRight.distanceTo(NormPoint(.8f, .1f))).isLessThan(1e-5f)
        assertThat(moved.bottomRight.distanceTo(NormPoint(.8f, .9f))).isLessThan(1e-5f)
    }
}
