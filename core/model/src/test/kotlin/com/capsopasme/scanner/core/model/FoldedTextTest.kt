package com.capsopasme.scanner.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FoldedTextTest {
    private fun fold(text: String) = FoldedText(text).text

    /** The parts of the original that match. */
    private fun found(text: String, query: String) = searchWords(query).flatMap(FoldedText(text)::find).map(text::substring)

    @Test
    fun capitalsAccentsAndWidthDoNotMatter() {
        assertThat(fold("Résumé ＡＢＣ１２")).isEqualTo("resume abc12")
        assertThat(found("Mon Résumé", "RESUME")).containsExactly("Résumé")
        assertThat(found("ﬁnal", "fin")).containsExactly("ﬁn")
    }

    @Test
    fun chineseIsReadAcrossSpacesAndLines() {
        assertThat(fold("租房 合\n同，第 3 条")).isEqualTo("租房合同,第 3 条")
        assertThat(found("甲方：张\n三", "张三")).containsExactly("张\n三")
    }

    @Test
    fun englishKeepsItsSpaces() {
        assertThat(fold("the  end\nof it ")).isEqualTo("the end of it")
        assertThat(found("the agree-\nment", "agreement")).containsExactly("agree-\nment")
        assertThat(fold("2024-\n2025")).isEqualTo("2024- 2025")
        assertThat(fold("pages 3 -\nfour")).isEqualTo("pages 3 - four")
    }

    @Test
    fun charactersOutsideTheBasicPlaneCountAsOne() {
        assertThat(found("a𠮷b", "𠮷")).containsExactly("𠮷")
    }

    @Test
    fun aQueryIsSplitIntoWords() {
        assertThat(searchWords("  Lease　合同 lease ")).containsExactly("lease", "合同").inOrder()
        assertThat(searchWords(" ")).isEmpty()
    }

    @Test
    fun strangeTextsDoNoHarm() {
        for (text in listOf("", " ", "\n-\n", "-", "\u0301", "\uD800", "a\u0301")) assertThat(fold(text)).isNotNull()
    }
}
