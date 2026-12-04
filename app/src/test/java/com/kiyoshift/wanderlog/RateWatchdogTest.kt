package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.logging.RateWatchdog
import org.junit.Assert.assertEquals
import org.junit.Test

class RateWatchdogTest {
    private val ms = 1_000_000L

    // Gaps over 40 ms are slow, 3 in a row trigger, then wait 1 s.
    private val watchdog = RateWatchdog(40 * ms, 3, 1_000 * ms)
    private var time = 0L

    /** Feeds [count] samples spaced [gapMs] apart; returns which of them asked for a restart. */
    private fun feed(count: Int, gapMs: Long): List<Int> = (1..count).filter {
        time += gapMs * ms
        watchdog.shouldRestart(time)
    }

    @Test
    fun normalRateNeverRestarts() {
        assertEquals(emptyList<Int>(), feed(500, 20))
    }

    @Test
    fun restartsAfterEnoughSlowGapsInARow() {
        feed(10, 20)

        assertEquals(listOf(3), feed(3, 80))
    }

    @Test
    fun aNormalGapResetsTheCount() {
        feed(10, 20)
        val restarts = feed(2, 80) + feed(1, 20) + feed(2, 80)

        assertEquals(emptyList<Int>(), restarts)
    }

    @Test
    fun waitsForTheCooldownBeforeRestartingAgain() {
        feed(10, 20)
        feed(3, 80)

        // 80 ms samples: the 13th is the first one at least 1 s after the restart.
        assertEquals(listOf(13), feed(14, 80))
    }
}
