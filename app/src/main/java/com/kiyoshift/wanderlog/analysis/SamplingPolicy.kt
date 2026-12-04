package com.kiyoshift.wanderlog.analysis

import com.kiyoshift.wanderlog.logging.Label

/** The gaps between GPS fixes that [SamplingPolicy] works with. */
data class SamplingSettings(
    val stillGapNanos: Long = 60 * SECOND,
    val walkingGapNanos: Long = 10 * SECOND,
    /** Driving: never two fixes closer than this, even when turning (GPS needs a moment). */
    val drivingMinGapNanos: Long = 2 * SECOND,
    /** Driving: never longer than this without a fix, turns or not (catches missed turns). */
    val drivingMaxGapNanos: Long = 20 * SECOND,
    /** Whether a turn triggers a fix while driving. */
    val useTurns: Boolean = true,
    /** Whether a change of mode takes a fix right away. */
    val useModeChanges: Boolean = true,
    val name: String = "adaptive",
) {
    companion object {
        const val SECOND = 1_000_000_000L

        /** A fix every [gapNanos], whatever the mode: the baseline to compare against. */
        fun fixed(gapNanos: Long) = SamplingSettings(
            gapNanos, gapNanos, gapNanos, gapNanos, useTurns = false, useModeChanges = false,
            name = "every ${gapNanos / SECOND} s",
        )
    }
}

/**
 * Decides, moment by moment, whether to take a GPS fix now, from the current transport mode
 * and whether the phone is turning. Used live by the logger and in the replay evaluation, so
 * both follow exactly the same rule. No Android imports.
 *
 * The gaps trade battery saved against path lost:
 * - Still: one fix a minute. Enough to keep a stay's position; the stay rule needs a few.
 * - Walking: every 10 s, about 14 m at walking pace; walking paths turn often and slowly.
 * - Driving: a fix at each turn, so straight roads cost one fix at each end, plus one at least
 *   every 20 s for turns the gyroscope missed.
 * - A change of mode takes a fix right away (after the driving minimum gap), so leaving a
 *   stay is not missed for a minute.
 * - Until the classifier has its first answer (the mode is null), the walking gap applies.
 */
class SamplingPolicy(private val settings: SamplingSettings = SamplingSettings()) {
    private var lastFixNanos: Long? = null
    private var modeAtLastFix: Label? = null

    /** Whether to take a fix at [nowNanos]; if so, counts it as taken. */
    fun shouldTakeFix(nowNanos: Long, mode: Label?, turning: Boolean): Boolean {
        val last = lastFixNanos
        val take = if (last == null) {
            true
        } else {
            val since = nowNanos - last
            val modeChanged = settings.useModeChanges && mode != modeAtLastFix && since >= settings.drivingMinGapNanos
            modeChanged || when (mode) {
                Label.STILL -> since >= settings.stillGapNanos
                Label.WALKING, null -> since >= settings.walkingGapNanos
                Label.DRIVING -> since >= settings.drivingMaxGapNanos ||
                    (settings.useTurns && turning && since >= settings.drivingMinGapNanos)
            }
        }
        if (take) {
            lastFixNanos = nowNanos
            modeAtLastFix = mode
        }
        return take
    }
}
