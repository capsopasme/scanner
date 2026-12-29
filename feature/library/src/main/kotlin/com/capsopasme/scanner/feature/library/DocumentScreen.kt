package com.capsopasme.scanner.feature.library

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.capsopasme.scanner.core.data.Deletion
import com.capsopasme.scanner.core.data.ShareIntents
import com.capsopasme.scanner.core.model.Folder
import com.capsopasme.scanner.core.model.Page
import com.capsopasme.scanner.core.ui.Highlighter
import com.capsopasme.scanner.core.ui.R as UiR
import com.capsopasme.scanner.core.ui.copyText
import com.capsopasme.scanner.core.ui.drawMarks
import kotlinx.coroutines.launch

@Composable
internal fun DocumentScreen(
    key: DocumentKey,
    onOpenPage: (pageId: String, query: String?) -> Unit,
    onAddPage: () -> Unit,
    onRetake: (pageId: String) -> Unit,
    onAdjust: (pageId: String) -> Unit,
    onEnhance: (pageId: String) -> Unit,
    onBack: () -> Unit,
) {
    val viewModel = hiltViewModel<DocumentViewModel, DocumentViewModel.Factory> { it.create(key) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val currentOnBack by rememberUpdatedState(onBack)

    LaunchedEffect(state.isGone) { if (state.isGone) currentOnBack() }
    LaunchedEffect(state.export) {
        (state.export as? ExportState.Ready)?.let {
            context.startActivity(ShareIntents.pdf(context, it.file))
            viewModel.onExportHandled()
        }
    }
    val undoable by viewModel.undoable.collectAsStateWithLifecycle()
    DocumentContent(
        state,
        undoable = undoable,
        actions = DocumentActions(
            onBack = onBack,
            onOpenPage = { pageId -> onOpenPage(pageId, state.query) },
            onCloseSearch = viewModel::closeSearch,
            onCopyText = { text, unreadCount ->
                context.copyText(text)
                if (unreadCount > 0) {
                    val message = resources.getQuantityString(R.plurals.library_unread, unreadCount, unreadCount)
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }
            },
            onAddPage = onAddPage,
            onShare = viewModel::exportPdf,
            onRename = viewModel::rename,
            onMove = viewModel::move,
            onMoveToNew = viewModel::moveToNew,
            onSetTag = viewModel::setTag,
            onSetNewTag = viewModel::setNewTag,
            onDelete = viewModel::delete,
            onReorder = viewModel::reorder,
            onAdjustPage = onAdjust,
            onEnhancePage = onEnhance,
            onRetakePage = onRetake,
            onDeletePage = viewModel::deletePage,
            onUndo = viewModel::undo,
        ),
    )
    if (state.export == ExportState.Failed) {
        AlertDialog(
            onDismissRequest = viewModel::onExportHandled,
            confirmButton = { TextButton(viewModel::onExportHandled) { Text(stringResource(R.string.document_ok)) } },
            title = { Text(stringResource(R.string.document_export_failed_title)) },
            text = { Text(stringResource(R.string.document_export_failed_text)) },
        )
    }
}

internal class DocumentActions(
    val onBack: () -> Unit = {},
    val onOpenPage: (pageId: String) -> Unit = {},
    val onCloseSearch: () -> Unit = {},
    val onCopyText: (text: String, unreadCount: Int) -> Unit = { _, _ -> },
    val onAddPage: () -> Unit = {},
    val onShare: () -> Unit = {},
    val onRename: (title: String) -> Unit = {},
    val onMove: (folderId: String?) -> Unit = {},
    val onMoveToNew: (folderName: String) -> Unit = {},
    val onSetTag: (tagId: String, isSet: Boolean) -> Unit = { _, _ -> },
    val onSetNewTag: (tagName: String) -> Unit = {},
    val onDelete: () -> Unit = {},
    val onReorder: (pageIds: List<String>) -> Unit = {},
    val onAdjustPage: (pageId: String) -> Unit = {},
    val onEnhancePage: (pageId: String) -> Unit = {},
    val onRetakePage: (pageId: String) -> Unit = {},
    val onDeletePage: (pageId: String) -> Unit = {},
    val onUndo: (Deletion) -> Unit = {},
)

/** What is open on top of the document. */
private enum class DocumentDialog { Rename, Folder, Tags }

@Composable
internal fun DocumentContent(state: DocumentUiState, undoable: Deletion?, actions: DocumentActions) {
    val document = state.document
    val list = rememberLazyListState()
    val hitPosition = rememberHitPosition(state.hits, document?.pages.orEmpty(), list)
    var dialog by rememberSaveable { mutableStateOf<DocumentDialog?>(null) }
    var isOverviewChosen by rememberSaveable { mutableStateOf(false) }
    // There is nothing to put in order in a single page.
    val isOverview = isOverviewChosen && document != null && document.pages.size > 1
    val closeOverview = { isOverviewChosen = false }
    BackHandler(enabled = isOverview, onBack = closeOverview)
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            DocumentBar(
                state,
                isOverview,
                onBack = if (isOverview) closeOverview else actions.onBack,
                onToggleOverview = { isOverviewChosen = !isOverview },
                onOpen = { dialog = it },
                actions,
            )
        },
        bottomBar = {
            if (document != null) {
                Column(Modifier.background(MaterialTheme.colorScheme.background)) {
                    if (state.query != null) FindBar(state.query, state.hits, hitPosition, actions.onCloseSearch)
                    Actions(state.export == ExportState.Running, actions.onAddPage, actions.onShare)
                }
            }
        },
        snackbarHost = { UndoBar(undoable, actions.onUndo, Modifier.padding(bottom = 4.dp)) },
    ) { padding ->
        if (document != null) {
            Pages(document.pages, state.hits, hitPosition.of(state.hits), list, isOverview, padding, actions, onCloseOverview = closeOverview)
        }
    }
    if (document == null) return
    val close = { dialog = null }
    when (dialog) {
        DocumentDialog.Rename -> NameDialog(R.string.rename, document.title, others = emptyList(), close, actions.onRename)
        DocumentDialog.Folder -> FolderSheet(
            state.folders, document.folder, areInNone = document.folder == null,
            onPick = actions.onMove, onCreate = actions.onMoveToNew, onDismiss = close,
        )
        DocumentDialog.Tags -> TagSheet(
            state.tags, tagStates(listOf(document.tags)), actions.onSetTag, onCreate = actions.onSetNewTag, onDismiss = close,
        )
        null -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DocumentBar(
    state: DocumentUiState,
    isOverview: Boolean,
    onBack: () -> Unit,
    onToggleOverview: () -> Unit,
    onOpen: (DocumentDialog) -> Unit,
    actions: DocumentActions,
) {
    val document = state.document
    TopAppBar(
        title = {
            if (document != null) {
                Column(
                    Modifier.clip(MaterialTheme.shapes.small)
                        .clickable(onClickLabel = stringResource(R.string.rename)) { onOpen(DocumentDialog.Rename) }
                        .padding(horizontal = 4.dp),
                ) {
                    Text(document.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    labelLine(document.folder, document.tags)?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        navigationIcon = {
            IconButton(onBack) {
                Icon(painterResource(UiR.drawable.ic_arrow_back), stringResource(R.string.document_back))
            }
        },
        actions = {
            if (document == null) return@TopAppBar
            if (document.pages.size > 1) {
                IconButton(onToggleOverview) {
                    Icon(
                        painterResource(if (isOverview) UiR.drawable.ic_view_agenda else UiR.drawable.ic_grid_view),
                        stringResource(if (isOverview) R.string.overview_close else R.string.overview_open),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Menu(stringResource(R.string.document_more)) { close ->
                val open = { dialog: DocumentDialog ->
                    close()
                    onOpen(dialog)
                }
                MenuItem(R.string.rename, UiR.drawable.ic_edit) { open(DocumentDialog.Rename) }
                MenuItem(R.string.folder_move, UiR.drawable.ic_folder) { open(DocumentDialog.Folder) }
                MenuItem(R.string.tags, UiR.drawable.ic_sell) { open(DocumentDialog.Tags) }
                val text = document.pages.mapNotNull { state.texts[it.id]?.text?.ifEmpty { null } }.joinToString("\n\n")
                if (text.isNotEmpty()) {
                    MenuItem(R.string.document_copy, UiR.drawable.ic_content_copy) {
                        close()
                        actions.onCopyText(text, document.pages.count { it.id !in state.texts })
                    }
                }
                MenuItem(R.string.document_delete, UiR.drawable.ic_delete) {
                    close()
                    actions.onDelete()
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    )
}

/** The pages below each other to read, or side by side to put them in order. */
@Composable
private fun Pages(
    pages: List<Page>,
    hits: List<Hit>,
    currentHit: Int,
    list: LazyListState,
    isOverview: Boolean,
    padding: PaddingValues,
    actions: DocumentActions,
    onCloseOverview: () -> Unit,
) {
    val grid = rememberLazyGridState()
    ShowAddedPages(pages) { index ->
        // The hint comes before the first page.
        if (isOverview) grid.animateScrollToItem(index + 1) else list.animateScrollToItem(index)
    }
    val scope = rememberCoroutineScope()
    AnimatedContent(
        isOverview,
        transitionSpec = { fadeIn(tween(FADE_MS)) togetherWith fadeOut(tween(FADE_MS)) },
        label = "pages",
    ) { showsOverview ->
        if (showsOverview) {
            PageOverview(
                pages, grid, padding,
                onOpen = { pageId ->
                    onCloseOverview()
                    scope.launch { list.scrollToItem(pages.indexOfFirst { it.id == pageId }.coerceAtLeast(0)) }
                },
                onReorder = actions.onReorder,
            )
        } else {
            PageList(pages, hits, currentHit, list, padding, actions)
        }
    }
}

@Composable
private fun PageList(
    pages: List<Page>,
    hits: List<Hit>,
    currentHit: Int,
    list: LazyListState,
    padding: PaddingValues,
    actions: DocumentActions,
) {
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = PageMargin,
            end = PageMargin,
            top = padding.calculateTopPadding() + 12.dp,
            bottom = padding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        itemsIndexed(pages, key = { _, page -> page.id }) { index, page ->
            Column(
                Modifier.animateItem().widthIn(max = MaxPageWidth),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AsyncImage(
                    model = page.image,
                    contentDescription = stringResource(R.string.document_page, index + 1, pages.size),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth()
                        // The size is known before the image is read, so nothing jumps while scrolling.
                        .aspectRatio(page.width.toFloat() / page.height)
                        .dropShadow(RectangleShape, Shadow(radius = 14.dp, color = Color.Black, alpha = .14f))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable(onClickLabel = stringResource(R.string.page_open)) { actions.onOpenPage(page.id) }
                        .drawWithContent {
                            drawContent()
                            val (current, others) = hits.withIndex().filter { it.value.pageIndex == index }.partition { it.index == currentHit }
                            drawMarks(others.flatMap { it.value.places }, Highlighter)
                            drawMarks(current.flatMap { it.value.places }, CurrentHit)
                        },
                )
                PageBar(index + 1, page.id, actions)
            }
        }
    }
}

/**
 * On coming back from the camera, goes to the first page that was added. Pages can still be arriving then,
 * so only the first one counts. A document opened for the first time stays at its start.
 */
@Composable
private fun ShowAddedPages(pages: List<Page>, show: suspend (index: Int) -> Unit) {
    val ids = pages.map(Page::id)
    var known by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var isSettled by remember { mutableStateOf(known.isEmpty()) }
    val currentShow by rememberUpdatedState(show)
    LaunchedEffect(ids) {
        val firstAdded = ids.indexOfFirst { it !in known }
        // One page in place of another is a page that was taken again.
        val isLonger = ids.size > known.size
        known = ids
        if (!isSettled && isLonger && firstAdded >= 0) {
            isSettled = true
            currentShow(firstAdded)
        }
    }
}

/** Under each page: its number, and what can be done with it. */
@Composable
private fun PageBar(number: Int, pageId: String, actions: DocumentActions) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "$number",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(start = 4.dp),
        )
        TextButton({ actions.onAdjustPage(pageId) }) {
            ButtonLabel(UiR.drawable.ic_crop, stringResource(R.string.document_crop))
        }
        TextButton({ actions.onEnhancePage(pageId) }) {
            ButtonLabel(UiR.drawable.ic_auto_fix_high, stringResource(R.string.document_enhance))
        }
        Menu(stringResource(R.string.document_page_more, number)) { close ->
            MenuItem(R.string.page_text, UiR.drawable.ic_article) {
                close()
                actions.onOpenPage(pageId)
            }
            MenuItem(R.string.document_retake, UiR.drawable.ic_photo_camera) {
                close()
                actions.onRetakePage(pageId)
            }
            MenuItem(R.string.document_delete_page, UiR.drawable.ic_delete) {
                close()
                actions.onDeletePage(pageId)
            }
        }
    }
}

@Composable
private fun Actions(isExporting: Boolean, onAddPage: () -> Unit, onShare: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val button = Modifier.weight(1f)
        FilledTonalButton(onAddPage, button, contentPadding = ButtonPadding) {
            ButtonLabel(UiR.drawable.ic_add_a_photo, stringResource(R.string.document_add_page))
        }
        Button({ if (!isExporting) onShare() }, button, contentPadding = ButtonPadding) {
            if (isExporting) {
                CircularProgressIndicator(
                    Modifier.size(20.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    trackColor = Color.Transparent,
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.document_exporting), maxLines = 1)
            } else {
                ButtonLabel(UiR.drawable.ic_share, stringResource(R.string.document_share))
            }
        }
    }
}

private val ButtonPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
internal val PageMargin = 24.dp
internal val MaxPageWidth = 560.dp
private val CurrentHit = Color(0xFFFFB36B)
private const val FADE_MS = 180
