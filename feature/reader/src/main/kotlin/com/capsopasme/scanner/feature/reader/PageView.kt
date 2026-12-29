package com.capsopasme.scanner.feature.reader

import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.capsopasme.scanner.core.model.Page
import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.ui.Highlighter
import com.capsopasme.scanner.core.ui.SelectedText
import com.capsopasme.scanner.core.ui.drawMarks
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A page to look at closely. Its text can be selected right where it is printed. */
@Composable
internal fun PageView(
    page: Page,
    text: PageText?,
    words: List<String>,
    description: String,
    selection: TextRange?,
    onSelect: (TextRange?) -> Unit,
    modifier: Modifier,
) {
    val zoom = remember(page.id) { PageZoom() }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val reach = with(density) { 32.dp.toPx() }
    val decay = remember(density) { splineBasedDecay<Offset>(density) }
    var motion by remember { mutableStateOf<Job?>(null) }
    val currentText by rememberUpdatedState(text)
    val currentOnSelect by rememberUpdatedState(onSelect)

    fun positionAt(place: Offset, reach: Float = Float.MAX_VALUE): Int? =
        currentText?.positionAt(zoom.toPage(place), zoom.page.width * zoom.scale, zoom.page.height * zoom.scale, reach)

    BoxWithConstraints(
        modifier.clipToBounds().testTag("page")
            .semantics { contentDescription = description }
            .pointerInput(zoom) {
                detectZoom(zoom, onStart = { motion?.cancel() }, onEnd = { velocity -> motion = scope.launch { zoom.fling(velocity, decay) } })
            }
            .pointerInput(zoom) {
                detectTapGestures(
                    onDoubleTap = { motion = scope.launch { zoom.toggle(it) } },
                    onTap = { currentOnSelect(null) },
                )
            }
            .pointerInput(zoom) {
                var first = TextRange.Zero
                fun wordAt(place: Offset, reach: Float) = positionAt(place, reach)?.let { wordAt(currentText!!.text, it) }
                detectHold(
                    onHold = { place ->
                        val word = wordAt(place, reach)
                        if (word != null) {
                            first = word
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentOnSelect(word)
                        }
                        word != null
                    },
                    onMove = { place -> wordAt(place, Float.MAX_VALUE)?.let { currentOnSelect(first.through(it)) } },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val margin = with(density) { 16.dp.toPx() }
        val frame = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val fit = minOf((frame.width - 2 * margin) / page.width, (frame.height - margin) / page.height)
        val size = Size(page.width * fit, page.height * fit)
        SideEffect { zoom.layOut(frame, size) }
        val found = remember(text, words) { text?.find(words).orEmpty().flatten() }
        val selected = remember(text, selection) { selection?.let { text?.places(it.min, it.max) }.orEmpty() }
        AsyncImage(
            // Sharp when zoomed in, but never larger than a phone can draw.
            model = ImageRequest.Builder(LocalContext.current).data(page.image).size(MAX_PIXELS).build(),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.size(with(density) { size.width.toDp() }, with(density) { size.height.toDp() })
                .graphicsLayer {
                    scaleX = zoom.scale
                    scaleY = zoom.scale
                    translationX = zoom.offset.x
                    translationY = zoom.offset.y
                }
                .dropShadow(RectangleShape, Shadow(radius = 14.dp, color = Color.Black, alpha = .14f))
                .background(Color.White)
                .drawWithContent {
                    drawContent()
                    drawMarks(found, Highlighter)
                    drawMarks(selected, SelectedText)
                },
        )
        if (selection != null && selected.isNotEmpty()) {
            Box(Modifier.fillMaxSize()) {
                for (isStart in listOf(true, false)) {
                    val end = if (isStart) selected.first().bottomLeft else selected.last().bottomRight
                    Handle(isStart, position = { zoom.toFrame(end) }) { place ->
                        val position = positionAt(place) ?: return@Handle
                        onSelect(selection.withEnd(isStart, position, text!!.text.length))
                    }
                }
            }
        }
    }
}

/** Can be dragged to move one end of the selection. [position] is where that is now. */
@Composable
private fun Handle(isStart: Boolean, position: () -> Offset, onDrag: (Offset) -> Unit) {
    val color = MaterialTheme.colorScheme.primary
    val description = stringResource(if (isStart) R.string.reader_selection_start else R.string.reader_selection_end)
    val currentPosition by rememberUpdatedState(position)
    val currentOnDrag by rememberUpdatedState(onDrag)
    Box(
        Modifier.offset { currentPosition().round() - IntOffset((HandleSize / 2).roundToPx(), 0) }
            .size(HandleSize)
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                var place = Offset.Zero
                detectDragGestures(
                    // Aims at the line above the handle, not at the finger, which is below it.
                    onDragStart = { place = currentPosition() - Offset(0f, 8.dp.toPx()) },
                    onDrag = { change, amount ->
                        change.consume()
                        place += amount
                        currentOnDrag(place)
                    },
                )
            }
            .drawBehind {
                // A drop with its tip at the end of the text.
                val radius = CornerRadius(10.dp.toPx())
                val left = size.width / 2 - if (isStart) radius.x * 2 else 0f
                val drop = RoundRect(
                    left, 0f, left + radius.x * 2, radius.y * 2,
                    topLeftCornerRadius = if (isStart) radius else CornerRadius.Zero,
                    topRightCornerRadius = if (isStart) CornerRadius.Zero else radius,
                    bottomRightCornerRadius = radius, bottomLeftCornerRadius = radius,
                )
                drawPath(Path().apply { addRoundRect(drop) }, color)
            },
    )
}

private val HandleSize = 48.dp
private const val MAX_PIXELS = 3200
