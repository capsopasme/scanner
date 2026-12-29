package com.capsopasme.scanner.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.capsopasme.scanner.core.data.ShareIntents
import com.capsopasme.scanner.core.model.Document
import com.capsopasme.scanner.core.model.Page
import com.capsopasme.scanner.core.ui.R as UiR

@Composable
internal fun DocumentScreen(
    documentId: String,
    onAddPage: () -> Unit,
    onRetake: (pageId: String) -> Unit,
    onAdjust: (pageId: String) -> Unit,
    onEnhance: (pageId: String) -> Unit,
    onBack: () -> Unit,
) {
    val viewModel = hiltViewModel<DocumentViewModel, DocumentViewModel.Factory> { it.create(documentId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val currentOnBack by rememberUpdatedState(onBack)

    LaunchedEffect(state.isGone) { if (state.isGone) currentOnBack() }
    LaunchedEffect(state.export) {
        (state.export as? ExportState.Ready)?.let {
            context.startActivity(ShareIntents.pdf(context, it.file))
            viewModel.onExportHandled()
        }
    }
    DocumentContent(
        document = state.document,
        isExporting = state.export == ExportState.Running,
        actions = DocumentActions(
            onBack = onBack,
            onAddPage = onAddPage,
            onShare = viewModel::exportPdf,
            onDelete = viewModel::delete,
            onAdjustPage = onAdjust,
            onEnhancePage = onEnhance,
            onRetakePage = onRetake,
            onDeletePage = viewModel::deletePage,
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
    val onAddPage: () -> Unit = {},
    val onShare: () -> Unit = {},
    val onDelete: () -> Unit = {},
    val onAdjustPage: (pageId: String) -> Unit = {},
    val onEnhancePage: (pageId: String) -> Unit = {},
    val onRetakePage: (pageId: String) -> Unit = {},
    val onDeletePage: (pageId: String) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DocumentContent(document: Document?, isExporting: Boolean, actions: DocumentActions) {
    var isConfirmingDelete by rememberSaveable { mutableStateOf(false) }
    var pageToDelete by rememberSaveable { mutableStateOf<String?>(null) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(document?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(actions.onBack) {
                        Icon(painterResource(UiR.drawable.ic_arrow_back), stringResource(R.string.document_back))
                    }
                },
                actions = {
                    if (document != null) {
                        Menu(stringResource(R.string.document_more)) { close ->
                            MenuItem(R.string.document_delete, UiR.drawable.ic_delete) {
                                close()
                                isConfirmingDelete = true
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            )
        },
        bottomBar = { if (document != null) Actions(isExporting, actions.onAddPage, actions.onShare) },
    ) { padding ->
        if (document != null) Pages(document.pages, padding, actions, onDeletePage = { pageToDelete = it })
    }
    if (document == null) return
    if (isConfirmingDelete) {
        ConfirmDelete(
            title = stringResource(R.string.document_delete_title),
            text = stringResource(R.string.document_delete_text, document.title),
            onDismiss = { isConfirmingDelete = false },
            onDelete = actions.onDelete,
        )
    }
    val index = document.pages.indexOfFirst { it.id == pageToDelete }
    if (index >= 0) {
        ConfirmDelete(
            title = stringResource(R.string.document_delete_page_title, index + 1),
            text = stringResource(
                if (document.pages.size > 1) R.string.document_delete_page_text else R.string.document_delete_last_page_text,
            ),
            onDismiss = { pageToDelete = null },
            onDelete = { actions.onDeletePage(document.pages[index].id) },
        )
    }
}

@Composable
private fun ConfirmDelete(title: String, text: String, onDismiss: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onDelete()
                },
            ) { Text(stringResource(R.string.document_delete), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.document_cancel)) } },
    )
}

@Composable
private fun Pages(
    pages: List<Page>,
    padding: PaddingValues,
    actions: DocumentActions,
    onDeletePage: (pageId: String) -> Unit,
) {
    val list = rememberLazyListState()
    ShowAddedPages(pages.size, list)
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 24.dp,
            end = 24.dp,
            top = padding.calculateTopPadding() + 12.dp,
            bottom = padding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        itemsIndexed(pages, key = { _, page -> page.id }) { index, page ->
            Column(
                Modifier.animateItem().widthIn(max = 560.dp),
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
                        .background(MaterialTheme.colorScheme.surfaceContainer),
                )
                PageBar(index + 1, page.id, actions, onDeletePage)
            }
        }
    }
}

/**
 * On coming back from the camera, goes to the first page that was added. Pages can still be arriving then,
 * so only the first one counts. A document opened for the first time stays at its start.
 */
@Composable
private fun ShowAddedPages(pageCount: Int, list: LazyListState) {
    var knownCount by rememberSaveable { mutableIntStateOf(0) }
    var isSettled by remember { mutableStateOf(knownCount == 0) }
    LaunchedEffect(pageCount) {
        val firstAdded = knownCount
        knownCount = pageCount
        if (!isSettled && pageCount > firstAdded) {
            isSettled = true
            list.animateScrollToItem(firstAdded)
        }
    }
}

/** Under each page: its number, and what can be done with it. */
@Composable
private fun PageBar(number: Int, pageId: String, actions: DocumentActions, onDelete: (pageId: String) -> Unit) {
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
            MenuItem(R.string.document_retake, UiR.drawable.ic_photo_camera) {
                close()
                actions.onRetakePage(pageId)
            }
            MenuItem(R.string.document_delete_page, UiR.drawable.ic_delete) {
                close()
                onDelete(pageId)
            }
        }
    }
}

@Composable
private fun Menu(description: String, items: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        IconButton({ isOpen = true }) {
            Icon(painterResource(UiR.drawable.ic_more_vert), description, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(isOpen, onDismissRequest = { isOpen = false }) { items { isOpen = false } }
    }
}

@Composable
private fun MenuItem(text: Int, icon: Int, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(text)) },
        leadingIcon = { Icon(painterResource(icon), contentDescription = null) },
        onClick = onClick,
    )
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

@Composable
private fun ButtonLabel(icon: Int, text: String) {
    Icon(painterResource(icon), contentDescription = null, Modifier.size(20.dp))
    Spacer(Modifier.width(8.dp))
    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

private val ButtonPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
