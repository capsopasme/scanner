package com.capsopasme.scanner.feature.library

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.capsopasme.scanner.core.data.BackupException
import com.capsopasme.scanner.core.data.RestoreResult
import java.time.LocalDate

/** Goes through [task] with the user, or shows how the last one is going when it is null. */
@Composable
internal fun BackupDialogs(task: BackupTask?, onClose: () -> Unit) {
    val viewModel = hiltViewModel<BackupViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val target = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ZIP), viewModel::backUp)
    val source = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), viewModel::restore)
    val name = stringResource(R.string.backup_file_name, LocalDate.now().toString())
    when (task) {
        BackupTask.BackUp -> {
            val size by viewModel.size.collectAsStateWithLifecycle(null)
            BackupIntro(size, onClose) {
                onClose()
                target.launch(name)
            }
        }
        BackupTask.Restore -> RestoreIntro(onClose) {
            onClose()
            // Some apps do not know what a ZIP file is.
            source.launch(arrayOf(ZIP, "application/x-zip-compressed", "application/octet-stream"))
        }
        null -> BackupProgress(state, viewModel::cancel, viewModel::onOutcomeHandled)
    }
}

@Composable
internal fun BackupIntro(size: Long?, onDismiss: () -> Unit, onContinue: () -> Unit) = Dialog(
    R.string.backup_title, onDismiss, confirm = R.string.backup_continue, onConfirm = onContinue,
) {
    Text(stringResource(R.string.backup_text))
    Text(stringResource(R.string.backup_not_encrypted))
    Text(
        if (size == null) stringResource(R.string.backup_size_unknown)
        else stringResource(R.string.backup_size, Formatter.formatShortFileSize(LocalContext.current, size)),
    )
}

@Composable
internal fun RestoreIntro(onDismiss: () -> Unit, onContinue: () -> Unit) = Dialog(
    R.string.restore_title, onDismiss, confirm = R.string.restore_continue, onConfirm = onContinue,
) {
    Text(stringResource(R.string.restore_text))
}

@Composable
internal fun BackupProgress(state: BackupState, onCancel: () -> Unit, onDone: () -> Unit) {
    when (state) {
        BackupState.Idle -> Unit
        is BackupState.Running -> Running(state, onCancel)
        BackupState.BackedUp -> Result(R.string.backup_done, listOf(stringResource(R.string.backup_done_text)), onDone)
        is BackupState.Restored -> Result(R.string.restore_done, resultLines(state.result), onDone)
        is BackupState.Failed -> {
            val text = when (state.reason) {
                BackupException.Reason.NotABackup -> R.string.restore_not_a_backup
                BackupException.Reason.Damaged -> R.string.restore_damaged
                BackupException.Reason.TooNew -> R.string.restore_too_new
                null -> R.string.document_export_failed_text
            }
            Result(R.string.export_failed_title, listOf(stringResource(text)), onDone)
        }
    }
}

@Composable
private fun Running(state: BackupState.Running, onCancel: () -> Unit) {
    // Nothing else can be done meanwhile, so that what is being copied does not change.
    AlertDialog(
        onDismissRequest = {},
        confirmButton = { TextButton(onCancel) { Text(stringResource(R.string.document_cancel)) } },
        title = { Text(stringResource(if (state.task == BackupTask.BackUp) R.string.backup_running else R.string.restore_running)) },
        text = {
            KeepScreenOn()
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Text(stringResource(R.string.backup_keep_open))
                val part = state.part
                if (part == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ part }, Modifier.fillMaxWidth())
            }
        },
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    )
}

/** Android may stop an app soon after the screen has gone dark, and with it what it was doing. */
@Composable
internal fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun resultLines(result: RestoreResult): List<String> = listOfNotNull(
    if (result.added == 0) stringResource(R.string.restore_nothing_added)
    else pluralStringResource(R.plurals.restore_added, result.added, result.added),
    if (result.alreadyHere == 0) null
    else pluralStringResource(R.plurals.restore_already_here, result.alreadyHere, result.alreadyHere),
    if (result.damagedPages == 0) null
    else pluralStringResource(R.plurals.restore_damaged_pages, result.damagedPages, result.damagedPages),
)

@Composable
private fun Result(title: Int, lines: List<String>, onDone: () -> Unit) = AlertDialog(
    onDismissRequest = onDone,
    confirmButton = { TextButton(onDone) { Text(stringResource(R.string.document_ok)) } },
    title = { Text(stringResource(title)) },
    text = { Lines { lines.forEach { Text(it) } } },
)

@Composable
private fun Dialog(title: Int, onDismiss: () -> Unit, confirm: Int, onConfirm: () -> Unit, content: @Composable () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    confirmButton = { TextButton(onConfirm) { Text(stringResource(confirm)) } },
    dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.document_cancel)) } },
    title = { Text(stringResource(title)) },
    text = { Lines(content) },
)

@Composable
private fun Lines(content: @Composable () -> Unit) =
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }

private const val ZIP = "application/zip"
