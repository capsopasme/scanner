package com.capsopasme.scanner.core.vision

/**
 * Fills every dark area that is enclosed by brighter ones, the way rain fills a valley, up to the lowest
 * point of its rim. Dark areas that reach the border run dry and stay as they are.
 *
 * On a page, shadows come in from outside, while pictures and boxes have paper all around them.
 * That is what tells them apart here.
 */
internal fun fillBasins(levels: ByteArray, width: Int, height: Int): ByteArray {
    require(levels.size == width * height)
    val filled = levels.copyOf()
    val seen = BooleanArray(levels.size)
    // Water rises from the border inwards, always over the lowest edge first (Barnes et al., 2014).
    // One stack for each level, linked through "below".
    val top = IntArray(256) { -1 }
    val below = IntArray(levels.size)

    fun push(index: Int, level: Int) {
        seen[index] = true
        below[index] = top[level]
        top[level] = index
    }

    fun start(index: Int) {
        if (!seen[index]) push(index, levels[index].toInt() and 0xFF)
    }
    for (x in 0 until width) {
        start(x)
        start((height - 1) * width + x)
    }
    for (y in 0 until height) {
        start(y * width)
        start(y * width + width - 1)
    }
    for (level in 0..255) {
        while (top[level] >= 0) {
            val index = top[level]
            top[level] = below[index]

            fun visit(neighbour: Int) {
                if (seen[neighbour]) return
                val own = levels[neighbour].toInt() and 0xFF
                if (own < level) filled[neighbour] = level.toByte()
                push(neighbour, maxOf(own, level))
            }
            val x = index % width
            if (x > 0) visit(index - 1)
            if (x < width - 1) visit(index + 1)
            if (index >= width) visit(index - width)
            if (index < levels.size - width) visit(index + width)
        }
    }
    return filled
}
