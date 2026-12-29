package com.capsopasme.scanner.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class PageEditTest {
    @Test
    fun `stored filters are read back, also by other versions of the app`() {
        for (filter in PageFilter.entries) assertThat(PageFilter.of(filter.key)).isEqualTo(filter)
        // Documents on phones contain these words.
        assertThat(PageFilter.entries.map { it.key })
            .containsExactly("original", "magic", "no_shadow", "grayscale", "black_white").inOrder()
        assertThat(PageFilter.of("sepia")).isEqualTo(PageFilter.Original)
    }

    @Test
    fun `values outside their range are refused`() {
        assertThrows(IllegalArgumentException::class.java) { PageLook(brightness = 101) }
        assertThrows(IllegalArgumentException::class.java) { PageLook(contrast = -101) }
        assertThrows(IllegalArgumentException::class.java) { PageEdit(Quad.Full, quarterTurns = 4) }
        assertThrows(IllegalArgumentException::class.java) { PageEdit(Quad.Full, tilt = 10.1f) }
    }
}
