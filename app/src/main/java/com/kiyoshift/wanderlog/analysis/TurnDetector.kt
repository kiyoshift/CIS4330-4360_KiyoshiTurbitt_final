package com.kiyoshift.wanderlog.analysis

import com.kiyoshift.wanderlog.data.MotionSample
import kotlin.math.abs
import kotlin.math.sqrt

/** Which rotation counts toward a turn. */
enum class TurnSignal {
    /** Rotation around the vertical (gravity) axis only, signed: left and right cancel. */
    YAW,

    /** Any rotation, of any axis, unsigned: the gyroscope's magnitude. */
    MAGNITUDE,
}

/**
 * Notices turns from the gyroscope, for taking a GPS fix at each corner. Fed sample by sample
 * (live, or replaying a recording), in time order. No Android imports.
 *
 * The phone can sit any way up, so the gyroscope's rotation is projected onto gravity (the
 * accelerometer averaged over about a second): the yaw rate, rotation around the vertical, as
 * when a car turns. Yaw is summed with its sign over [windowNanos], so a wobble cancels and a
 * real turn adds up. [TurnSignal.MAGNITUDE] instead sums all rotation, unsigned.
 *
 * [thresholdDeg] within [windowNanos] decides what counts as a turn; the replay picked it.
 */
class TurnDetector(
    private val signal: TurnSignal = TurnSignal.YAW,
    private val thresholdDeg: Double = DEFAULT_THRESHOLD_DEG,
    private val windowNanos: Long = DEFAULT_WINDOW_NANOS,
) {
    // Gravity estimate: the accelerometer, smoothed over about GRAVITY_SECONDS.
    private var gx = 0.0
    private var gy = 0.0
    private var gz = 0.0
    private var lastAccelNanos: Long? = null

    private var lastGyroNanos: Long? = null
    /** Recent rotation steps in degrees, oldest first, with their times. */
    private val steps = ArrayDeque<Pair<Long, Double>>()
    private var sum = 0.0

    fun addAccel(s: MotionSample) {
        val dt = seconds(s.timestampNanos - (lastAccelNanos ?: s.timestampNanos))
        lastAccelNanos = s.timestampNanos
        if (gx == 0.0 && gy == 0.0 && gz == 0.0) {
            gx = s.x.toDouble(); gy = s.y.toDouble(); gz = s.z.toDouble()
            return
        }
        val share = dt / (GRAVITY_SECONDS + dt)
        gx += share * (s.x - gx); gy += share * (s.y - gy); gz += share * (s.z - gz)
    }

    fun addGyro(s: MotionSample) {
        val previous = lastGyroNanos
        lastGyroNanos = s.timestampNanos
        if (previous == null) return
        val dt = seconds(s.timestampNanos - previous)
        val rate = when (signal) {
            TurnSignal.YAW -> {
                val g = sqrt(gx * gx + gy * gy + gz * gz)
                if (g == 0.0) return // no gravity estimate yet
                (s.x * gx + s.y * gy + s.z * gz) / g
            }
            TurnSignal.MAGNITUDE -> sqrt((s.x * s.x + s.y * s.y + s.z * s.z).toDouble())
        }
        val step = Math.toDegrees(rate * dt)
        steps.addLast(s.timestampNanos to step)
        sum += step
        while (steps.isNotEmpty() && s.timestampNanos - steps.first().first >= windowNanos) {
            sum -= steps.removeFirst().second
        }
    }

    /** Degrees turned within the last window (signed for yaw). */
    val recentDeg: Double get() = sum

    /** Whether the latest window holds a turn. */
    val turning: Boolean get() = abs(sum) >= thresholdDeg

    /** Seconds between two samples, capped so a hole in the data does not count as turning. */
    private fun seconds(nanos: Long): Double = minOf(nanos, MAX_STEP_NANOS) / 1e9

    companion object {
        const val DEFAULT_THRESHOLD_DEG = 30.0
        const val DEFAULT_WINDOW_NANOS = 3_000_000_000L
        private const val GRAVITY_SECONDS = 1.0
        private const val MAX_STEP_NANOS = 100_000_000L
    }
}
