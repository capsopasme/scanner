package com.capsopasme.scanner.feature.scan

import com.capsopasme.scanner.core.model.Quad

/**
 * Decides when to take a photo without being asked.
 *
 * The page has to lie still in the viewfinder for a moment. After a photo, nothing happens until the
 * camera has seen something else, so the same page is never taken twice.
 *
 * The limits were measured by moving 180 real photos the way a hand moves a phone; see
 * docs/detection.md. They are the place to tune how eager it feels.
 */
internal class AutoShutter {
    data class State(
        /** From 0 to 1, how much of the required stillness has passed. The photo is due at 1. */
        val progress: Float = 0f,
        /** A photo of this page has been taken, and the next page is awaited. */
        val isWaitingForNextPage: Boolean = false,
    )

    private var reference: Quad? = null
    private var stillSince = 0L
    private var misses = 0
    private var taken: SceneSample? = null
    private var latest: SceneSample? = null

    /** Takes in one look at the scene: the outline found in it, if any, and when it was. */
    @Synchronized
    fun update(detected: Quad?, scene: SceneSample, nowMs: Long): State {
        latest = scene
        taken?.let {
            if (scene.difference(it) < NEW_SCENE) return State(isWaitingForNextPage = true)
            taken = null
        }
        if (detected == null || !isWellPlaced(detected)) {
            // Detection blinks now and then. Once is forgiven, twice in a row starts over.
            misses++
            if (misses > MAX_MISSES) reference = null
        } else {
            misses = 0
            val still = reference?.let { it.maxCornerDistance(detected) <= MAX_MOVEMENT } == true
            if (!still) {
                reference = detected
                stillSince = nowMs
            }
        }
        if (reference == null) return State()
        return State(progress = ((nowMs - stillSince).toFloat() / HOLD_MS).coerceIn(0f, 1f))
    }

    /** A photo was taken, automatically or by hand. */
    @Synchronized
    fun onPhotoTaken(): State {
        taken = latest
        reference = null
        misses = 0
        return State(isWaitingForNextPage = taken != null)
    }

    @Synchronized
    fun reset() {
        reference = null
        taken = null
        latest = null
        misses = 0
    }

    /** Large enough to be the page that is meant, and not cut off by the edge of the picture. */
    private fun isWellPlaced(quad: Quad): Boolean =
        quad.area >= MIN_AREA && quad.corners.all { it.x in INSIDE && it.y in INSIDE }

    companion object {
        /** Long enough to be on purpose, short enough not to be a wait. */
        const val HOLD_MS = 800L

        /** How far a corner may drift, as a share of the picture. More lets in twice as many wrong outlines. */
        const val MAX_MOVEMENT = 0.018f

        /** Hand sway over one page stays below 7. Moving to another page is 11 at the very least. */
        const val NEW_SCENE = 12f

        private const val MAX_MISSES = 1
        private const val MIN_AREA = 0.12f
        private val INSIDE = 0.004f..0.996f
    }
}
