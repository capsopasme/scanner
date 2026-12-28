package com.capsopasme.scanner.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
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
internal fun DocumentScreen(documentId: String, onAddPage: () -> Unit, onBack: () -> Unit) {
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
        onBack = onBack,
        onAddPage = onAddPage,
        onShare = viewModel::exportPdf,
        onDelete = viewModel::delete,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DocumentContent(
    document: Document?,
    isExporting: Boolean,
    onBack: () -> Unit,
    onAddPage: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    var isConfirmingDelete by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(document?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onBack) {
                        Icon(painterResource(UiR.drawable.ic_arrow_back), stringResource(R.string.document_back))
                    }
                },
                actions = { if (document != null) Menu(onDelete = { isConfirmingDelete = true }) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            )
        },
        bottomBar = { if (document != null) Actions(isExporting, onAddPage, onShare) },
    ) { padding ->
        if (document != null) Pages(document.pages, padding)
    }
    if (isConfirmingDelete && document != null) {
        AlertDialog(
            onDismissRequest = { isConfirmingDelete = false },
            title = { Text(stringResource(R.string.document_delete_title)) },
            text = { Text(stringResource(R.string.document_delete_text, document.title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        isConfirmingDelete = false
                        onDelete()
                    },
                ) { Text(stringResource(R.string.document_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton({ isConfirmingDelete = false }) { Text(stringResource(R.string.document_cancel)) }
            },
        )
    }
}

@Composable
private fun Pages(pages: List<Page>, padding: PaddingValues) {
    val list = rememberLazyListState()
    // After a page is added, show it.
    var knownCount by rememberSaveable { mutableIntStateOf(pages.size) }
    LaunchedEffect(pages.size) {
        if (pages.size > knownCount) list.animateScrollToItem(pages.lastIndex)
        knownCount = pages.size
    }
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
                Text(
                    "${index + 1}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun Menu(onDelete: () -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        IconButton({ isOpen = true }) {
            Icon(painterResource(UiR.drawable.ic_more_vert), stringResource(R.string.document_more))
        }
        DropdownMenu(isOpen, onDismissRequest = { isOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.document_delete)) },
                leadingIcon = { Icon(painterResource(UiR.drawable.ic_delete), contentDescription = null) },
                onClick = {
                    isOpen = false
                    onDelete()
                },
            )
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

@Composable
private fun ButtonLabel(icon: Int, text: String) {
    Icon(painterResource(icon), contentDescription = null, Modifier.size(20.dp))
    Spacer(Modifier.width(8.dp))
    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

private val ButtonPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
