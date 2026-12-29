package com.capsopasme.scanner.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.PageLook
import com.capsopasme.scanner.core.ui.FittingText
import com.capsopasme.scanner.core.ui.LightSystemBarIcons
import com.capsopasme.scanner.core.ui.LimitedTextScale
import com.capsopasme.scanner.core.ui.R as UiR
import com.capsopasme.scanner.core.ui.ScannerTheme
import com.capsopasme.scanner.core.ui.label

@Composable
internal fun EnhanceScreen(pageId: String, onClose: () -> Unit) {
    val viewModel = hiltViewModel<EnhanceViewModel, EnhanceViewModel.Factory> { it.create(pageId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val currentOnClose by rememberUpdatedState(onClose)
    LaunchedEffect(state.isDone) { if (state.isDone) currentOnClose() }

    LightSystemBarIcons()
    // Dark in every theme, like the corner editor: white paper is judged best against black.
    ScannerTheme(darkTheme = true) {
        EnhanceContent(
            state,
            EnhanceActions(
                onClose = onClose,
                onFilter = viewModel::setFilter,
                onBrightness = viewModel::setBrightness,
                onContrast = viewModel::setContrast,
                onReset = viewModel::resetTuning,
                onTurn = viewModel::turn,
                onTilt = viewModel::setTilt,
                onStraighten = viewModel::straighten,
                onAllPages = viewModel::setAllPages,
                onApply = viewModel::apply,
                onDismissProblem = viewModel::dismissProblem,
            ),
        )
    }
}

internal class EnhanceActions(
    val onClose: () -> Unit = {},
    val onFilter: (PageFilter) -> Unit = {},
    val onBrightness: (Int) -> Unit = {},
    val onContrast: (Int) -> Unit = {},
    val onReset: () -> Unit = {},
    val onTurn: (clockwise: Boolean) -> Unit = {},
    val onTilt: (Float) -> Unit = {},
    val onStraighten: () -> Unit = {},
    val onAllPages: (Boolean) -> Unit = {},
    val onApply: () -> Unit = {},
    val onDismissProblem: () -> Unit = {},
)

private enum class EnhanceTool(val icon: Int, val text: Int) {
    Filter(UiR.drawable.ic_photo_filter, R.string.enhance_filter),
    Adjust(UiR.drawable.ic_tune, R.string.enhance_adjust),
    Rotate(UiR.drawable.ic_rotate_right, R.string.enhance_rotate),
}

@Composable
internal fun EnhanceContent(state: EnhanceUiState, actions: EnhanceActions) {
    var tool by rememberSaveable { mutableStateOf(EnhanceTool.Filter) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        EditorBar(stringResource(R.string.enhance_title), actions.onClose)
        Preview(state, showGrid = tool == EnhanceTool.Rotate, actions.onDismissProblem, Modifier.weight(1f).fillMaxWidth())
        // As high as the tallest panel, so that the page stays put when switching between them.
        Box(Modifier.fillMaxWidth().heightIn(min = 144.dp), contentAlignment = Alignment.Center) {
            val edit = state.edit
            if (edit != null) {
                when (tool) {
                    EnhanceTool.Filter -> FilterPanel(edit.look.filter, edit.quarterTurns, state.samples, state.isReady, actions.onFilter)
                    EnhanceTool.Adjust -> AdjustPanel(edit.look, state.isReady, actions)
                    EnhanceTool.Rotate -> RotatePanel(edit.tilt, state.work, state.isReady, actions)
                }
            }
        }
        if (state.pageCount > 1) {
            Scope(state, isTurning = tool == EnhanceTool.Rotate, actions.onAllPages)
        }
        LimitedTextScale {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(Modifier.selectableGroup()) {
                    for (entry in EnhanceTool.entries) {
                        val isSelected = entry == tool
                        Tool(
                            entry.icon, stringResource(entry.text), enabled = true, onClick = { tool = entry },
                            modifier = Modifier.semantics {
                                role = Role.Tab
                                selected = isSelected
                            },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        )
                    }
                }
                Button(
                    actions.onApply,
                    Modifier.weight(1f).padding(start = 8.dp),
                    enabled = state.isReady,
                    contentPadding = PaddingValues(vertical = 14.dp),
                ) {
                    val saving = state.work as? EnhanceUiState.Work.Saving
                    if (saving == null) {
                        FittingText(stringResource(R.string.editor_apply))
                    } else {
                        CircularProgressIndicator(
                            Modifier.size(20.dp), color = MaterialTheme.colorScheme.onSurface, trackColor = Color.Transparent, strokeWidth = 2.dp,
                        )
                        if (saving.total > 0) {
                            FittingText(
                                stringResource(R.string.enhance_saving, minOf(saving.done + 1, saving.total), saving.total),
                                Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Preview(state: EnhanceUiState, showGrid: Boolean, onDismissProblem: () -> Unit, modifier: Modifier) {
    var isComparing by remember { mutableStateOf(false) }
    val isChanged = state.edit != null && state.edit.look != PageLook()
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val shown = if (isComparing) state.original ?: state.preview else state.preview
            if (shown != null && state.edit != null) {
                val description = stringResource(R.string.enhance_preview)
                TurnedPage(
                    remember(shown) { shown.bitmap.asImageBitmap() },
                    Color(shown.paper),
                    state.edit.quarterTurns,
                    state.edit.tilt,
                    showGrid,
                    Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)
                        .semantics {
                            contentDescription = description
                            role = Role.Image
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onPress = {
                                    isComparing = true
                                    tryAwaitRelease()
                                    isComparing = false
                                },
                            )
                        },
                )
            }
            if (state.work == EnhanceUiState.Work.Loading) CircularProgressIndicator()
            if (isComparing && isChanged) {
                Message(stringResource(PageFilter.Original.label), isError = false, onDismiss = {}, Modifier.align(Alignment.TopCenter))
            }
            state.problem?.let { problem ->
                val text = when (problem) {
                    EnhanceUiState.Problem.NotLoaded -> R.string.enhance_not_loaded
                    EnhanceUiState.Problem.NoLines -> R.string.enhance_no_lines
                    EnhanceUiState.Problem.NotSaved -> R.string.editor_not_saved
                }
                val isError = problem != EnhanceUiState.Problem.NoLines
                Message(stringResource(text), isError, onDismissProblem, Modifier.align(Alignment.BottomCenter))
            }
        }
        // Always takes its room, so that the page does not jump when a filter is chosen.
        Text(
            if (isChanged && !showGrid) stringResource(R.string.enhance_compare) else "",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 6.dp),
            textAlign = TextAlign.Center,
        )
    }
}

/** Which pages are changed. Turning is always about one page, and this says so. */
@Composable
private fun Scope(state: EnhanceUiState, isTurning: Boolean, onAllPages: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val style = MaterialTheme.typography.labelLarge
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        if (isTurning) {
            Text(stringResource(R.string.enhance_this_page), style = style, color = color)
        } else {
            Row(
                Modifier.toggleable(state.allPages, enabled = state.isReady, role = Role.Checkbox, onValueChange = onAllPages)
                    .heightIn(min = 40.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(state.allPages, onCheckedChange = null, enabled = state.isReady)
                Text(
                    pluralStringResource(R.plurals.enhance_all_pages, state.pageCount, state.pageCount),
                    Modifier.padding(start = 10.dp), style = style, color = if (state.allPages) MaterialTheme.colorScheme.onSurface else color,
                )
            }
        }
    }
}
