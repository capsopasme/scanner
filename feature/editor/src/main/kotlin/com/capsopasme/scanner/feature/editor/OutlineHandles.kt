package com.capsopasme.scanner.feature.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Quad

/** A part of the outline that can be dragged. */
internal sealed interface Handle {
    data class Corner(val index: Int) : Handle

    /** The side from corner [index] to the next one. */
    data class Side(val index: Int) : Handle
}

/** Finds and moves handles. Positions are pixels within the photo as it is shown, whose size is [size]. */
internal class OutlineHandles(private val size: Size) {
    fun position(quad: Quad, handle: Handle): Offset = when (handle) {
        is Handle.Corner -> quad[handle.index].toOffset()
        is Handle.Side -> (quad[handle.index].toOffset() + quad[next(handle.index)].toOffset()) / 2f
    }

    /**
     * The handle a finger at [touch] means: the nearest within [reach]. Corners win when a side's handle
     * is about as close, since they are what needs adjusting most.
     */
    fun at(quad: Quad, touch: Offset, reach: Float): Handle? {
        val corners = List(Quad.CORNER_COUNT) { Handle.Corner(it) }.map { it to distance(quad, it, touch) }
        val sides = List(Quad.CORNER_COUNT) { Handle.Side(it) }.map { it to distance(quad, it, touch) * SIDE_PENALTY }
        return (corners + sides).filter { it.second <= reach }.minByOrNull { it.second }?.first
    }

    fun move(quad: Quad, handle: Handle, by: Offset): Quad = when (handle) {
        is Handle.Corner -> quad.moved(handle.index, by)

        is Handle.Side -> {
            // Only the part of the movement across the side counts. Along it, nothing would change.
            val from = quad[handle.index].toOffset()
            val to = quad[next(handle.index)].toOffset()
            val length = (to - from).getDistance()
            val across = if (length > 0f) Offset(from.y - to.y, to.x - from.x) / length else Offset.Zero
            val shift = across * (across.x * by.x + across.y * by.y)
            quad.moved(handle.index, shift).moved(next(handle.index), shift)
        }
    }

    private fun Quad.moved(index: Int, by: Offset): Quad {
        val corner = this[index]
        return withCorner(index, NormPoint(corner.x + by.x / size.width, corner.y + by.y / size.height))
    }

    private fun distance(quad: Quad, handle: Handle, touch: Offset) = (position(quad, handle) - touch).getDistance()

    private fun NormPoint.toOffset() = Offset(x * size.width, y * size.height)

    private fun next(index: Int) = (index + 1) % Quad.CORNER_COUNT

    private companion object {
        const val SIDE_PENALTY = 1.35f
    }
}
