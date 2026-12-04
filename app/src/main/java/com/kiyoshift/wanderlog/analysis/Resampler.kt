package com.kiyoshift.wanderlog.analysis

import com.kiyoshift.wanderlog.data.MotionSample
import kotlin.math.sqrt

/**
 * Values on an even time grid: value i belongs to time startNanos + i * stepNanos. NaN marks
 * a moment inside a gap in the data, where nothing is known.
 */
class EvenSeries(val startNanos: Long, val stepNanos: Long, val values: DoubleArray)

/**
 * Puts motion samples onto an even time grid, as magnitudes (the length of the x, y, z
 * vector, so the phone's orientation does not matter). No Android imports, so it can be unit
 * tested on the PC.
 */
object Resampler {
    /** A hole in the samples longer than this is a gap, not something to fill in. */
    const val MAX_GAP_NANOS = 200_000_000L

    // Samples arrive unevenly (up to 200 Hz, and the gyroscope can stall), so x, y and z are
    // linearly interpolated onto a fixed grid and the magnitude taken after. The grid sits on
    // whole multiples of its step, so gyroscope and accelerometer grids line up. Across a hole
    // longer than MAX_GAP_NANOS the grid holds NaN, so no smooth fake stillness is invented.

    /** The magnitudes of [samples] (sorted by time) on a [rateHz] grid; empty if none. */
    fun magnitudes(samples: List<MotionSample>, rateHz: Int): EvenSeries {
        val step = 1_000_000_000L / rateHz
        if (samples.isEmpty()) return EvenSeries(0, step, DoubleArray(0))
        val first = samples.first().timestampNanos
        val last = samples.last().timestampNanos
        val start = Math.floorDiv(first + step - 1, step) * step
        val count = if (last < start) 0 else ((last - start) / step + 1).toInt()
        val values = DoubleArray(count)
        var after = 0 // index of the first sample at or after the grid moment
        for (i in 0 until count) {
            val time = start + i * step
            while (samples[after].timestampNanos < time) after++
            val b = samples[after]
            if (b.timestampNanos == time) {
                values[i] = length(b.x.toDouble(), b.y.toDouble(), b.z.toDouble())
                continue
            }
            val a = samples[after - 1] // exists: the grid starts at or after the first sample
            val span = b.timestampNanos - a.timestampNanos
            if (span > MAX_GAP_NANOS) {
                values[i] = Double.NaN
                continue
            }
            val along = (time - a.timestampNanos).toDouble() / span
            values[i] = length(
                a.x + (b.x - a.x) * along,
                a.y + (b.y - a.y) * along,
                a.z + (b.z - a.z) * along,
            )
        }
        return EvenSeries(start, step, values)
    }

    private fun length(x: Double, y: Double, z: Double): Double = sqrt(x * x + y * y + z * z)
}
