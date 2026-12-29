package com.capsopasme.scanner.core.model

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max

/** A point in an upright image. Both axes run from 0 to 1, so it survives any change of resolution. */
data class NormPoint(val x: Float, val y: Float) {
    fun lerp(to: NormPoint, fraction: Float) =
        NormPoint(x + (to.x - x) * fraction, y + (to.y - y) * fraction)

    fun distanceTo(other: NormPoint): Float = hypot(x - other.x, y - other.y)
}

/** The outline of a page in an upright image, clockwise from the top-left corner. */
data class Quad(
    val topLeft: NormPoint,
    val topRight: NormPoint,
    val bottomRight: NormPoint,
    val bottomLeft: NormPoint,
) {
    val corners: List<NormPoint> get() = listOf(topLeft, topRight, bottomRight, bottomLeft)

    operator fun get(index: Int): NormPoint = when (index) {
        0 -> topLeft
        1 -> topRight
        2 -> bottomRight
        3 -> bottomLeft
        else -> throw IndexOutOfBoundsException("Corner $index")
    }

    /** Share of the image the page covers, from 0 to 1. */
    val area: Float
        get() {
            var doubled = 0f
            for (i in 0 until CORNER_COUNT) {
                val a = this[i]
                val b = this[(i + 1) % CORNER_COUNT]
                doubled += a.x * b.y - b.x * a.y
            }
            return abs(doubled) / 2f
        }

    /** The largest distance any one corner would have to move to reach [other]. */
    fun maxCornerDistance(other: Quad): Float {
        var largest = 0f
        for (i in 0 until CORNER_COUNT) largest = max(largest, this[i].distanceTo(other[i]))
        return largest
    }

    fun lerp(to: Quad, fraction: Float): Quad = Quad(
        topLeft.lerp(to.topLeft, fraction),
        topRight.lerp(to.topRight, fraction),
        bottomRight.lerp(to.bottomRight, fraction),
        bottomLeft.lerp(to.bottomLeft, fraction),
    )

    /** This outline with one corner moved, and everything kept inside the image. */
    fun withCorner(index: Int, point: NormPoint): Quad {
        val moved = corners.toMutableList()
        moved[index] = NormPoint(point.x.coerceIn(0f, 1f), point.y.coerceIn(0f, 1f))
        return Quad(moved[0], moved[1], moved[2], moved[3])
    }

    /**
     * Whether a page can be cropped with this outline: its corners run clockwise without a dent, and
     * neither a corner nor a side is so small that nothing would be left of the page.
     */
    val isCroppable: Boolean
        get() {
            for (i in 0 until CORNER_COUNT) {
                val a = this[i]
                val b = this[(i + 1) % CORNER_COUNT]
                val c = this[(i + 2) % CORNER_COUNT]
                val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
                if (a.distanceTo(b) < MIN_SIDE) return false
                if (cross < MIN_CORNER_SINE * a.distanceTo(b) * b.distanceTo(c)) return false
            }
            return true
        }

    /** Compact text form, used to store the outline with its page. */
    fun encode(): String = corners.joinToString(";") { "${it.x},${it.y}" }

    companion object {
        const val CORNER_COUNT = 4
        private const val MIN_SIDE = 0.02f

        /** Sine of about 8 degrees. */
        private const val MIN_CORNER_SINE = 0.14f

        /** The whole image, used when no page outline was found. */
        val Full = Quad(NormPoint(0f, 0f), NormPoint(1f, 0f), NormPoint(1f, 1f), NormPoint(0f, 1f))

        fun decode(text: String): Quad {
            val points = text.split(';').map { pair ->
                val (x, y) = pair.split(',').map(String::toFloat)
                NormPoint(x, y)
            }
            require(points.size == CORNER_COUNT) { "Expected 4 corners but found ${points.size}" }
            return Quad(points[0], points[1], points[2], points[3])
        }

        /** Sorts four corners clockwise, starting with the one nearest the top-left of the image. */
        fun ofUnordered(points: List<NormPoint>): Quad {
            require(points.size == CORNER_COUNT) { "Expected 4 corners but found ${points.size}" }
            val centerX = points.sumOf { it.x.toDouble() } / CORNER_COUNT
            val centerY = points.sumOf { it.y.toDouble() } / CORNER_COUNT
            val clockwise = points.sortedBy { atan2(it.y - centerY, it.x - centerX) }
            val first = clockwise.indices.minBy { clockwise[it].x + clockwise[it].y }
            return Quad(
                clockwise[first],
                clockwise[(first + 1) % CORNER_COUNT],
                clockwise[(first + 2) % CORNER_COUNT],
                clockwise[(first + 3) % CORNER_COUNT],
            )
        }
    }
}
