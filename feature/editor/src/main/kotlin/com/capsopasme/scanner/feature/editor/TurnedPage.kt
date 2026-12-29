package com.capsopasme.scanner.feature.editor

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shows a page turned and straightened the way it will be saved, as large as fits. Drawing it like this
 * follows a finger on the slider, which making a new picture for each step could not.
 */
@Composable
internal fun TurnedPage(
    image: ImageBitmap,
    paper: Color,
    quarterTurns: Int,
    tilt: Float,
    showGrid: Boolean,
    modifier: Modifier = Modifier,
) {
    val degrees by animateFloatAsState(
        unwound(quarterTurns) * 90f, tween(TURN_MS, easing = FastOutSlowInEasing), label = "turn",
    )
    Canvas(modifier) {
        val angle = Math.toRadians(degrees.toDouble())
        val wide = abs(cos(angle)).toFloat()
        val high = abs(sin(angle)).toFloat()
        val scale = min(
            size.width / (image.width * wide + image.height * high),
            size.height / (image.width * high + image.height * wide),
        )
        val page = Rect(
            Offset(center.x - image.width * scale / 2, center.y - image.height * scale / 2),
            Size(image.width * scale, image.height * scale),
        )
        rotate(degrees) {
            clipRect(page.left, page.top, page.right, page.bottom) {
                drawRect(paper, page.topLeft, page.size)
                rotate(tilt) {
                    drawImage(
                        image,
                        dstOffset = IntOffset(page.left.roundToInt(), page.top.roundToInt()),
                        dstSize = IntSize(page.width.roundToInt(), page.height.roundToInt()),
                        filterQuality = FilterQuality.Medium,
                    )
                }
                if (showGrid) grid(page)
            }
        }
    }
}

/** Level lines to hold the text against. */
private fun DrawScope.grid(page: Rect) {
    val step = page.minDimension / GRID_CELLS
    val color = Color(0xFF0B6B58).copy(alpha = .45f)
    var x = page.center.x % step
    while (x < page.right) {
        if (x > page.left) drawLine(color, Offset(x, page.top), Offset(x, page.bottom), 1.dp.toPx() / 2)
        x += step
    }
    var y = page.center.y % step
    while (y < page.bottom) {
        if (y > page.top) drawLine(color, Offset(page.left, y), Offset(page.right, y), 1.dp.toPx() / 2)
        y += step
    }
}

/** Quarter turns that keep counting past a full circle, so that every step turns the way it was asked to. */
@Composable
private fun unwound(quarterTurns: Int): Int {
    val total = remember { intArrayOf(quarterTurns) }
    total[0] += Math.floorMod(quarterTurns - total[0] + 1, 4) - 1
    return total[0]
}

private const val TURN_MS = 260
private const val GRID_CELLS = 8
