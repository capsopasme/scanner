package com.capsopasme.scanner.feature.library

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Moves the item at [from] to [to]. The items between them make room. */
internal fun <T> List<T>.moved(from: Int, to: Int): List<T> = toMutableList().apply { add(to, removeAt(from)) }

/**
 * The order of [current] if [dragged] is held somewhere else in it: pages that have come in the meantime
 * are at the end, and pages that are gone are left out.
 */
internal fun mergedOrder(dragged: List<String>, current: List<String>): List<String> =
    dragged.filter(current.toSet()::contains) + (current - dragged.toSet())

/**
 * Lets pages in a grid be picked up and put down somewhere else. The grid shows [order], which runs ahead of
 * the document's own order while a page is moving and until its new place has been saved.
 */
@Stable
internal class PageDrag(
    private val grid: LazyGridState,
    private val scope: CoroutineScope,
    private val haptics: HapticFeedback,
    initial: List<String>,
    private val edge: Float,
    private val onReorder: (List<String>) -> Unit,
) {
    var order: List<String> by mutableStateOf(initial)
        private set

    /** The page that is being held. */
    var draggedId: String? by mutableStateOf(null)
        private set

    /** The page that was let go and is on its way to its place. */
    var settlingId: String? by mutableStateOf(null)
        private set
    private val settling = Animatable(Offset.Zero, Offset.VectorConverter, Offset.VisibilityThreshold)

    private var saved = initial
    private var finger by mutableStateOf(Offset.Zero)
    private var grip = Offset.Zero

    /** Takes over the document's order, unless a page is being held. */
    fun update(ids: List<String>) {
        saved = ids
        order = if (draggedId == null) ids else mergedOrder(order, ids)
        if (draggedId != null && draggedId !in order) draggedId = null
    }

    /** How far the page is from its place. */
    fun offset(id: String): Offset = when (id) {
        draggedId -> item(id)?.let { finger - grip - it.place().topLeft } ?: Offset.Zero
        settlingId -> settling.value
        else -> Offset.Zero
    }

    /** Returns false when there is no page at [position]. */
    fun start(position: Offset): Boolean {
        val item = grid.layoutInfo.visibleItemsInfo.find { it.key in order && position in it.place() } ?: return false
        grip = position - item.place().topLeft
        finger = position
        settlingId = null
        draggedId = item.key as String
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        return true
    }

    fun moveTo(position: Offset) {
        finger = position
        makeRoom()
    }

    /** Lets the held page take the place of the one under its middle. */
    private fun makeRoom() {
        val id = draggedId ?: return
        val dragged = item(id) ?: return
        val middle = finger - grip + dragged.place().size.let { Offset(it.width / 2, it.height / 2) }
        val target = grid.layoutInfo.visibleItemsInfo.find { it.key != id && it.key in order && middle in it.place() } ?: return
        // The grid would follow its first page to its new place, and everything would jump.
        if (minOf(dragged.index, target.index) <= grid.firstVisibleItemIndex) {
            grid.requestScrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
        }
        order = order.moved(order.indexOf(id), order.indexOf(target.key))
        haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
    }

    fun end() {
        val id = draggedId ?: return
        val from = offset(id)
        draggedId = null
        settlingId = id
        scope.launch {
            settling.snapTo(from)
            settling.animateTo(Offset.Zero, spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = Offset.VisibilityThreshold))
            if (settlingId == id) settlingId = null
        }
        haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
        if (order != saved) onReorder(order)
    }

    /** Moves a page by one place, for those who cannot drag. Returns false when it is at the end already. */
    fun shift(id: String, by: Int): Boolean {
        val from = order.indexOf(id)
        val to = from + by
        if (from < 0 || to !in order.indices) return false
        order = order.moved(from, to)
        onReorder(order)
        return true
    }

    /** Towards the start or the end, while a page is held at the top or bottom edge: the closer, the stronger. */
    private val pull: Float by derivedStateOf {
        if (draggedId == null) return@derivedStateOf 0f
        val info = grid.layoutInfo
        val top = info.beforeContentPadding.toFloat()
        val bottom = info.viewportSize.height - info.afterContentPadding.toFloat()
        when {
            finger.y < top + edge -> (finger.y - top - edge) / edge
            finger.y > bottom - edge -> (finger.y - bottom + edge) / edge
            else -> 0f
        }.coerceIn(-1f, 1f)
    }
    val isPulling: Boolean by derivedStateOf { pull != 0f }

    suspend fun scrollWhilePulling() {
        var last = withFrameNanos { it }
        while (isPulling) {
            val now = withFrameNanos { it }
            val seconds = (now - last) / 1e9f
            last = now
            if (grid.scrollBy(pull * EDGES_PER_SECOND * edge * seconds) != 0f) makeRoom()
        }
    }

    private fun item(id: String) = grid.layoutInfo.visibleItemsInfo.find { it.key == id }

    /** Where an item is in the grid, the way fingers see it. */
    private fun LazyGridItemInfo.place(): Rect {
        val info = grid.layoutInfo
        return Rect(
            Offset(offset.x.toFloat(), (offset.y + info.beforeContentPadding).toFloat()),
            Size(size.width.toFloat(), size.height.toFloat()),
        )
    }

    private companion object {
        const val EDGES_PER_SECOND = 14f
    }
}

/** Follows the order of [ids], the pages of a document. */
@Composable
internal fun rememberPageDrag(grid: LazyGridState, ids: List<String>, onReorder: (List<String>) -> Unit): PageDrag {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val currentOnReorder by rememberUpdatedState(onReorder)
    val drag = remember(grid, scope, haptics, density) {
        PageDrag(grid, scope, haptics, ids, edge = with(density) { 72.dp.toPx() }) { currentOnReorder(it) }
    }
    LaunchedEffect(drag, ids) { drag.update(ids) }
    if (drag.isPulling) LaunchedEffect(drag) { drag.scrollWhilePulling() }
    return drag
}

/** Goes on the grid, not on its items: those come and go while it scrolls. */
internal fun Modifier.dragsPages(drag: PageDrag): Modifier = pointerInput(drag) { detectHeldDrags(drag) }

private suspend fun PointerInputScope.detectHeldDrags(drag: PageDrag) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
    if (!drag.start(held.position)) return@awaitEachGesture
    try {
        while (true) {
            // Comes before everything inside the grid, which must neither scroll nor be tapped now.
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
            val change = event.changes.find { it.id == held.id } ?: break
            if (!change.pressed) break
            drag.moveTo(change.position)
        }
    } finally {
        drag.end()
    }
}
