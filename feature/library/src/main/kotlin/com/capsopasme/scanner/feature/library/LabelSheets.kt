package com.capsopasme.scanner.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.selectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.capsopasme.scanner.core.model.Folder
import com.capsopasme.scanner.core.model.Label
import com.capsopasme.scanner.core.model.Tag
import com.capsopasme.scanner.core.ui.R as UiR
import kotlinx.coroutines.launch

/**
 * Asks which folder documents go to. [current] is the folder all of them are in now, and null if they are
 * in different ones. With [areInNone], none of them is in any.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FolderSheet(
    folders: List<Folder>,
    current: Folder?,
    areInNone: Boolean,
    onPick: (folderId: String?) -> Unit,
    onCreate: (name: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var isNaming by rememberSaveable { mutableStateOf(false) }
    val sheet = rememberLabelSheetState()
    val scope = rememberCoroutineScope()
    // The sheet slides away before anything changes behind it.
    val finish = { action: () -> Unit ->
        scope.launch { sheet.hide() }.invokeOnCompletion {
            onDismiss()
            action()
        }
        Unit
    }
    LabelSheet(stringResource(R.string.folder_move), sheet, onDismiss) {
        LazyColumn(Modifier.weight(1f, fill = false)) {
            item {
                SheetRow(
                    stringResource(R.string.folder_none),
                    Modifier.selectable(areInNone, role = Role.RadioButton, onClick = { finish { onPick(null) } }),
                ) { RadioButton(areInNone, onClick = null) }
            }
            items(folders, key = Folder::id) { folder ->
                val isCurrent = folder == current
                SheetRow(folder.name, Modifier.selectable(isCurrent, role = Role.RadioButton, onClick = { finish { onPick(folder.id) } })) {
                    RadioButton(isCurrent, onClick = null)
                }
            }
        }
        NewRow(R.string.folder_new) { isNaming = true }
    }
    if (isNaming) {
        NameDialog(R.string.folder_new, "", folders, onDismiss = { isNaming = false }) { name -> finish { onCreate(name) } }
    }
}

/** Sets and clears tags right away. [states] says how many of the documents have each: all, some or none. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TagSheet(
    tags: List<Tag>,
    states: Map<String, ToggleableState>,
    onSet: (tagId: String, isSet: Boolean) -> Unit,
    onCreate: (name: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var isNaming by rememberSaveable { mutableStateOf(false) }
    LabelSheet(stringResource(R.string.tags), rememberLabelSheetState(), onDismiss) {
        LazyColumn(Modifier.weight(1f, fill = false)) {
            items(tags, key = Tag::id) { tag ->
                val state = states[tag.id] ?: ToggleableState.Off
                SheetRow(
                    tag.name,
                    Modifier.triStateToggleable(state, role = Role.Checkbox, onClick = { onSet(tag.id, state != ToggleableState.On) }),
                ) { TriStateCheckbox(state, onClick = null) }
            }
        }
        NewRow(R.string.tag_new) { isNaming = true }
    }
    if (isNaming) {
        NameDialog(R.string.tag_new, "", tags, onDismiss = { isNaming = false }, onConfirm = onCreate)
    }
}

/** How many of [documents], given by their tags, have each tag. */
internal fun tagStates(documents: List<List<Tag>>): Map<String, ToggleableState> =
    documents.flatten().groupingBy(Tag::id).eachCount()
        .mapValues { (_, count) -> if (count == documents.size) ToggleableState.On else ToggleableState.Indeterminate }

/**
 * Either open or closed. With a half-open state in between, short sheets look the same in both, and Back
 * would first go from one to the other without anything to see.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun rememberLabelSheetState(): SheetState =
    rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LabelSheet(title: String, state: SheetState, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismiss, sheetState = state, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Text(
            title,
            Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        content()
    }
}

@Composable
private fun SheetRow(text: String, modifier: Modifier, control: @Composable () -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        control()
        Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun NewRow(text: Int, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(UiR.drawable.ic_add), contentDescription = null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(text), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}

/**
 * Asks for a name, with [initial] filled in and selected. A name that one of [others] has already cannot
 * be chosen.
 */
@Composable
internal fun NameDialog(
    title: Int,
    initial: String,
    others: List<Label>,
    onDismiss: () -> Unit,
    onConfirm: (name: String) -> Unit,
) {
    val field = rememberTextFieldState(initial)
    val focus = remember { FocusRequester() }
    val name = field.text.trim().toString()
    val isTaken = others.any { it.name.equals(name, ignoreCase = true) }
    val confirm = {
        if (name.isNotEmpty() && !isTaken) {
            onDismiss()
            onConfirm(name)
        }
    }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        field.edit { selectAll() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            OutlinedTextField(
                field,
                Modifier.fillMaxWidth().focusRequester(focus),
                label = { Text(stringResource(R.string.name)) },
                supportingText = if (isTaken) {
                    { Text(stringResource(R.string.name_taken)) }
                } else {
                    null
                },
                isError = isTaken,
                inputTransformation = InputTransformation.maxLengthTrim(MAX_NAME_LENGTH),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                onKeyboardAction = { confirm() },
                lineLimits = TextFieldLineLimits.SingleLine,
            )
        },
        confirmButton = {
            TextButton(confirm, enabled = name.isNotEmpty() && !isTaken) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.document_cancel)) } },
    )
}

private const val MAX_NAME_LENGTH = 120
