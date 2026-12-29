package com.capsopasme.scanner.feature.reader

import androidx.compose.ui.text.TextRange
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TextSelectionTest {
    private val text = "The rent is 1250.\nDue monthly"

    private fun word(position: Int, text: String = this.text) = wordAt(text, position).let { text.substring(it.min, it.max) }

    @Test
    fun `words are found from every position in them`() {
        for (position in 4..7) assertThat(word(position)).isEqualTo("rent")
        assertThat(word(0)).isEqualTo("The")
        assertThat(word(12)).isEqualTo("1250")
        assertThat(word(18)).isEqualTo("Due")
        assertThat(word(text.length)).isEqualTo("monthly")
        // At a space, the word before it.
        assertThat(word(8)).isEqualTo("rent")
        assertThat(wordAt("", 0)).isEqualTo(TextRange.Zero)
        assertThat(word(3, "abc")).isEqualTo("abc")
    }

    @Test
    fun `selections grow by words in both directions`() {
        val rent = wordAt(text, 5)
        assertThat(rent.through(wordAt(text, 13))).isEqualTo(TextRange(4, 16))
        assertThat(rent.through(wordAt(text, 1))).isEqualTo(TextRange(0, 8))
        assertThat(rent.through(rent)).isEqualTo(rent)
    }

    @Test
    fun `the ends of a selection do not cross`() {
        val selection = TextRange(4, 8)
        assertThat(selection.withEnd(isStart = true, 2, 29)).isEqualTo(TextRange(2, 8))
        assertThat(selection.withEnd(isStart = true, 20, 29)).isEqualTo(TextRange(7, 8))
        assertThat(selection.withEnd(isStart = false, 0, 29)).isEqualTo(TextRange(4, 5))
        assertThat(selection.withEnd(isStart = false, 99, 29)).isEqualTo(TextRange(4, 29))
    }
}
