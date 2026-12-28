package com.capsopasme.scanner.feature.scan

import com.capsopasme.scanner.core.model.Quad

/**
 * Turns separate detections into one steady outline.
 *
 * Detection now and then misses a frame or grabs something else for a moment. The tracker shows an
 * outline only after two detections agree, holds it through short gaps, and smooths small jitter
 * while following real movement without delay.
 */
internal class OutlineTracker {
    private var current: Quad? = null
    private var candidate: Quad? = null
    private var misses = 0

    fun update(detected: Quad?): Quad? {
        val shown = current
        if (detected == null) {
            candidate = null
            miss()
        } else if (shown != null && shown.maxCornerDistance(detected) <= SAME_PAGE) {
            val distance = shown.maxCornerDistance(detected)
            current = shown.lerp(detected, (distance / FOLLOW_DISTANCE).coerceIn(MIN_FOLLOW, 1f))
            candidate = null
            misses = 0
        } else if (candidate?.let { it.maxCornerDistance(detected) <= SAME_PAGE } == true) {
            current = detected
            candidate = null
            misses = 0
        } else {
            candidate = detected
            miss()
        }
        return current
    }

    fun reset() {
        current = null
        candidate = null
        misses = 0
    }

    private fun miss() {
        misses++
        if (misses >= MAX_MISSES) current = null
    }

    private companion object {
        /** Corners within this share of the frame belong to the same page, seen a moment later. */
        const val SAME_PAGE = 0.07f

        /** Movement at which the outline follows without any smoothing. */
        const val FOLLOW_DISTANCE = 0.02f
        const val MIN_FOLLOW = 0.3f

        /** More than the four frames the detector may need to try the image in every direction. */
        const val MAX_MISSES = 5
    }
}
