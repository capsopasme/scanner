package com.capsopasme.scanner.core.model

import java.text.Normalizer
import java.util.Locale

/**
 * A text with everything taken out that should make no difference when searching: capitals, accents, the
 * width of characters, line breaks within a sentence, and spaces between Chinese or Japanese characters.
 */
class FoldedText(original: String) {
    val text: String

    /** For each character of [text], the first and last character of the original it stands for. */
    private val first: IntArray
    private val last: IntArray

    init {
        val folded = StringBuilder(original.length)
        val from = IntList(original.length)
        val to = IntList(original.length)
        var i = 0
        while (i < original.length) {
            val char = original.codePointAt(i)
            val size = Character.charCount(char)
            if (char.isSpace()) {
                var next = i + size
                while (next < original.length && original.codePointAt(next).isSpace()) next += Character.charCount(original.codePointAt(next))
                if (folded.isNotEmpty() && next < original.length) {
                    val before = folded.last()
                    val after = original.codePointAt(next)
                    val isBrokenWord = before == '-' && '\n' in original.substring(i, next) && folded.length > 1 &&
                        folded[folded.length - 2].isLetter() && Character.isLowerCase(after)
                    if (isBrokenWord) {
                        folded.setLength(folded.length - 1)
                        from.size--
                        to.size--
                    } else if (!(before.code.isUnspaced() && after.isUnspaced())) {
                        folded.append(' ')
                        from.add(i)
                        to.add(next - 1)
                    }
                }
                i = next
            } else {
                val simple = simplified(char)
                folded.append(simple)
                repeat(simple.length) {
                    from.add(i)
                    to.add(i + size - 1)
                }
                i += size
            }
        }
        text = folded.toString()
        first = from.toArray()
        last = to.toArray()
    }

    operator fun contains(word: String): Boolean = word in text

    /** Where [word], one of [searchWords], is in the original text. */
    fun find(word: String): List<IntRange> {
        if (word.isEmpty()) return emptyList()
        val found = mutableListOf<IntRange>()
        var at = text.indexOf(word)
        while (at >= 0) {
            found += first[at]..last[at + word.length - 1]
            at = text.indexOf(word, at + word.length)
        }
        return found
    }

    private class IntList(capacity: Int) {
        private var values = IntArray(maxOf(8, capacity))
        var size = 0

        fun add(value: Int) {
            if (size == values.size) values = values.copyOf(size * 2)
            values[size++] = value
        }

        fun toArray(): IntArray = values.copyOf(size)
    }

    private companion object {
        fun Int.isSpace() = Character.isWhitespace(this) || Character.isSpaceChar(this)

        /** Written without spaces between words. */
        fun Int.isUnspaced(): Boolean = when (Character.UnicodeScript.of(this)) {
            Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> true
            else -> this in 0x3000..0x303F // Punctuation, such as 、 and 。
        }

        fun simplified(char: Int): String {
            if (char < 0x80) return Character.toString(Character.toLowerCase(char))
            val parts = Normalizer.normalize(Character.toString(char), Normalizer.Form.NFKD)
            return parts.filterNot { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }.lowercase(Locale.ROOT)
        }
    }
}

/** The words of a query, ready to be looked for in a [FoldedText]. */
fun searchWords(query: String): List<String> =
    query.split(Regex("[\\s\\u3000]+")).map { FoldedText(it).text }.filter(String::isNotEmpty).distinct()
