package com.capsopasme.scanner.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.ui.FittingText
import com.capsopasme.scanner.core.ui.LightSystemBarIcons
import com.capsopasme.scanner.core.ui.R as UiR
import com.capsopasme.scanner.core.ui.ScannerTheme

@Composable
internal fun CropScreen(pageId: String, onClose: () -> Unit) {
    val viewModel = hiltViewModel<CropViewModel, CropViewModel.Factory> { it.create(pageId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val currentOnClose by rememberUpdatedState(onClose)
    LaunchedEffect(state.isDone) { if (state.isDone) currentOnClose() }

    val context = LocalContext.current
    val painter = rememberAsyncImagePainter(
        remember(context, state.photo) { ImageRequest.Builder(context).data(state.photo).size(PHOTO_SIZE).build() },
    )
    val loaded by painter.state.collectAsStateWithLifecycle()

    LightSystemBarIcons()
    // Dark in every theme, so that the edge of white paper stands out.
    ScannerTheme(darkTheme = true) {
        CropContent(
            state = state,
            photo = (loaded as? AsyncImagePainter.State.Success)?.painter,
            onClose = onClose,
            onOutline = viewModel::setOutline,
            onSearch = viewModel::search,
            onApply = viewModel::apply,
            onDismissProblem = viewModel::dismissProblem,
        )
    }
}

@Composable
internal fun CropContent(
    state: CropUiState,
    photo: Painter?,
    onClose: () -> Unit,
    onOutline: (Quad) -> Unit,
    onSearch: () -> Unit,
    onApply: () -> Unit,
    onDismissProblem: () -> Unit,
) {
    val isReady = photo != null && state.work == CropUiState.Work.None
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        EditorBar(stringResource(R.string.crop_title), onClose)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (photo != null) CropArea(photo, state.outline, onOutline, Modifier.fillMaxSize())
            if (!isReady) CircularProgressIndicator()
            state.problem?.let { problem ->
                val isError = problem == CropUiState.Problem.NotSaved
                Message(
                    stringResource(if (isError) R.string.editor_not_saved else R.string.crop_nothing_found),
                    isError, onDismissProblem, Modifier.align(Alignment.BottomCenter),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Tool(UiR.drawable.ic_document_scanner, stringResource(R.string.crop_search), isReady, onSearch)
            Tool(UiR.drawable.ic_crop_free, stringResource(R.string.crop_whole), isReady, { onOutline(Quad.Full) })
            Button(
                onApply,
                Modifier.weight(1f).padding(start = 8.dp),
                enabled = isReady,
                contentPadding = PaddingValues(vertical = 14.dp),
            ) { FittingText(stringResource(R.string.editor_apply)) }
        }
    }
}

/** Enough for the loupe to stay sharp, at a fraction of the memory the full photo needs. */
private const val PHOTO_SIZE = 2560
