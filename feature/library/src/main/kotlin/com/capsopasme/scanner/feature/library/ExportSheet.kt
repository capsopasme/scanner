package com.capsopasme.scanner.feature.library

import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.capsopasme.scanner.core.data.ExportFormat
import com.capsopasme.scanner.core.data.ExportOptions
import com.capsopasme.scanner.core.data.ExportProgress
import com.capsopasme.scanner.core.data.ExportQuality
import com.capsopasme.scanner.core.data.ExportStorage
import com.capsopasme.scanner.core.data.PaperSize
import com.capsopasme.scanner.core.data.ShareIntents
import com.capsopasme.scanner.core.ui.FittingText
import com.capsopasme.scanner.core.ui.R as UiR

/** Turns documents into files, to share or to keep. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExportSheet(documentIds: List<String>, pageCount: Int, onDismiss: () -> Unit) {
    val viewModel = hiltViewModel<ExportViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val document = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.Pdf.mimeType), viewModel::saveTo)
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree(), viewModel::saveTo)

    LaunchedEffect(documentIds) { viewModel.start(documentIds) }
    LaunchedEffect(state.outcome) {
        when (val outcome = state.outcome) {
            is ExportOutcome.Share -> {
                context.startActivity(ShareIntents.files(context, outcome.files, outcome.format.mimeType))
                viewModel.onOutcomeHandled()
                currentOnDismiss()
            }
            is ExportOutcome.PickPlace -> {
                viewModel.onOutcomeHandled()
                if (outcome.files.size == 1) document.launch(outcome.files.single().name) else folder.launch(null)
            }
            is ExportOutcome.Saved -> {
                val message = if (outcome.toGallery) resources.getString(R.string.export_saved_gallery, ExportStorage.GALLERY_FOLDER) else resources.getString(R.string.export_saved)
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                viewModel.onOutcomeHandled()
                currentOnDismiss()
            }
            ExportOutcome.Failed, null -> Unit
        }
    }
    ModalBottomSheet(
        onDismissRequest = {
            viewModel.cancel()
            onDismiss()
        },
        sheetState = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        ExportContent(state, pageCount, viewModel::change, onSave = viewModel::save, onShare = viewModel::share, onCancel = viewModel::cancel)
    }
    if (state.outcome == ExportOutcome.Failed) {
        AlertDialog(
            onDismissRequest = viewModel::onOutcomeHandled,
            confirmButton = { TextButton(viewModel::onOutcomeHandled) { Text(stringResource(R.string.document_ok)) } },
            title = { Text(stringResource(R.string.export_failed_title)) },
            text = { Text(stringResource(R.string.document_export_failed_text)) },
        )
    }
}

@Composable
internal fun ExportContent(
    state: ExportUiState,
    pageCount: Int,
    onChange: ((ExportOptions) -> ExportOptions) -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onCancel: () -> Unit,
) {
    val options = state.options ?: ExportOptions()
    val isBusy = state.progress != null
    val isPdf = options.format == ExportFormat.Pdf
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 16.dp)) {
        Text(stringResource(R.string.export_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Choice(
            null, ExportFormat.entries, options.format, isBusy,
            name = {
                when (it) {
                    ExportFormat.Pdf -> R.string.export_pdf
                    ExportFormat.Jpeg -> R.string.export_jpeg
                    ExportFormat.Png -> R.string.export_png
                }
            },
        ) { format -> onChange { it.copy(format = format) } }
        Choice(
            R.string.export_quality, ExportQuality.entries, options.quality, isBusy,
            name = {
                when (it) {
                    ExportQuality.High -> R.string.export_quality_high
                    ExportQuality.Medium -> R.string.export_quality_medium
                    ExportQuality.Small -> R.string.export_quality_small
                }
            },
            hint = when (options.quality) {
                ExportQuality.High -> R.string.export_quality_high_hint
                ExportQuality.Medium -> R.string.export_quality_medium_hint
                ExportQuality.Small -> R.string.export_quality_small_hint
            },
        ) { quality -> onChange { it.copy(quality = quality) } }
        AnimatedVisibility(isPdf) {
            Column {
                Choice(
                    R.string.export_paper, PaperSize.entries, options.paper, isBusy,
                    name = {
                        when (it) {
                            PaperSize.AsScanned -> R.string.export_paper_scanned
                            PaperSize.A4 -> R.string.export_paper_a4
                            PaperSize.Letter -> R.string.export_paper_letter
                        }
                    },
                ) { paper -> onChange { it.copy(paper = paper) } }
                Row(
                    Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 56.dp)
                        .toggleable(options.withText, enabled = !isBusy, role = Role.Switch) { withText -> onChange { it.copy(withText = withText) } },
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.export_text), style = MaterialTheme.typography.bodyLarge)
                        Hint(stringResource(R.string.export_text_hint))
                    }
                    Switch(options.withText, onCheckedChange = null, enabled = !isBusy)
                }
            }
        }
        if (state.progress == null) Ready(state.size, pageCount, onSave, onShare) else Busy(state.progress, onCancel)
    }
}

@Composable
private fun Ready(size: Long?, pageCount: Int, onSave: () -> Unit, onShare: () -> Unit) {
    val pages = pluralStringResource(R.plurals.library_pages, pageCount, pageCount)
    val text = if (size == null) pages else stringResource(R.string.export_size, pages, Formatter.formatShortFileSize(LocalContext.current, size))
    Column(Modifier.heightIn(min = BottomHeight), verticalArrangement = Arrangement.Bottom) {
        Hint(text, Modifier.padding(vertical = 12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilledTonalButton(onSave, Modifier.weight(1f), contentPadding = ButtonPadding) { FittingText(stringResource(R.string.save)) }
            Button(onShare, Modifier.weight(1f), contentPadding = ButtonPadding) {
                ButtonLabel(UiR.drawable.ic_share, stringResource(R.string.document_share))
            }
        }
    }
}

@Composable
private fun Busy(progress: ExportProgress, onCancel: () -> Unit) {
    KeepScreenOn()
    val number = minOf(progress.done + 1, progress.total)
    val text = when {
        progress.total == 0 -> stringResource(R.string.document_exporting)
        progress.step == ExportProgress.Step.ReadingText -> stringResource(R.string.export_reading, number, progress.total)
        else -> stringResource(R.string.export_writing, number, progress.total)
    }
    Column(Modifier.heightIn(min = BottomHeight), verticalArrangement = Arrangement.Bottom) {
        Hint(text, Modifier.padding(vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite })
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            val bar = Modifier.weight(1f)
            if (progress.total == 0) LinearProgressIndicator(bar) else LinearProgressIndicator({ progress.done / progress.total.toFloat() }, bar)
            TextButton(onCancel, contentPadding = ButtonPadding) { Text(stringResource(R.string.document_cancel)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Choice(title: Int?, entries: List<T>, chosen: T, isBusy: Boolean, name: (T) -> Int, hint: Int? = null, onChoose: (T) -> Unit) {
    if (title != null) {
        Text(
            stringResource(title), Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = if (title == null) 16.dp else 8.dp)) {
        entries.forEachIndexed { index, entry ->
            SegmentedButton(
                entry == chosen, { onChoose(entry) }, SegmentedButtonDefaults.itemShape(index, entries.size), enabled = !isBusy,
                label = { FittingText(stringResource(name(entry))) },
                icon = {},
            )
        }
    }
    if (hint != null) Hint(stringResource(hint), Modifier.padding(top = 6.dp))
}

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** The same whether something is going on or not, so that nothing jumps. */
private val BottomHeight = 100.dp
