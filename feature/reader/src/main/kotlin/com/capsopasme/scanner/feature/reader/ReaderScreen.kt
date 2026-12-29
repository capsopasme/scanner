package com.capsopasme.scanner.feature.reader

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.capsopasme.scanner.core.data.ShareIntents
import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.ui.FittingText
import com.capsopasme.scanner.core.ui.R as UiR
import com.capsopasme.scanner.core.ui.copyText

@Composable
internal fun ReaderScreen(key: ReaderKey, onClose: () -> Unit) {
    val viewModel = hiltViewModel<ReaderViewModel, ReaderViewModel.Factory> { it.create(key) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val currentOnClose by rememberUpdatedState(onClose)
    LaunchedEffect(state.isGone) { if (state.isGone) currentOnClose() }
    ReaderContent(
        state,
        firstPageId = key.pageId,
        onClose = onClose,
        onCopy = context::copyText,
        onShare = { context.startActivity(ShareIntents.text(it)) },
    )
}

@Composable
internal fun ReaderContent(
    state: ReaderUiState,
    firstPageId: String,
    onClose: () -> Unit,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
) {
    if (state.pages.isEmpty()) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        return
    }
    val pager = rememberPagerState(state.pages.indexOfFirst { it.id == firstPageId }.coerceAtLeast(0)) { state.pages.size }
    val page = state.pages[pager.currentPage.coerceAtMost(state.pages.lastIndex)]
    val text = state.texts[page.id]
    var showsText by rememberSaveable { mutableStateOf(false) }
    // Another page, or the same one read again, has nothing selected.
    var selection by remember(page.id, text) { mutableStateOf<TextRange?>(null) }
    BackHandler(enabled = selection != null) { selection = null }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            ReaderBar(
                stringResource(R.string.reader_page, pager.currentPage + 1, state.pages.size),
                canShowText = text?.lines?.isNotEmpty() == true || showsText,
                showsText,
                onClose,
                onToggleText = {
                    showsText = !showsText
                    selection = null
                },
            )
        },
        bottomBar = {
            TextBar(
                text, selection, showsText, onCopy, onShare,
                onSelectAll = { if (text != null) selection = TextRange(0, text.text.length) },
                onClear = { selection = null },
            )
        },
    ) { padding ->
        HorizontalPager(pager, Modifier.fillMaxSize(), key = { state.pages[it].id }, beyondViewportPageCount = 0) { index ->
            val shown = state.pages[index]
            val itsText = state.texts[shown.id]
            if (showsText) {
                PlainText(itsText, padding)
            } else {
                PageView(
                    shown,
                    itsText,
                    state.words,
                    description = stringResource(R.string.reader_page, index + 1, state.pages.size),
                    selection = selection.takeIf { shown.id == page.id },
                    onSelect = { if (shown.id == page.id) selection = it },
                    Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderBar(title: String, canShowText: Boolean, showsText: Boolean, onClose: () -> Unit, onToggleText: () -> Unit) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            IconButton(onClose) { Icon(painterResource(UiR.drawable.ic_arrow_back), stringResource(R.string.reader_back)) }
        },
        actions = {
            if (canShowText) {
                IconButton(onToggleText) {
                    Icon(
                        painterResource(if (showsText) UiR.drawable.ic_image else UiR.drawable.ic_article),
                        stringResource(if (showsText) R.string.reader_show_page else R.string.reader_show_text),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
}

/** The text by itself: easy to read, whatever the page looks like, and also for screen readers. */
@Composable
private fun PlainText(text: PageText?, padding: PaddingValues) {
    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
        SelectionContainer {
            Text(
                text?.text.orEmpty(),
                Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
}

private enum class BarState { Unread, Empty, Ready, Selected }

/** What can be done with the text of a page, or why there is none. */
@Composable
private fun TextBar(
    text: PageText?,
    selection: TextRange?,
    showsText: Boolean,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
) {
    val state = when {
        text == null -> BarState.Unread
        text.lines.isEmpty() -> BarState.Empty
        selection == null -> BarState.Ready
        else -> BarState.Selected
    }
    AnimatedContent(
        state,
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).navigationBarsPadding(),
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        contentAlignment = Alignment.Center,
        label = "text",
    ) { shown ->
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp).heightIn(min = 52.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (shown) {
                BarState.Unread -> {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Note(R.string.reader_reading)
                }
                BarState.Empty -> Note(R.string.reader_no_text)
                BarState.Ready -> {
                    if (!showsText) Note(R.string.reader_hint, Modifier.weight(1f))
                    Button({ text?.let { onCopy(it.text) } }, if (showsText) Modifier.weight(1f) else Modifier, contentPadding = ButtonPadding) {
                        ButtonLabel(UiR.drawable.ic_content_copy, R.string.reader_copy_all)
                    }
                }
                BarState.Selected -> {
                    val selected = selection?.let { text?.text?.substring(it.min, it.max) }.orEmpty()
                    TextButton(onSelectAll) { FittingText(stringResource(R.string.reader_select_all)) }
                    IconButton({ onShare(selected) }) {
                        Icon(painterResource(UiR.drawable.ic_share), stringResource(R.string.reader_share))
                    }
                    Button(
                        {
                            onCopy(selected)
                            onClear()
                        },
                        Modifier.weight(1f), contentPadding = ButtonPadding,
                    ) { ButtonLabel(UiR.drawable.ic_content_copy, R.string.reader_copy) }
                }
            }
        }
    }
}

@Composable
private fun Note(text: Int, modifier: Modifier = Modifier) = Text(
    stringResource(text), modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Suppress("UnusedReceiverParameter") // Only makes sense next to each other, in a button.
@Composable
private fun RowScope.ButtonLabel(icon: Int, text: Int) {
    Icon(painterResource(icon), contentDescription = null, Modifier.size(20.dp))
    Spacer(Modifier.width(8.dp))
    FittingText(stringResource(text))
}

private val ButtonPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
