package com.capsopasme.scanner.feature.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.capsopasme.scanner.core.data.Deletion

/** Offers to bring back what was just deleted, for as long as that is possible. */
@Composable
internal fun UndoBar(deletion: Deletion?, onUndo: (Deletion) -> Unit, modifier: Modifier = Modifier) {
    // Keeps its text while it fades away.
    var last by remember { mutableStateOf(deletion) }
    if (deletion != null && deletion != last) last = deletion
    // Already in place when a screen opens with it.
    val visible = remember { MutableTransitionState(deletion != null) }
    visible.targetState = deletion != null
    AnimatedVisibility(
        visible,
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
    ) {
        val shown = last ?: return@AnimatedVisibility
        Snackbar(
            Modifier.padding(horizontal = 16.dp).widthIn(max = 560.dp),
            action = {
                TextButton(
                    { onUndo(shown) },
                    enabled = deletion != null,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = SnackbarDefaults.actionColor, disabledContentColor = SnackbarDefaults.actionColor,
                    ),
                ) { Text(stringResource(R.string.undo)) }
            },
        ) { Text(describe(shown), maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
private fun describe(deletion: Deletion): String = when (deletion) {
    is Deletion.OfPage -> stringResource(R.string.deleted_page, deletion.number)
    is Deletion.OfDocuments -> {
        val count = deletion.documentIds.size
        if (count == 1) {
            stringResource(R.string.deleted_document, deletion.title)
        } else {
            pluralStringResource(R.plurals.deleted_documents, count, count)
        }
    }
}
