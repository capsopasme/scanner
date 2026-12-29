package com.capsopasme.scanner.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import com.capsopasme.scanner.core.model.Folder
import com.capsopasme.scanner.core.model.Label
import com.capsopasme.scanner.core.model.Tag
import com.capsopasme.scanner.core.ui.R as UiR

/** Search, folders and tags. Stays on top of the documents, which scroll away under it. */
@Composable
internal fun LibraryHeader(state: LibraryUiState, query: TextFieldState, margin: Dp, actions: LibraryActions) {
    Column(Modifier.bleed(margin).background(MaterialTheme.colorScheme.background).padding(bottom = 12.dp)) {
        SearchField(query, Modifier.padding(start = margin, end = margin, top = 6.dp, bottom = 4.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = margin),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(state.folders, key = Folder::id) { folder ->
                LabelChip(folder, folder.id == state.filter.folderId, Modifier.animateItem()) { actions.onToggleFolder(folder.id) }
            }
            items(state.tags, key = Tag::id) { tag ->
                LabelChip(tag, tag.id in state.filter.tagIds, Modifier.animateItem()) { actions.onToggleTag(tag.id) }
            }
            item(key = "manage") {
                if (state.folders.isEmpty() && state.tags.isEmpty()) {
                    AssistChip(
                        actions.onManageLabels,
                        label = { Text(stringResource(R.string.labels_title)) },
                        leadingIcon = {
                            Icon(painterResource(UiR.drawable.ic_create_new_folder), null, Modifier.size(AssistChipDefaults.IconSize))
                        },
                    )
                } else {
                    IconButton(actions.onManageLabels) {
                        Icon(
                            painterResource(UiR.drawable.ic_edit), stringResource(R.string.labels_title), Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** Reaches [margin] further to both sides than its place in the list, so that nothing shows beside it. */
private fun Modifier.bleed(margin: Dp) = layout { measurable, constraints ->
    val extra = margin.roundToPx()
    val placeable = measurable.measure(constraints.offset(horizontal = 2 * extra))
    layout(placeable.width - 2 * extra, placeable.height) { placeable.place(-extra, 0) }
}

@Composable
private fun SearchField(query: TextFieldState, modifier: Modifier) {
    val focus = LocalFocusManager.current
    TextField(
        query,
        modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.library_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(painterResource(UiR.drawable.ic_search), contentDescription = null) },
        trailingIcon = if (query.text.isEmpty()) {
            null
        } else {
            {
                IconButton({ query.clearText() }) {
                    Icon(painterResource(UiR.drawable.ic_close), stringResource(R.string.library_search_clear))
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        // Results are shown while typing. All that is left to do is to make room for them.
        onKeyboardAction = { focus.clearFocus() },
        lineLimits = TextFieldLineLimits.SingleLine,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

@Composable
private fun LabelChip(label: Label, isChosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    FilterChip(
        isChosen,
        onClick,
        label = {
            Text(
                if (label is Tag) "#${label.name}" else label.name,
                Modifier.widthIn(max = 180.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = modifier,
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        leadingIcon = if (label is Folder) {
            { Icon(painterResource(UiR.drawable.ic_folder), null, Modifier.size(FilterChipDefaults.IconSize)) }
        } else {
            null
        },
    )
}

/** Says why no documents are shown although there are some. */
@Composable
internal fun NothingFound(state: LibraryUiState, onClearFilter: () -> Unit, modifier: Modifier) {
    val isJustAFolder = state.filter.query.isBlank() && state.filter.tagIds.isEmpty()
    Column(
        modifier.fillMaxWidth().padding(top = 56.dp).semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            stringResource(if (isJustAFolder) R.string.library_folder_empty_title else R.string.library_nothing_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(if (isJustAFolder) R.string.library_folder_empty_text else R.string.library_nothing_text),
            Modifier.widthIn(max = 300.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        TextButton(onClearFilter) { Text(stringResource(R.string.library_show_all)) }
    }
}
