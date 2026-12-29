package com.capsopasme.scanner

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.capsopasme.scanner.feature.editor.CropKey
import com.capsopasme.scanner.feature.editor.EnhanceKey
import com.capsopasme.scanner.feature.editor.editorEntries
import com.capsopasme.scanner.feature.library.DocumentKey
import com.capsopasme.scanner.feature.library.LabelsKey
import com.capsopasme.scanner.feature.library.LibraryKey
import com.capsopasme.scanner.feature.library.libraryEntries
import com.capsopasme.scanner.feature.reader.ReaderKey
import com.capsopasme.scanner.feature.reader.readerEntry
import com.capsopasme.scanner.feature.scan.ScanKey
import com.capsopasme.scanner.feature.scan.scanEntry

@Composable
fun ScannerNavigation() {
    val backStack = rememberNavBackStack(LibraryKey)
    NavDisplay(
        backStack = backStack,
        modifier = Modifier.background(MaterialTheme.colorScheme.background),
        onBack = { backStack.pop() },
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        transitionSpec = { forward },
        popTransitionSpec = { backward },
        predictivePopTransitionSpec = { backward },
        entryProvider = entryProvider {
            libraryEntries(
                onScan = { documentId, folderId -> backStack.open(ScanKey(documentId, folderId = folderId)) },
                onRetake = { documentId, pageId -> backStack.open(ScanKey(documentId, replacePageId = pageId)) },
                onAdjust = { pageId -> backStack.open(CropKey(pageId)) },
                onEnhance = { pageId -> backStack.open(EnhanceKey(pageId)) },
                onOpen = { documentId, query -> backStack.open(DocumentKey(documentId, query)) },
                onOpenPage = { documentId, pageId, query -> backStack.open(ReaderKey(documentId, pageId, query)) },
                onManageLabels = { backStack.open(LabelsKey) },
                onBack = { backStack.pop() },
            )
            scanEntry(
                onClose = { backStack.pop() },
                onSaved = { documentId, reviewPageId -> backStack.showSaved(documentId, reviewPageId) },
            )
            editorEntries(onClose = { backStack.pop() })
            readerEntry(onClose = { backStack.pop() })
        },
    )
}

/** Ignores a second tap that lands while the first is still opening the screen. */
internal fun NavBackStack<NavKey>.open(key: NavKey) {
    if (lastOrNull() != key) add(key)
}

internal fun NavBackStack<NavKey>.pop() {
    if (size > 1) removeAt(lastIndex)
}

/**
 * Leaves the camera for the document, which is already underneath when a page was added to it. A page in
 * which no outline was found opens on top, ready for its corners to be set.
 */
internal fun NavBackStack<NavKey>.showSaved(documentId: String, reviewPageId: String? = null) {
    if (lastOrNull() is ScanKey) removeAt(lastIndex)
    // Underneath, it may also have been opened by a search.
    if ((lastOrNull() as? DocumentKey)?.documentId != documentId) add(DocumentKey(documentId))
    if (reviewPageId != null) open(CropKey(reviewPageId))
}

private const val ENTER_MS = 280
private const val EXIT_MS = 180

private val forward: ContentTransform
    get() = (fadeIn(tween(ENTER_MS)) + scaleIn(tween(ENTER_MS, easing = FastOutSlowInEasing), initialScale = .94f)) togetherWith
        fadeOut(tween(EXIT_MS))

private val backward: ContentTransform
    get() = fadeIn(tween(ENTER_MS)) togetherWith
        (fadeOut(tween(EXIT_MS)) + scaleOut(tween(ENTER_MS, easing = FastOutSlowInEasing), targetScale = .94f))
