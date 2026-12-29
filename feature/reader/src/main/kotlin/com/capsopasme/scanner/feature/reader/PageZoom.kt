package com.capsopasme.scanner.feature.reader

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.unit.Velocity
import com.capsopasme.scanner.core.model.NormPoint
import kotlin.math.abs
import kotlin.math.ln

/** How a page lies in its frame: fitted into it at first, then as the fingers move it. */
@Stable
internal class PageZoom {
    /** The space there is, and the size of the page when all of it is visible. */
    var frame by mutableStateOf(Size.Zero)
        private set
    var page by mutableStateOf(Size.Zero)
        private set

    var scale by mutableFloatStateOf(1f)
        private set

    /** How far the middle of the page is from the middle of the frame. */
    var offset by mutableStateOf(Offset.Zero)
        private set

    val isZoomed: Boolean get() = scale > 1.01f

    fun layOut(frame: Size, page: Size) {
        this.frame = frame
        this.page = page
        offset = bounded(offset, scale)
    }

    private val middle get() = Offset(frame.width / 2, frame.height / 2)

    /** Keeps the edges of the page out of the frame where the page is larger, and centres it where it is not. */
    private fun bounded(offset: Offset, scale: Float): Offset {
        val x = maxOf(0f, (page.width * scale - frame.width) / 2)
        val y = maxOf(0f, (page.height * scale - frame.height) / 2)
        return Offset(offset.x.coerceIn(-x, x), offset.y.coerceIn(-y, y))
    }

    /** Zooms around [centroid], a place in the frame, and moves by [pan]. Returns false when that changes nothing. */
    fun transform(centroid: Offset, pan: Offset, zoom: Float): Boolean {
        val newScale = (scale * zoom).coerceIn(1f, MAX_SCALE)
        val around = centroid - middle
        val newOffset = bounded((offset - around) * (newScale / scale) + around + pan, newScale)
        if (newScale == scale && newOffset == offset) return false
        scale = newScale
        offset = newOffset
        return true
    }

    /** Whether the page can still be moved to the side that [pan] goes to. */
    fun canMoveSideways(pan: Offset): Boolean = bounded(offset + Offset(pan.x, 0f), scale).x != offset.x

    /** Zooms in on [position], or back out. */
    suspend fun toggle(position: Offset) {
        val fromScale = scale
        val fromOffset = offset
        val toScale = if (isZoomed) 1f else DOUBLE_TAP_SCALE
        val around = position - middle
        val toOffset = bounded((fromOffset - around) * (toScale / fromScale) + around, toScale)
        animate(0f, 1f) { progress, _ ->
            scale = fromScale + (toScale - fromScale) * progress
            offset = fromOffset + (toOffset - fromOffset) * progress
        }
    }

    suspend fun fling(velocity: Velocity, decay: DecayAnimationSpec<Offset>) {
        AnimationState(Offset.VectorConverter, offset, Offset(velocity.x, velocity.y)).animateDecay(decay) {
            val target = bounded(value, scale)
            offset = target
            if (target != value && target.x != value.x && target.y != value.y) cancelAnimation()
        }
    }

    fun toPage(position: Offset): NormPoint {
        val place = (position - middle - offset) / scale
        return NormPoint(place.x / page.width + .5f, place.y / page.height + .5f)
    }

    fun toFrame(point: NormPoint): Offset =
        Offset((point.x - .5f) * page.width, (point.y - .5f) * page.height) * scale + offset + middle

    companion object {
        const val MAX_SCALE = 8f
        const val DOUBLE_TAP_SCALE = 2.5f
    }
}

/**
 * Zooms with two fingers, and moves a zoomed page with one. A finger that moves sideways beyond the edge of the
 * page is left to the pager, which turns to the next one.
 */
internal suspend fun PointerInputScope.detectZoom(zoom: PageZoom, onStart: () -> Unit, onEnd: (Velocity) -> Unit) = awaitEachGesture {
    awaitFirstDown(requireUnconsumed = false)
    onStart()
    val velocity = VelocityTracker()
    var isMoving = false
    var pan = Offset.Zero
    var change = 1f
    while (true) {
        val event = awaitPointerEvent()
        if (event.changes.any { it.isConsumed } || event.changes.none { it.pressed }) break
        val hasTwoFingers = event.changes.count { it.pressed } > 1
        val centroid = event.calculateCentroid(useCurrent = false)
        if (centroid == Offset.Unspecified) continue
        if (!isMoving) {
            pan += event.calculatePan()
            change *= event.calculateZoom()
            val size = event.calculateCentroid(useCurrent = false).let { c -> event.changes.maxOf { (it.position - c).getDistance() } }
            val isFar = pan.getDistance() > viewConfiguration.touchSlop || abs(ln(change)) * size > viewConfiguration.touchSlop
            if (!isFar) continue
            val turnsThePage = !hasTwoFingers && abs(pan.x) > abs(pan.y) && !zoom.canMoveSideways(pan)
            if (!hasTwoFingers && (!zoom.isZoomed || turnsThePage)) return@awaitEachGesture
            isMoving = true
        }
        zoom.transform(centroid, event.calculatePan(), event.calculateZoom())
        if (!hasTwoFingers) event.changes.firstOrNull { it.pressed }?.let(velocity::addPointerInputChange) else velocity.resetTracking()
        event.changes.forEach { if (it.positionChanged()) it.consume() }
    }
    if (isMoving) onEnd(velocity.calculateVelocity())
}
