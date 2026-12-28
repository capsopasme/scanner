package com.capsopasme.scanner.feature.scan

import com.google.common.truth.Truth.assertThat
import java.nio.ByteBuffer
import kotlin.random.Random
import org.junit.Test

class SceneChangeTest {
    private val width = 1024
    private val height = 768
    private val stride = 1088

    private fun frame(seed: Int, shift: Int = 0): ByteBuffer {
        val noise = Random(seed)
        val buffer = ByteBuffer.allocateDirect(stride * height)
        for (y in 0 until height) for (x in 0 until width) {
            val scene = if ((x + shift) / 90 % 2 == y / 90 % 2) 70 else 190
            buffer.put(y * stride + x, (scene + noise.nextInt(-6, 7)).toByte())
        }
        return buffer
    }

    @Test
    fun `sensor noise is not a change but movement is`() {
        val scene = SceneChange()
        assertThat(scene.hasChanged(frame(1), width, height, stride)).isTrue()
        assertThat(scene.hasChanged(frame(2), width, height, stride)).isFalse()
        assertThat(scene.hasChanged(frame(3, shift = 12), width, height, stride)).isTrue()
        assertThat(scene.hasChanged(frame(4, shift = 12), width, height, stride)).isFalse()
    }
}
