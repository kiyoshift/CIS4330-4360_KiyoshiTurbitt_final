package com.kiyoshift.wanderlog.logging

/**
 * Decides when position fixes have stopped coming for too long. No Android imports, so it
 * can be unit tested on the PC. All times are on one clock in nanoseconds (the phone's
 * elapsedRealtimeNanos in the app).
 * On the test phone, fixes once stopped after long stillness with the screen off and did not
 * come back when moving again.
 */
class FixWatchdog(
    startNanos: Long,
    private val maxSilenceNanos: Long,
    private val cooldownNanos: Long,
) {
    // Counting from the start means a request that never delivers a fix is caught too.
    private var lastSign = startNanos
    private var previousRestart: Long? = null

    /** Call when a fix arrives, with the time it arrived (not the time it was made). */
    fun onFix(nowNanos: Long) {
        lastSign = nowNanos
    }

    // Asking again is harmless if there is simply no fix to give, so the limit is short; the
    // cooldown spaces retries, and each retry gets the full silence limit.

    /** Call regularly. True means: ask for location updates again now. */
    fun shouldRestart(nowNanos: Long): Boolean {
        if (nowNanos - lastSign < maxSilenceNanos) return false
        val lastRestart = previousRestart
        if (lastRestart != null && nowNanos - lastRestart < cooldownNanos) return false
        previousRestart = nowNanos
        lastSign = nowNanos
        return true
    }
}
