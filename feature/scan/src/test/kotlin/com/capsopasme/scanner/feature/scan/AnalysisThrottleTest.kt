package com.capsopasme.scanner.feature.scan

import android.os.PowerManager
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AnalysisThrottleTest {
    private val throttle = AnalysisThrottle()

    /** Feeds frames at 30 per second for ten seconds, and returns how many were analysed. */
    private fun analysedInTenSeconds(costMs: Long): Pair<Int, Long> {
        var count = 0
        var busyUntil = 0L
        for (now in 0L until 10_000L step 33) {
            if (now < busyUntil || !throttle.isDue(now)) continue
            busyUntil = now + costMs
            throttle.onFinished(now, busyUntil)
            count++
        }
        return count to count * costMs
    }

    @Test
    fun `a fast phone analyses at most ten frames a second`() {
        val (count, _) = analysedInTenSeconds(costMs = 20)
        assertThat(count).isAtMost(100)
        assertThat(count).isAtLeast(70)
    }

    @Test
    fun `a slow phone never spends more than 40 percent of its time on detection`() {
        for (cost in listOf(80L, 150L, 400L)) {
            throttle.onFinished(-1000, -1000)
            val (count, busy) = analysedInTenSeconds(cost)
            assertThat(count).isGreaterThan(5)
            assertThat(busy).isAtMost(4_000 + cost)
        }
    }

    @Test
    fun `a warm phone analyses less and a critical one not at all`() {
        throttle.heat = Heat.of(PowerManager.THERMAL_STATUS_MODERATE)
        val warm = analysedInTenSeconds(costMs = 20).first
        throttle.heat = Heat.of(PowerManager.THERMAL_STATUS_SEVERE)
        throttle.onFinished(-1000, -1000)
        val hot = analysedInTenSeconds(costMs = 20).first
        throttle.heat = Heat.of(PowerManager.THERMAL_STATUS_CRITICAL)
        assertThat(warm).isAtMost(46)
        assertThat(hot).isAtMost(21)
        assertThat(analysedInTenSeconds(costMs = 20).first).isEqualTo(0)
    }

    @Test
    fun `detection resumes after the phone has cooled down`() {
        throttle.heat = Heat.Critical
        throttle.onFinished(0, 50)
        assertThat(throttle.isDue(60_000)).isFalse()
        throttle.heat = Heat.Normal
        assertThat(throttle.isDue(60_000)).isTrue()
    }
}
