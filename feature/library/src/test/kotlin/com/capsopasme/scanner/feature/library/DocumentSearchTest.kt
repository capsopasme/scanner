package com.capsopasme.scanner.feature.library

import com.capsopasme.scanner.core.data.TextMatches
import com.capsopasme.scanner.core.model.DocumentSummary
import com.capsopasme.scanner.core.model.Folder
import com.capsopasme.scanner.core.model.Tag
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.time.Instant
import java.util.Locale
import org.junit.After
import org.junit.Test

class DocumentSearchTest {
    private val taxes = Folder("f1", "Taxes")
    private val receipt = Tag("t1", "receipt")
    private val year = Tag("t2", "2026")
    private val locale = Locale.getDefault()

    @After
    fun resetLocale() = Locale.setDefault(locale)

    private fun document(title: String, folder: Folder? = null, vararg tags: Tag) =
        DocumentSummary(title, title, Instant.EPOCH, Instant.EPOCH, 1, File("cover"), folder, tags.toList())

    private val documents = listOf(
        document("Rental agreement"),
        document("Résumé"),
        document("Coffee machine", taxes, receipt, year),
        document("租房合同 第三版", null, year),
        document("ＡＢＣ公司发票", taxes),
    )

    private fun find(query: String, folderId: String? = null, tagIds: Set<String> = emptySet()) =
        documents.matching(DocumentFilter(query, folderId, tagIds)).map { it.title }

    @Test
    fun everyWordHasToMatchSomewhere() {
        assertThat(find("agree rent")).containsExactly("Rental agreement")
        assertThat(find("agree coffee")).isEmpty()
        assertThat(find("machine taxes 2026")).containsExactly("Coffee machine")
        assertThat(find("receipt")).containsExactly("Coffee machine")
    }

    @Test
    fun capitalsAccentsAndWidthDoNotMatter() {
        assertThat(find("RESUME")).containsExactly("Résumé")
        assertThat(find("résumé")).containsExactly("Résumé")
        assertThat(find("abc")).containsExactly("ＡＢＣ公司发票")
        assertThat(find("２０２６")).containsExactly("Coffee machine", "租房合同 第三版")
    }

    @Test
    fun chineseIsFoundByAnyPartOfIt() {
        assertThat(find("合同")).containsExactly("租房合同 第三版")
        assertThat(find("三版　租")).containsExactly("租房合同 第三版")
        assertThat(find("同租")).isEmpty()
    }

    @Test
    fun namesAreNotReadAcrossTheirEnds() = assertThat(find("machinetaxes")).isEmpty()

    @Test
    fun foldersAndTagsNarrowItDown() {
        assertThat(find("", folderId = "f1")).containsExactly("Coffee machine", "ＡＢＣ公司发票").inOrder()
        assertThat(find("", tagIds = setOf("t2"))).containsExactly("Coffee machine", "租房合同 第三版").inOrder()
        assertThat(find("", tagIds = setOf("t1", "t2"))).containsExactly("Coffee machine")
        assertThat(find("abc", folderId = "f1", tagIds = setOf("t2"))).isEmpty()
        assertThat(find("  ")).hasSize(5)
    }

    @Test
    fun wordsCanBeOnThePages() {
        val onPages = TextMatches(mapOf("tenant" to setOf("Rental agreement", "Résumé"), "agreement" to emptySet()))
        fun find(query: String) = documents.matching(DocumentFilter(query), onPages).map { it.title }
        assertThat(find("tenant")).containsExactly("Rental agreement", "Résumé").inOrder()
        assertThat(find("tenant agreement")).containsExactly("Rental agreement")
        assertThat(find("tenant taxes")).isEmpty()
    }

    @Test
    fun whatMatchedIsHighlighted() {
        // The "re" in "agree" is part of a longer match.
        assertThat(highlights("Rental agreement", "RE agree")).containsExactly(0..1, 7..11).inOrder()
        assertThat(highlights("租房合同", "合同")).containsExactly(2..3)
        assertThat(highlights("Résumé ＡＢＣ", "resume abc")).containsExactly(0..5, 7..9).inOrder()
        assertThat(highlights("Receipt", "")).isEmpty()
    }

    @Test
    fun namesAreInTheOrderOfTheLanguage() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val names = listOf("租房", "b", "发票", "A", "保险").map { Tag(it, it) }.inReadingOrder().map { it.name }
        assertThat(names).containsExactly("A", "b", "保险", "发票", "租房").inOrder()
        Locale.setDefault(Locale.US)
        assertThat(listOf("Zoo", "élan", "Echo").map { Tag(it, it) }.inReadingOrder().map { it.name })
            .containsExactly("Echo", "élan", "Zoo").inOrder()
    }

    @Test
    fun movedPagesMakeRoom() {
        assertThat(listOf(1, 2, 3, 4).moved(0, 2)).containsExactly(2, 3, 1, 4).inOrder()
        assertThat(listOf(1, 2, 3, 4).moved(3, 0)).containsExactly(4, 1, 2, 3).inOrder()
        assertThat(mergedOrder(listOf("c", "a", "b"), listOf("a", "c", "d"))).containsExactly("c", "a", "d").inOrder()
    }
}
