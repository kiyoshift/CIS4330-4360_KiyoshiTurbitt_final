package com.kiyoshift.wanderlog.logging

/**
 * Decides when a sensor is stuck reporting too slowly. No Android imports, so it can be
 * unit tested on the PC.
 *
 * Needed because on the TCL K33 the gyroscope drops from 50 Hz to 12.5 Hz after another
 * app uses a motion sensor and lets go of it.
 */
class RateWatchdog(
    private val maxGapNanos: Long,
    private val slowGapsBeforeRestart: Int,
    private val cooldownNanos: Long,
) {
    private var previousSample: Long? = null
    private var previousRestart: Long? = null
    private var slowGapsInARow = 0

    // On the test phone the gyroscope can stick at 12.5 Hz after another app uses motion
    // sensors; registering again restores 50 Hz. The cooldown stops nonstop retries.

    /** Call with every sample's timestamp. True means: register the sensor again now. */
    fun shouldRestart(timestampNanos: Long): Boolean {
        val previous = previousSample ?: timestampNanos
        previousSample = timestampNanos

        // One normal gap shows the sensor is fine, so the count starts over.
        slowGapsInARow = if (timestampNanos - previous > maxGapNanos) slowGapsInARow + 1 else 0
        if (slowGapsInARow < slowGapsBeforeRestart) return false

        // Still slow soon after a restart: wait before trying again.
        val lastRestart = previousRestart
        if (lastRestart != null && timestampNanos - lastRestart < cooldownNanos) return false

        previousRestart = timestampNanos
        slowGapsInARow = 0
        return true
    }
}
