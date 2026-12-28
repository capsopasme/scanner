package com.capsopasme.scanner.core.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Path.Companion.combine
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Draws an outline as the app always shows a page: a thin line with heavy corners. */
fun DrawScope.drawPageOutline(
    corners: List<Offset>,
    color: Color,
    alpha: Float = 1f,
    line: Dp = 1.5.dp,
    bracket: Dp = 4.dp,
    /** Length of each corner mark, as a share of the side it lies on. */
    reach: Float = .13f,
) {
    val outline = polygon(corners)
    drawPath(outline, color, alpha = alpha * .75f, style = Stroke(line.toPx(), join = StrokeJoin.Round))
    val marks = Path()
    for (i in corners.indices) {
        val corner = corners[i]
        val previous = corners[(i + corners.size - 1) % corners.size]
        val next = corners[(i + 1) % corners.size]
        val start = corner + (previous - corner) * reach
        val end = corner + (next - corner) * reach
        marks.moveTo(start.x, start.y)
        marks.lineTo(corner.x, corner.y)
        marks.lineTo(end.x, end.y)
    }
    drawPath(marks, color, alpha = alpha, style = Stroke(bracket.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Darkens everything outside the outline, so that the page stands out. */
fun DrawScope.dimAround(corners: List<Offset>, amount: Float) {
    if (amount <= 0f) return
    val frame = Path().apply { addRect(Rect(Offset.Zero, size)) }
    drawPath(combine(PathOperation.Difference, frame, polygon(corners)), Color.Black, alpha = amount)
}

private fun polygon(corners: List<Offset>) = Path().apply {
    corners.forEachIndexed { index, corner ->
        if (index == 0) moveTo(corner.x, corner.y) else lineTo(corner.x, corner.y)
    }
    close()
}
