package com.capsopasme.scanner.core.ui

import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.capsopasme.scanner.core.model.Quad

/** What a highlighter leaves on paper. It is the same in the dark, because pages are. */
val Highlighter = Color(0xFFFFE14D)

/** Selected text on a page. */
val SelectedText = Color(0xFFA6E9D8)

/** Goes over places on a page, which fills the canvas, with a marker. What is printed there stays readable. */
fun DrawScope.drawMarks(places: List<Quad>, color: Color) {
    val marks = Path()
    for (place in places) {
        place.corners.forEachIndexed { i, corner ->
            if (i == 0) marks.moveTo(corner.x * size.width, corner.y * size.height) else marks.lineTo(corner.x * size.width, corner.y * size.height)
        }
        marks.close()
    }
    drawPath(marks, color, blendMode = BlendMode.Multiply)
}
