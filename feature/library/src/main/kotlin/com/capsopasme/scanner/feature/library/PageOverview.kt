package com.capsopasme.scanner.feature.library

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import com.capsopasme.scanner.core.model.Page

/** All pages at a glance, to put them in order. A tap goes to a page. */
@Composable
internal fun PageOverview(
    pages: List<Page>,
    grid: LazyGridState,
    padding: PaddingValues,
    onOpen: (pageId: String) -> Unit,
    onReorder: (pageIds: List<String>) -> Unit,
) {
    val byId = pages.associateBy(Page::id)
    val drag = rememberPageDrag(grid, pages.map(Page::id), onReorder)
    // The margins are around the grid, not in it, so that fingers and pages are measured from the same corner.
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 96.dp),
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp).dragsPages(drag).testTag("overview"),
        state = grid,
        contentPadding = PaddingValues(
            top = padding.calculateTopPadding() + 4.dp,
            bottom = padding.calculateBottomPadding() + 24.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = HINT, span = { GridItemSpan(maxLineSpan) }) {
            Text(
                stringResource(R.string.overview_hint),
                Modifier.padding(start = 4.dp, bottom = 4.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Pages that were deleted a moment ago can still be in the order.
        val shown = drag.order.mapNotNull(byId::get)
        itemsIndexed(shown, key = { _, page -> page.id }) { index, page ->
            val isHeld = page.id == drag.draggedId
            val isMoving = isHeld || page.id == drag.settlingId
            val lift by animateFloatAsState(if (isHeld) 1f else 0f, label = "lift")
            PageTile(
                page, index, shown.size, drag, onOpen,
                if (isMoving) {
                    Modifier.zIndex(1f).graphicsLayer {
                        val offset = drag.offset(page.id)
                        translationX = offset.x
                        translationY = offset.y
                        scaleX = 1f + .06f * lift
                        scaleY = 1f + .06f * lift
                    }
                } else {
                    Modifier.animateItem()
                },
            )
        }
    }
}

@Composable
private fun PageTile(page: Page, index: Int, count: Int, drag: PageDrag, onOpen: (String) -> Unit, modifier: Modifier) {
    val description = stringResource(R.string.document_page, index + 1, count)
    val earlier = stringResource(R.string.overview_earlier)
    val later = stringResource(R.string.overview_later)
    Column(
        modifier.clip(MaterialTheme.shapes.small).clickable { onOpen(page.id) }.semantics {
            contentDescription = description
            customActions = buildList {
                if (index > 0) add(CustomAccessibilityAction(earlier) { drag.shift(page.id, -1) })
                if (index < count - 1) add(CustomAccessibilityAction(later) { drag.shift(page.id, 1) })
            }
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(.8f)
                .background(
                    if (page.id == drag.draggedId) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    MaterialTheme.shapes.small,
                ),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = page.image,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.padding(8.dp)
                    .aspectRatio(page.width.toFloat() / page.height, matchHeightConstraintsFirst = page.height * .8f > page.width)
                    .dropShadow(RectangleShape, Shadow(radius = 6.dp, color = Color.Black, alpha = .16f)),
            )
        }
        Text(
            "${index + 1}",
            Modifier.padding(vertical = 4.dp).clearAndSetSemantics {},
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private const val HINT = "hint"
