package com.capsopasme.scanner.feature.library

import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.capsopasme.scanner.core.model.DocumentSummary
import com.capsopasme.scanner.core.ui.R as UiR
import com.capsopasme.scanner.core.ui.drawPageOutline

@Composable
internal fun LibraryScreen(onScan: () -> Unit, onOpen: (String) -> Unit) {
    val viewModel = hiltViewModel<LibraryViewModel>()
    val documents by viewModel.documents.collectAsStateWithLifecycle()
    val import by viewModel.import.collectAsStateWithLifecycle()
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_IMPORT),
        viewModel::import,
    )
    val currentOnOpen by rememberUpdatedState(onOpen)
    LaunchedEffect(import) {
        val result = (import as? ImportState.Finished)?.result ?: return@LaunchedEffect
        if (result.failed == 0) {
            viewModel.onImportHandled()
            result.documentId?.let { currentOnOpen(it) }
        }
    }
    LibraryContent(
        documents,
        import = import as? ImportState.Running,
        onScan = onScan,
        onImport = {
            photoPicker.launch(
                PickVisualMediaRequest.Builder()
                    .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    .setMaxItems(MAX_IMPORT)
                    .setOrderedSelection(true)
                    .build(),
            )
        },
        onOpen = onOpen,
    )
    (import as? ImportState.Finished)?.result?.takeIf { it.failed > 0 }?.let { result ->
        val close = {
            viewModel.onImportHandled()
            result.documentId?.let(onOpen)
            Unit
        }
        AlertDialog(
            onDismissRequest = close,
            confirmButton = { TextButton(close) { Text(stringResource(R.string.document_ok)) } },
            text = { Text(pluralStringResource(R.plurals.library_import_failed, result.failed, result.failed)) },
        )
    }
}

@Composable
internal fun LibraryContent(
    documents: List<DocumentSummary>?,
    import: ImportState.Running?,
    onScan: () -> Unit,
    onImport: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 152.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = insets.calculateLeftPadding(direction) + SCREEN_MARGIN,
                top = insets.calculateTopPadding() + 28.dp,
                end = insets.calculateRightPadding(direction) + SCREEN_MARGIN,
                // Room for the last row to scroll clear of the scan button.
                bottom = insets.calculateBottomPadding() + 112.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            item(key = "title", span = { GridItemSpan(maxLineSpan) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.library_title),
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    ImportButton(import, onImport)
                }
            }
            items(documents.orEmpty(), key = { it.id }) { document ->
                DocumentCard(document, onClick = { onOpen(document.id) }, Modifier.animateItem())
            }
        }
        if (documents?.isEmpty() == true) EmptyLibrary(Modifier.align(Alignment.Center))
        ExtendedFloatingActionButton(
            onClick = onScan,
            // This button hides its text from screen readers, and reads out the icon's description instead.
            icon = { Icon(painterResource(UiR.drawable.ic_document_scanner), stringResource(R.string.library_scan)) },
            text = { Text(stringResource(R.string.library_scan)) },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            elevation = FloatingActionButtonDefaults.elevation(3.dp, 1.dp, 3.dp, 4.dp),
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp),
        )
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

@Composable
private fun DocumentCard(document: DocumentSummary, onClick: () -> Unit, modifier: Modifier) {
    Column(
        modifier.clip(MaterialTheme.shapes.medium).clickable(onClick = onClick),
    ) {
        // The page lies on a tinted tile at its own proportions, the way it would on a desk.
        Box(
            Modifier.fillMaxWidth().aspectRatio(.82f)
                .background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.medium)
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = document.cover,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.dropShadow(RectangleShape, Shadow(radius = 10.dp, color = Color.Black, alpha = .16f)),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            document.title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        Text(
            stringResource(
                R.string.library_meta,
                pluralStringResource(R.plurals.library_pages, document.pageCount, document.pageCount),
                relativeDay(document),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 2.dp, end = 2.dp, bottom = 6.dp),
        )
    }
}

/** "14:30" today, and the date before that. */
@Composable
private fun relativeDay(document: DocumentSummary): String {
    val context = LocalContext.current
    val time = document.updatedAt.toEpochMilli()
    return remember(context, time) {
        val style = if (DateUtils.isToday(time)) DateUtils.FORMAT_SHOW_TIME else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
        DateUtils.formatDateTime(context, time, style)
    }
}

@Composable
private fun EmptyLibrary(modifier: Modifier) {
    val outline = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.outlineVariant
    Column(modifier.padding(horizontal = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(width = 132.dp, height = 148.dp)) {
            // A sheet seen at an angle, marked the way the camera marks it.
            val corners = listOf(Offset(.16f, .05f), Offset(.9f, .13f), Offset(.99f, .93f), Offset(.02f, .97f))
                .map { Offset(it.x * size.width, it.y * size.height) }
            fun at(u: Float, v: Float): Offset {
                val top = corners[0] + (corners[1] - corners[0]) * u
                val bottom = corners[3] + (corners[2] - corners[3]) * u
                return top + (bottom - top) * v
            }
            for ((row, length) in listOf(.44f, .8f, .8f, .62f).withIndex()) {
                val v = .26f + row * .16f
                drawLine(ink, at(.16f, v), at(.04f + length, v), 5.dp.toPx(), StrokeCap.Round)
            }
            drawPageOutline(corners, outline, line = 2.dp, bracket = 4.5.dp, reach = .2f)
        }
        Spacer(Modifier.height(28.dp))
        Text(
            stringResource(R.string.library_empty_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.library_empty_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 300.dp),
        )
    }
}

private val SCREEN_MARGIN = 20.dp

/** More than this at once is more likely a slip than a document. */
private const val MAX_IMPORT = 50
