package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.logging.FixWatchdog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FixWatchdogTest {
    private val s = 1_000_000_000L

    private fun watchdog() = FixWatchdog(startNanos = 0, maxSilenceNanos = 60 * s, cooldownNanos = 120 * s)

    @Test
    fun regularFixesNeverRestart() {
        val dog = watchdog()
        for (t in 1..600L) {
            dog.onFix(t * s)
            assertFalse(dog.shouldRestart(t * s))
        }
    }

    @Test
    fun aRequestThatNeverDeliversIsRestarted() {
        val dog = watchdog()
        assertFalse(dog.shouldRestart(59 * s))
        assertTrue(dog.shouldRestart(60 * s))
    }

    @Test
    fun silenceAfterFixesRestartsOnceThenWaitsForTheCooldown() {
        val dog = watchdog()
        dog.onFix(100 * s)
        assertFalse(dog.shouldRestart(150 * s))
        assertTrue(dog.shouldRestart(160 * s))
        // Still silent: checked every 15 s, it tries again only after the cooldown.
        val restarts = (175..400L step 15).filter { dog.shouldRestart(it * s) }
        assertEquals(listOf(280L, 400L), restarts)
    }

    @Test
    fun aFixAfterARestartEndsTheRetries() {
        val dog = watchdog()
        dog.onFix(10 * s)
        assertTrue(dog.shouldRestart(70 * s))
        dog.onFix(75 * s)
        assertFalse((80..400L step 5).any { t -> dog.onFix(t * s); dog.shouldRestart(t * s) })
    }
}
