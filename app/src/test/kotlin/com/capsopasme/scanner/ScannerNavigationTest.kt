package com.capsopasme.scanner

import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.capsopasme.scanner.feature.editor.CropKey
import com.capsopasme.scanner.feature.library.DocumentKey
import com.capsopasme.scanner.feature.library.LibraryKey
import com.capsopasme.scanner.feature.scan.ScanKey
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ScannerNavigationTest {
    private fun stack(vararg keys: NavKey) = NavBackStack(*keys)

    @Test
    fun `a new scan is replaced by its document`() {
        val stack = stack(LibraryKey, ScanKey())
        stack.showSaved("a")
        assertThat(stack.toList()).containsExactly(LibraryKey, DocumentKey("a")).inOrder()
    }

    @Test
    fun `an added page returns to the document it was added to`() {
        val stack = stack(LibraryKey, DocumentKey("a"), ScanKey("a"))
        stack.showSaved("a")
        assertThat(stack.toList()).containsExactly(LibraryKey, DocumentKey("a")).inOrder()
    }

    @Test
    fun `an added page returns to a document that was found by a search`() {
        val stack = stack(LibraryKey, DocumentKey("a", query = "rent"), ScanKey("a"))
        stack.showSaved("a")
        assertThat(stack.toList()).containsExactly(LibraryKey, DocumentKey("a", query = "rent")).inOrder()
    }

    @Test
    fun `a page without an outline opens in the editor, above its document`() {
        val stack = stack(LibraryKey, ScanKey())
        stack.showSaved("a", reviewPageId = "p")
        assertThat(stack.toList()).containsExactly(LibraryKey, DocumentKey("a"), CropKey("p")).inOrder()
    }

    @Test
    fun `a retaken page returns to its document`() {
        val stack = stack(LibraryKey, DocumentKey("a"), ScanKey("a", replacePageId = "p"))
        stack.showSaved("a")
        assertThat(stack.toList()).containsExactly(LibraryKey, DocumentKey("a")).inOrder()
    }

    @Test
    fun `a double tap opens a screen once`() {
        val stack = stack(LibraryKey)
        repeat(2) { stack.open(ScanKey()) }
        assertThat(stack).hasSize(2)
    }

    @Test
    fun `the library is never closed from inside the app`() {
        val stack = stack(LibraryKey, ScanKey())
        repeat(3) { stack.pop() }
        assertThat(stack.toList()).containsExactly(LibraryKey)
    }
}
