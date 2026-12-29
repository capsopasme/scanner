package com.capsopasme.scanner.feature.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.ui.ScanLight
import com.capsopasme.scanner.core.ui.dimAround
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The photo with its outline, whose corners and sides can be dragged.
 *
 * A handle moves by as much as the finger does, instead of jumping under it. The finger can therefore
 * rest beside a corner, and the loupe shows the exact spot.
 */
@Composable
internal fun CropArea(photo: Painter, outline: Quad, onOutline: (Quad) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val available = with(density) { Size((maxWidth - MARGIN * 2).toPx(), (maxHeight - MARGIN * 2).toPx()) }
        val scale = min(available.width / photo.intrinsicSize.width, available.height / photo.intrinsicSize.height)
        val shown = photo.intrinsicSize * scale
        val handles = remember(shown) { OutlineHandles(shown) }
        var active by remember { mutableStateOf<Handle?>(null) }
        val margin = with(density) { MARGIN.toPx() }

        Box(
            Modifier
                .size(with(density) { shown.width.toDp() } + MARGIN * 2, with(density) { shown.height.toDp() } + MARGIN * 2)
                // Corners near the screen's edge would otherwise trigger the system's back gesture.
                .systemGestureExclusion()
                .testTag("crop")
                .dragHandles(handles, outline, Offset(margin, margin), onOutline, onActive = { active = it }),
        ) {
            Canvas(Modifier.fillMaxSize()) {
                translate(margin, margin) {
                    with(photo) { draw(shown) }
                    // Inset by hand, since the size of this canvas includes the margin.
                    drawOutline(outline, shown, active)
                }
            }
            CornerSemantics(outline, shown, margin, onOutline)
        }
        active?.let { handle ->
            val position = handles.position(outline, handle)
            Loupe(
                photo, outline, shown, position,
                // Always on the other half, so the hand never covers it.
                Modifier.align(if (position.x < shown.width / 2) Alignment.TopEnd else Alignment.TopStart).padding(8.dp),
            )
        }
    }
}

@Composable
private fun Modifier.dragHandles(
    handles: OutlineHandles,
    outline: Quad,
    origin: Offset,
    onOutline: (Quad) -> Unit,
    onActive: (Handle?) -> Unit,
): Modifier {
    val currentOutline by rememberUpdatedState(outline)
    val currentOnOutline by rememberUpdatedState(onOutline)
    val currentOnActive by rememberUpdatedState(onActive)
    val haptics = LocalHapticFeedback.current
    return pointerInput(handles, origin) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val handle = handles.at(currentOutline, down.position - origin, TOUCH_REACH.toPx()) ?: return@awaitEachGesture
            down.consume()
            haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
            currentOnActive(handle)
            // Built up here rather than from the shown outline, so that a finger that goes too far and
            // comes back finds the corner where it left it.
            val start = currentOutline
            var moved = Offset.Zero
            try {
                drag(down.id) { change ->
                    moved += change.positionChange()
                    change.consume()
                    currentOnOutline(handles.move(start, handle, moved))
                }
            } finally {
                currentOnActive(null)
            }
        }
    }
}

private fun DrawScope.drawOutline(outline: Quad, shown: Size, active: Handle?) {
    val corners = outline.corners.map { Offset(it.x * shown.width, it.y * shown.height) }
    drawContext.canvas.save()
    drawContext.canvas.clipRect(0f, 0f, shown.width, shown.height)
    val whole = size
    drawContext.size = shown
    dimAround(corners, DIM)
    drawContext.size = whole
    drawContext.canvas.restore()
    for (i in corners.indices) {
        val from = corners[i]
        val to = corners[(i + 1) % corners.size]
        drawLine(ScanLight, from, to, 1.5.dp.toPx())
        // A short bar in the middle of each side shows that it can be dragged too.
        val half = (to - from) / (to - from).getDistance().coerceAtLeast(1f) * 13.dp.toPx()
        val middle = (from + to) / 2f
        val isActive = active == Handle.Side(i)
        drawLine(Color.Black.copy(alpha = .35f), middle - half, middle + half, 8.dp.toPx(), StrokeCap.Round)
        drawLine(ScanLight, middle - half, middle + half, (if (isActive) 7 else 5).dp.toPx(), StrokeCap.Round)
    }
    for (i in corners.indices) {
        // Rings, not dots: the corner of the paper stays visible inside.
        val radius = (if (active == Handle.Corner(i)) 7 else 11).dp.toPx()
        drawCircle(Color.Black.copy(alpha = .35f), radius, corners[i], style = Stroke(5.dp.toPx()))
        drawCircle(ScanLight, radius, corners[i], style = Stroke(3.dp.toPx()))
    }
}

/** The photo around [focus], enlarged, with a cross at the exact spot. */
@Composable
private fun Loupe(photo: Painter, outline: Quad, shown: Size, focus: Offset, modifier: Modifier) {
    Canvas(modifier.size(LOUPE).clip(CircleShape).border(2.dp, Color.White, CircleShape).testTag("loupe")) {
        drawRect(Color(0xFF111413))
        val enlarged = shown * ZOOM
        translate(center.x - focus.x * ZOOM, center.y - focus.y * ZOOM) {
            with(photo) { draw(enlarged) }
            val corners = outline.corners.map { Offset(it.x * enlarged.width, it.y * enlarged.height) }
            for (i in corners.indices) drawLine(ScanLight, corners[i], corners[(i + 1) % corners.size], 1.5.dp.toPx())
        }
        val arm = 9.dp.toPx()
        for ((dx, dy) in listOf(arm to 0f, 0f to arm)) {
            drawLine(Color.Black.copy(alpha = .5f), center - Offset(dx, dy), center + Offset(dx, dy), 3.dp.toPx())
            drawLine(Color.White, center - Offset(dx, dy), center + Offset(dx, dy), 1.dp.toPx())
        }
    }
}

/** Lets screen readers find each corner and move it in small steps. */
@Composable
private fun CornerSemantics(outline: Quad, shown: Size, margin: Float, onOutline: (Quad) -> Unit) {
    val names = listOf(R.string.crop_top_left, R.string.crop_top_right, R.string.crop_bottom_right, R.string.crop_bottom_left)
    val steps = listOf(
        stringResource(R.string.crop_move_left) to NormPoint(-STEP, 0f),
        stringResource(R.string.crop_move_right) to NormPoint(STEP, 0f),
        stringResource(R.string.crop_move_up) to NormPoint(0f, -STEP),
        stringResource(R.string.crop_move_down) to NormPoint(0f, STEP),
    )
    names.forEachIndexed { index, name ->
        val corner = outline[index]
        val label = stringResource(name)
        Box(
            Modifier
                .offset {
                    val half = CORNER_TARGET.toPx() / 2
                    IntOffset(
                        (margin + corner.x * shown.width - half).roundToInt(),
                        (margin + corner.y * shown.height - half).roundToInt(),
                    )
                }
                .size(CORNER_TARGET)
                .semantics {
                    contentDescription = label
                    customActions = steps.map { (action, step) ->
                        CustomAccessibilityAction(action) {
                            onOutline(outline.withCorner(index, NormPoint(corner.x + step.x, corner.y + step.y)))
                            true
                        }
                    }
                },
        )
    }
}

/** Room around the photo, so that handles at its very edge can be seen and grabbed. */
private val MARGIN = 20.dp
private val LOUPE = 136.dp
private const val ZOOM = 3f
private val TOUCH_REACH = 60.dp
private val CORNER_TARGET = 48.dp
private const val DIM = .5f
private const val STEP = .005f
