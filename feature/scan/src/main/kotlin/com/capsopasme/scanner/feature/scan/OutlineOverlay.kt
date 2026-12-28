package com.capsopasme.scanner.feature.scan

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.ui.ScanLight
import com.capsopasme.scanner.core.ui.dimAround
import com.capsopasme.scanner.core.ui.drawPageOutline
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/**
 * Marks the page in the viewfinder.
 *
 * Detection reports about ten times a second; springs carry the corners in between, at the
 * display's own rate. Positions are read only while drawing, so nothing is ever recomposed.
 */
@Composable
internal fun OutlineOverlay(outline: StateFlow<Quad?>, modifier: Modifier = Modifier) {
    val corners = remember { List(Quad.CORNER_COUNT) { Animatable(Offset.Zero, Offset.VectorConverter) } }
    val visibility = remember { Animatable(0f) }
    LaunchedEffect(outline) {
        outline.collectLatest { quad ->
            if (quad == null) {
                visibility.animateTo(0f, tween(FADE_OUT_MS))
            } else {
                // A page that was not shown a moment ago appears in place, rather than flying in.
                if (visibility.value == 0f) corners.forEachIndexed { i, corner -> corner.snapTo(quad[i].toOffset()) }
                val follow = spring<Offset>(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow * 2)
                corners.mapIndexed { i, corner -> launch { corner.animateTo(quad[i].toOffset(), follow) } }
                    .plus(launch { visibility.animateTo(1f, tween(FADE_IN_MS)) })
                    .joinAll()
            }
        }
    }
    Spacer(
        modifier.drawBehind {
            val alpha = visibility.value
            if (alpha == 0f) return@drawBehind
            val points = corners.map { Offset(it.value.x * size.width, it.value.y * size.height) }
            dimAround(points, DIM * alpha)
            drawPageOutline(points, ScanLight, alpha)
        },
    )
}

private fun NormPoint.toOffset() = Offset(x, y)

private const val DIM = .38f
private const val FADE_IN_MS = 160
private const val FADE_OUT_MS = 220
