package com.capsopasme.scanner.feature.library

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.capsopasme.scanner.core.model.Page
import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.ui.R as UiR
import kotlin.math.roundToInt

/** Something that was searched for, on a page of the document. It can go on in the next line. */
internal data class Hit(val pageIndex: Int, val places: List<Quad>)

/** All places of [words], in the order of the pages. */
internal fun findInDocument(pages: List<Page>, texts: Map<String, PageText>, words: List<String>): List<Hit> =
    pages.flatMapIndexed { index, page -> texts[page.id]?.find(words).orEmpty().map { Hit(index, it) } }

/** Which of the [hits] is being looked at. */
@Stable
internal class HitPosition(private val index: MutableIntState) {
    fun of(hits: List<Hit>): Int = index.intValue.coerceIn(0, maxOf(0, hits.lastIndex))

    /** Goes on by [step], and from the last to the first. */
    fun move(hits: List<Hit>, step: Int) {
        if (hits.isNotEmpty()) index.intValue = Math.floorMod(of(hits) + step, hits.size)
    }
}

/** Brings the current hit into view: at first, and whenever another one becomes the current one. */
@Composable
internal fun rememberHitPosition(hits: List<Hit>, pages: List<Page>, list: LazyListState): HitPosition {
    val index = rememberSaveable { mutableIntStateOf(0) }
    val position = remember(index) { HitPosition(index) }
    var shown by rememberSaveable { mutableStateOf<Int?>(null) }
    val density = LocalDensity.current
    val current = position.of(hits)
    LaunchedEffect(current, hits.isEmpty()) {
        val hit = hits.getOrNull(current) ?: return@LaunchedEffect
        if (shown == current) return@LaunchedEffect
        val isFirst = shown == null
        shown = current
        val page = pages[hit.pageIndex]
        val (width, above) = with(density) {
            minOf(list.layoutInfo.viewportSize.width.toDp() - PageMargin * 2, MaxPageWidth).toPx() to 160.dp.toPx()
        }
        val top = hit.places.first().topLeft.y * width * page.height / page.width
        val offset = maxOf(0f, top - above).roundToInt()
        if (isFirst) list.scrollToItem(hit.pageIndex, offset) else list.animateScrollToItem(hit.pageIndex, offset)
    }
    return position
}

@Composable
internal fun FindBar(query: String, hits: List<Hit>, position: HitPosition, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.find_position, query, if (hits.isEmpty()) 0 else position.of(hits) + 1, hits.size),
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
        IconButton({ position.move(hits, -1) }, enabled = hits.size > 1) {
            Icon(painterResource(UiR.drawable.ic_keyboard_arrow_up), stringResource(R.string.find_previous))
        }
        IconButton({ position.move(hits, 1) }, enabled = hits.size > 1) {
            Icon(painterResource(UiR.drawable.ic_keyboard_arrow_down), stringResource(R.string.find_next))
        }
        IconButton(onClose) { Icon(painterResource(UiR.drawable.ic_close), stringResource(R.string.find_close)) }
    }
}
