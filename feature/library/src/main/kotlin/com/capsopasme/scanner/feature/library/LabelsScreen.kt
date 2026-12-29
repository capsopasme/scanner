package com.capsopasme.scanner.feature.library

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.capsopasme.scanner.core.data.DocumentRepository
import com.capsopasme.scanner.core.data.LabelRepository
import com.capsopasme.scanner.core.model.Folder
import com.capsopasme.scanner.core.model.Label
import com.capsopasme.scanner.core.model.Tag
import com.capsopasme.scanner.core.ui.R as UiR
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal data class LabelsUiState(
    val folders: List<Folder> = emptyList(),
    val tags: List<Tag> = emptyList(),
    /** Documents for each label, by its id. */
    val counts: Map<String, Int> = emptyMap(),
)

@HiltViewModel
internal class LabelsViewModel @Inject constructor(
    documents: DocumentRepository,
    private val labels: LabelRepository,
) : ViewModel() {
    val state: StateFlow<LabelsUiState?> = combine(documents.documents, labels.folders, labels.tags) { documents, folders, tags ->
        val counts = documents.flatMap { it.tags + listOfNotNull(it.folder) }.groupingBy(Label::id).eachCount()
        LabelsUiState(folders.inReadingOrder(), tags.inReadingOrder(), counts)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_DELAY_MS), null)

    fun createFolder(name: String) = act { labels.createFolder(name) }

    fun createTag(name: String) = act { labels.createTag(name) }

    fun rename(label: Label, name: String) = act {
        when (label) {
            is Folder -> labels.renameFolder(label.id, name)
            is Tag -> labels.renameTag(label.id, name)
        }
    }

    fun delete(label: Label) = act {
        when (label) {
            is Folder -> labels.deleteFolder(label.id)
            is Tag -> labels.deleteTag(label.id)
        }
    }

    private fun act(action: suspend () -> Unit) {
        viewModelScope.launch { action() }
    }
}

@Composable
internal fun LabelsScreen(onBack: () -> Unit) {
    val viewModel = hiltViewModel<LabelsViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    LabelsContent(state, onBack, viewModel::createFolder, viewModel::createTag, viewModel::rename, viewModel::delete)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LabelsContent(
    state: LabelsUiState?,
    onBack: () -> Unit,
    onCreateFolder: (String) -> Unit,
    onCreateTag: (String) -> Unit,
    onRename: (Label, String) -> Unit,
    onDelete: (Label) -> Unit,
) {
    var renaming by remember { mutableStateOf<Label?>(null) }
    var deleting by remember { mutableStateOf<Label?>(null) }
    // The title of the dialog that asks for a new name.
    var creating by remember { mutableStateOf<Int?>(null) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.labels_title)) },
                navigationIcon = {
                    IconButton(onBack) {
                        Icon(painterResource(UiR.drawable.ic_arrow_back), stringResource(R.string.document_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            )
        },
    ) { padding ->
        if (state == null) return@Scaffold
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 24.dp),
        ) {
            section(R.string.folders, R.string.folder_new, R.string.folders_empty, state.folders, state.counts, { creating = R.string.folder_new }, { renaming = it }, { deleting = it })
            section(R.string.tags, R.string.tag_new, R.string.tags_empty, state.tags, state.counts, { creating = R.string.tag_new }, { renaming = it }, { deleting = it })
        }
    }
    if (state == null) return
    creating?.let { title ->
        val isFolder = title == R.string.folder_new
        NameDialog(
            title, "", if (isFolder) state.folders else state.tags,
            onDismiss = { creating = null }, onConfirm = if (isFolder) onCreateFolder else onCreateTag,
        )
    }
    renaming?.let { label ->
        val others = (if (label is Folder) state.folders else state.tags).filter { it.id != label.id }
        NameDialog(R.string.rename, label.name, others, onDismiss = { renaming = null }) { onRename(label, it) }
    }
    deleting?.let { label ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(if (label is Folder) R.string.folder_delete_title else R.string.tag_delete_title, label.name)) },
            text = { Text(stringResource(if (label is Folder) R.string.folder_delete_text else R.string.tag_delete_text)) },
            confirmButton = {
                TextButton({
                    deleting = null
                    onDelete(label)
                }) { Text(stringResource(R.string.document_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.document_cancel)) } },
        )
    }
}

private fun LazyListScope.section(
    title: Int,
    new: Int,
    empty: Int,
    labels: List<Label>,
    counts: Map<String, Int>,
    onCreate: () -> Unit,
    onRename: (Label) -> Unit,
    onDelete: (Label) -> Unit,
) {
    item(key = title) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(title),
                Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onCreate) { Text(stringResource(new)) }
        }
    }
    if (labels.isEmpty()) {
        item(key = empty) {
            Text(
                stringResource(empty),
                Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    items(labels, key = Label::id) { label ->
        Row(
            Modifier.animateItem().fillMaxWidth().heightIn(min = 56.dp).padding(start = 20.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(if (label is Folder) UiR.drawable.ic_folder else UiR.drawable.ic_sell),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            val count = counts[label.id] ?: 0
            // The number of documents moves below the name when the two do not fit next to each other.
            FlowRow(
                Modifier.weight(1f).padding(start = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label.name, Modifier.padding(end = 16.dp), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    pluralStringResource(R.plurals.documents, count, count),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Menu(stringResource(R.string.label_more, label.name)) { close ->
                MenuItem(R.string.rename, UiR.drawable.ic_edit) {
                    close()
                    onRename(label)
                }
                MenuItem(R.string.document_delete, UiR.drawable.ic_delete) {
                    close()
                    onDelete(label)
                }
            }
        }
    }
}
