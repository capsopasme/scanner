package com.capsopasme.scanner.feature.library

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.capsopasme.scanner.core.data.Deletion
import com.capsopasme.scanner.core.model.DocumentSummary
import com.capsopasme.scanner.core.model.Folder
import com.capsopasme.scanner.core.ui.FittingText
import com.capsopasme.scanner.core.ui.R as UiR

@Composable
internal fun LibraryScreen(
    onScan: (folderId: String?) -> Unit,
    onOpen: (documentId: String, query: String?) -> Unit,
    onManageLabels: () -> Unit,
) {
    val viewModel = hiltViewModel<LibraryViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val undoable by viewModel.undoable.collectAsStateWithLifecycle()
    val import by viewModel.import.collectAsStateWithLifecycle()
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_IMPORT),
        viewModel::import,
    )
    var backupTask by rememberSaveable { mutableStateOf<BackupTask?>(null) }
    val currentOnOpen by rememberUpdatedState(onOpen)
    LaunchedEffect(import) {
        val result = (import as? ImportState.Finished)?.result ?: return@LaunchedEffect
        if (result.failed == 0) {
            viewModel.onImportHandled()
            result.documentId?.let { currentOnOpen(it, null) }
        }
    }
    LibraryContent(
        state,
        viewModel.query,
        import = import as? ImportState.Running,
        undoable = undoable,
        actions = LibraryActions(
            onScan = { onScan(state.filter.folderId) },
            onImport = {
                photoPicker.launch(
                    PickVisualMediaRequest.Builder()
                        .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        .setMaxItems(MAX_IMPORT)
                        .setOrderedSelection(true)
                        .build(),
                )
            },
            onBackUp = { backupTask = BackupTask.BackUp },
            onRestore = { backupTask = BackupTask.Restore },
            // Only words that are on the pages can be shown there.
            onOpen = { id -> onOpen(id, state.filter.query.takeIf { id in state.excerpts }) },
            onToggleFolder = viewModel::toggleFolder,
            onToggleTag = viewModel::toggleTag,
            onClearFilter = viewModel::clearFilter,
            onManageLabels = onManageLabels,
            onToggleSelected = viewModel::toggleSelected,
            onSelectAll = viewModel::selectAll,
            onClearSelection = viewModel::clearSelection,
            onRenameSelected = viewModel::renameSelected,
            onMoveSelected = viewModel::moveSelected,
            onMoveSelectedToNew = viewModel::moveSelectedToNew,
            onDeleteSelected = viewModel::deleteSelected,
            onStartTagging = viewModel::startTagging,
            onStopTagging = viewModel::stopTagging,
            onSetTag = viewModel::setTag,
            onSetNewTag = viewModel::setNewTag,
            onUndo = viewModel::undo,
        ),
    )
    BackupDialogs(backupTask, onClose = { backupTask = null })
    (import as? ImportState.Finished)?.result?.takeIf { it.failed > 0 }?.let { result ->
        val close = {
            viewModel.onImportHandled()
            result.documentId?.let { onOpen(it, null) }
            Unit
        }
        AlertDialog(
            onDismissRequest = close,
            confirmButton = { TextButton(close) { Text(stringResource(R.string.document_ok)) } },
            text = { Text(pluralStringResource(R.plurals.library_import_failed, result.failed, result.failed)) },
        )
    }
}

internal class LibraryActions(
    val onScan: () -> Unit = {},
    val onImport: () -> Unit = {},
    val onBackUp: () -> Unit = {},
    val onRestore: () -> Unit = {},
    val onOpen: (documentId: String) -> Unit = {},
    val onToggleFolder: (folderId: String) -> Unit = {},
    val onToggleTag: (tagId: String) -> Unit = {},
    val onClearFilter: () -> Unit = {},
    val onManageLabels: () -> Unit = {},
    val onToggleSelected: (documentId: String) -> Unit = {},
    val onSelectAll: () -> Unit = {},
    val onClearSelection: () -> Unit = {},
    val onRenameSelected: (title: String) -> Unit = {},
    val onMoveSelected: (folderId: String?) -> Unit = {},
    val onMoveSelectedToNew: (folderName: String) -> Unit = {},
    val onDeleteSelected: () -> Unit = {},
    val onStartTagging: () -> Unit = {},
    val onStopTagging: () -> Unit = {},
    val onSetTag: (tagId: String, isSet: Boolean) -> Unit = { _, _ -> },
    val onSetNewTag: (tagName: String) -> Unit = {},
    val onUndo: (Deletion) -> Unit = {},
)

@Composable
internal fun LibraryContent(
    state: LibraryUiState,
    query: TextFieldState,
    import: ImportState.Running?,
    undoable: Deletion?,
    actions: LibraryActions,
) {
    val isSelecting = state.selection.isNotEmpty()
    BackHandler(enabled = state.filter.isActive && !isSelecting, onBack = actions.onClearFilter)
    BackHandler(enabled = isSelecting, onBack = actions.onClearSelection)
    // The keyboard would cover what can be done with the selection.
    val focus = LocalFocusManager.current
    LaunchedEffect(isSelecting) { if (isSelecting) focus.clearFocus() }
    val grid = rememberLazyGridState()
    ShowResultsFromTheStart(state.filter, grid)
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 152.dp),
            // Ends below the status bar, so that the search field can stay there.
            modifier = Modifier.fillMaxSize().padding(top = insets.calculateTopPadding()),
            state = grid,
            contentPadding = PaddingValues(
                start = insets.calculateLeftPadding(direction) + SCREEN_MARGIN,
                end = insets.calculateRightPadding(direction) + SCREEN_MARGIN,
                // Room for the last row to scroll clear of the scan button.
                bottom = insets.calculateBottomPadding() + 112.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "title", span = { GridItemSpan(maxLineSpan) }) {
                // The import gets its own line when there is no room for it next to the title.
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 28.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.library_title),
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.semantics { heading() },
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ImportButton(import, actions.onImport)
                        // It would not be the time for a backup.
                        if (import == null) BackupMenu(hasDocuments = state.totalCount > 0, actions)
                    }
                }
            }
            // A filter must be there to be seen, and to be cleared, even when the last document is gone.
            if (state.totalCount > 0 || state.filter.isActive || state.folders.isNotEmpty() || state.tags.isNotEmpty()) {
                stickyHeader(key = "search") {
                    LibraryHeader(state, query, SCREEN_MARGIN, actions)
                }
            }
            if (state.filter.query.isNotBlank() && state.unreadCount > 0) {
                item(key = "unread", span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        pluralStringResource(R.plurals.library_unread, state.unreadCount, state.unreadCount),
                        Modifier.animateItem().padding(bottom = 16.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(state.documents.orEmpty(), key = DocumentSummary::id) { document ->
                DocumentCard(
                    document,
                    query = state.filter.query,
                    excerpt = state.excerpts[document.id],
                    isSelecting = isSelecting,
                    isSelected = document in state.selection,
                    onOpen = { actions.onOpen(document.id) },
                    onToggle = { actions.onToggleSelected(document.id) },
                    Modifier.animateItem().padding(bottom = 22.dp),
                )
            }
            if (state.filter.isActive && state.documents?.isEmpty() == true) {
                item(key = "nothing", span = { GridItemSpan(maxLineSpan) }) {
                    NothingFound(state, actions.onClearFilter, Modifier.animateItem())
                }
            }
        }
        if (state.documents?.isEmpty() == true && !state.filter.isActive) EmptyLibrary(Modifier.align(Alignment.Center))
        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            UndoBar(undoable, actions.onUndo)
            // Keeps its count while it fades away.
            var selection by remember { mutableStateOf(state.selection) }
            if (isSelecting) selection = state.selection
            AnimatedContent(
                isSelecting,
                transitionSpec = { fadeIn() togetherWith fadeOut() using SizeTransform(clip = false) },
                contentAlignment = Alignment.Center,
                label = "bottom",
            ) { showsSelection ->
                if (showsSelection) SelectionBar(selection, state.folders, actions) else ScanButton(state, actions.onScan)
            }
        }
    }
    state.tagging?.let { documents ->
        TagSheet(
            state.tags,
            tagStates(documents.map(DocumentSummary::tags)),
            onSet = actions.onSetTag,
            onCreate = actions.onSetNewTag,
            onDismiss = actions.onStopTagging,
        )
    }
}

/** Different documents are shown after each change, so the place that was scrolled to means nothing any more. */
@Composable
private fun ShowResultsFromTheStart(filter: DocumentFilter, grid: LazyGridState) {
    var shown by remember { mutableStateOf(filter) }
    LaunchedEffect(filter) {
        if (filter == shown) return@LaunchedEffect
        shown = filter
        // The search field may be the first thing on the screen, but nothing below it.
        if (grid.firstVisibleItemIndex >= SEARCH_INDEX) grid.scrollToItem(SEARCH_INDEX)
    }
}

@Composable
private fun ScanButton(state: LibraryUiState, onScan: () -> Unit) {
    val folder = state.folders.find { it.id == state.filter.folderId }
    val text = if (folder == null) stringResource(R.string.library_scan) else stringResource(R.string.library_scan_to, folder.name)
    ExtendedFloatingActionButton(
        onClick = onScan,
        // This button hides its text from screen readers, and reads out the icon's description instead.
        icon = { Icon(painterResource(UiR.drawable.ic_document_scanner), text) },
        text = { Text(text, Modifier.widthIn(max = 220.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        elevation = FloatingActionButtonDefaults.elevation(3.dp, 1.dp, 3.dp, 4.dp),
    )
}

/** What can be done with the selected documents. Takes the scan button's place meanwhile. */
@Composable
private fun SelectionBar(selection: List<DocumentSummary>, folders: List<Folder>, actions: LibraryActions) {
    var isMoving by remember { mutableStateOf(false) }
    var isRenaming by remember { mutableStateOf(false) }
    // It has to be there still when the user comes back from picking a place for the files.
    var isSharing by rememberSaveable { mutableStateOf(false) }
    Surface(
        Modifier.padding(horizontal = 12.dp).widthIn(max = 480.dp).fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 3.dp,
    ) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            BarButton(UiR.drawable.ic_close, R.string.selection_end, actions.onClearSelection)
            FittingText(
                pluralStringResource(R.plurals.selected, selection.size, selection.size),
                Modifier.weight(1f).padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleSmall,
            )
            BarButton(UiR.drawable.ic_folder, R.string.folder_move) { isMoving = true }
            BarButton(UiR.drawable.ic_sell, R.string.tags, actions.onStartTagging)
            BarButton(UiR.drawable.ic_delete, R.string.document_delete, actions.onDeleteSelected)
            Menu(stringResource(R.string.document_more)) { close ->
                MenuItem(R.string.document_share, UiR.drawable.ic_share) {
                    close()
                    isSharing = true
                }
                MenuItem(R.string.select_all, UiR.drawable.ic_select_all) {
                    close()
                    actions.onSelectAll()
                }
                if (selection.size == 1) {
                    MenuItem(R.string.rename, UiR.drawable.ic_edit) {
                        close()
                        isRenaming = true
                    }
                }
            }
        }
    }
    if (isMoving) {
        val current = selection.map(DocumentSummary::folder).distinct()
        FolderSheet(
            folders,
            current = current.singleOrNull(),
            areInNone = current == listOf(null),
            onPick = actions.onMoveSelected,
            onCreate = actions.onMoveSelectedToNew,
            onDismiss = { isMoving = false },
        )
    }
    if (isSharing) ExportSheet(selection.map(DocumentSummary::id), selection.sumOf(DocumentSummary::pageCount), onDismiss = { isSharing = false })
    if (isRenaming && selection.size == 1) {
        NameDialog(
            R.string.rename, selection.single().title, others = emptyList(),
            onDismiss = { isRenaming = false }, onConfirm = actions.onRenameSelected,
        )
    }
}

@Composable
private fun BarButton(icon: Int, description: Int, onClick: () -> Unit) {
    IconButton(onClick) { Icon(painterResource(icon), stringResource(description)) }
}

@Composable
private fun BackupMenu(hasDocuments: Boolean, actions: LibraryActions) = Menu(stringResource(R.string.document_more)) { close ->
    if (hasDocuments) {
        MenuItem(R.string.backup_menu, UiR.drawable.ic_archive) {
            close()
            actions.onBackUp()
        }
    }
    MenuItem(R.string.restore_menu, UiR.drawable.ic_unarchive) {
        close()
        actions.onRestore()
    }
}

@Composable
private fun ImportButton(running: ImportState.Running?, onClick: () -> Unit) {
    if (running == null) {
        IconButton(onClick) {
            Icon(
                painterResource(UiR.drawable.ic_photo_library),
                stringResource(R.string.library_import),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
    } else {
        Row(
            Modifier.heightIn(min = 48.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.library_importing, minOf(running.done + 1, running.total), running.total),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
    }
}

private val SCREEN_MARGIN = 20.dp

/** The search field comes right after the title. */
private const val SEARCH_INDEX = 1

/** More than this at once is more likely a slip than a document. */
private const val MAX_IMPORT = 50
