package com.capsopasme.scanner.feature.scan

import android.os.PowerManager

/** How much page detection the phone can take on at its current temperature. */
internal enum class Heat(val minimumIntervalMs: Long) {
    Normal(100),
    Warm(220),
    Hot(500),

    /** The system is about to throttle the camera itself. Detection stops; the shutter still works. */
    Critical(Long.MAX_VALUE),
    ;

    companion object {
        fun of(thermalStatus: Int): Heat = when {
            thermalStatus <= PowerManager.THERMAL_STATUS_LIGHT -> Normal
            thermalStatus == PowerManager.THERMAL_STATUS_MODERATE -> Warm
            thermalStatus == PowerManager.THERMAL_STATUS_SEVERE -> Hot
            else -> Critical
        }
    }
}

/**
 * Decides which camera frames are analysed.
 *
 * Detection starts at most ten times a second, and always rests for longer than it worked. A slow
 * phone therefore gets fewer updates, never a busier processor. Frames in between are dropped
 * before any of their pixels are read.
 */
internal class AnalysisThrottle {
    @Volatile
    var heat = Heat.Normal

    private var dueAt = 0L

    fun isDue(nowMs: Long): Boolean = heat != Heat.Critical && nowMs >= dueAt

    fun onFinished(startedMs: Long, finishedMs: Long) {
        val busy = finishedMs - startedMs
        val interval = heat.minimumIntervalMs
        dueAt = if (interval == Long.MAX_VALUE) finishedMs else maxOf(startedMs + interval, finishedMs + busy * REST_RATIO_PERCENT / 100)
    }

    private companion object {
        /** Rest 1.5 times as long as the work took: at most 40% of one thread's time. */
        const val REST_RATIO_PERCENT = 150
    }
}
