package com.kiyoshift.wanderlog.analysis

import com.kiyoshift.wanderlog.data.MotionSample

// Motion frames for the transport-mode classifier. No Android imports, so this can run on
// the PC to export training data and later on the phone to classify.

/**
 * One frame: a stretch of motion data summarized as named feature values. The names become
 * column names in frames.csv; every frame of a session must have the same names, in the
 * same order.
 */
data class Frame(val startNanos: Long, val endNanos: Long, val features: Map<String, Double>)

object MotionFrames {
    /** 4 s frames: about 8 steps at a normal walk, frequency bins 0.25 Hz apart. */
    const val FRAME_NANOS = 4_000_000_000L

    /** A new frame every 2 s: 50% overlap. */
    const val HOP_NANOS = 2_000_000_000L

    /** Grid rates: the accelerometer's reaches 50 Hz (engine idle), the gyroscope's 25 Hz. */
    const val ACC_RATE_HZ = 100
    const val GYR_RATE_HZ = 50

    // A band needs raw samples at a bit under twice its top frequency (90% of Nyquist);
    // otherwise it is NaN (not measured), never a misleading 0.
    private const val NYQUIST_MARGIN = 0.9

    /** The smallest vibration counted in the gyro/accel ratio, so a phone at rest does not divide by 0. */
    private const val RATIO_FLOOR = 1e-6

    /** Column names of a frame, in order. */
    val NAMES: List<String> =
        MotionFeatures.names(ACC_RATE_HZ.toDouble()).map { "acc_$it" } +
            MotionFeatures.names(GYR_RATE_HZ.toDouble()).map { "gyr_$it" } +
            "gyr_acc_ratio"

    /**
     * Cuts a session's motion data into frames and computes their features: acc_* from the
     * accelerometer and gyr_* from the gyroscope ([gyro] is empty when the phone has none).
     *
     * A frame with a gap in its accelerometer data is skipped; a gap in the gyroscope only
     * makes its gyr_* values NaN. Labels are joined in Python, so this code also runs live.
     */
    fun frames(accel: List<MotionSample>, gyro: List<MotionSample>): List<Frame> {
        val acc = Resampler.magnitudes(accel, ACC_RATE_HZ)
        val gyr = Resampler.magnitudes(gyro, GYR_RATE_HZ)
        val accSize = (FRAME_NANOS / acc.stepNanos).toInt()
        val hop = (HOP_NANOS / acc.stepNanos).toInt()
        val gyrStep = 1_000_000_000L / GYR_RATE_HZ
        val accCounter = SampleCounter(accel)
        val gyrCounter = SampleCounter(gyro)
        val frames = ArrayList<Frame>()
        // Start on the gyroscope's coarser grid so both sensors' windows cover the same moments.
        var first = 0
        while ((acc.startNanos + first * acc.stepNanos) % gyrStep != 0L) first++
        while (first + accSize <= acc.values.size) {
            val accWindow = acc.values.copyOfRange(first, first + accSize)
            val start = acc.startNanos + first * acc.stepNanos
            first += hop
            if (accWindow.any { it.isNaN() }) continue
            val features = LinkedHashMap<String, Double>()
            val accRawHz = accCounter.count(start, start + FRAME_NANOS) * 1e9 / FRAME_NANOS
            addFeatures(features, "acc_", accWindow, ACC_RATE_HZ, accRawHz)
            val gyrWindow = window(gyr, start, (FRAME_NANOS / gyrStep).toInt())
            val gyrRawHz = gyrCounter.count(start, start + FRAME_NANOS) * 1e9 / FRAME_NANOS
            addFeatures(features, "gyr_", gyrWindow, GYR_RATE_HZ, gyrRawHz)
            features["gyr_acc_ratio"] = ratio(features)
            frames.add(Frame(start, start + FRAME_NANOS, features))
        }
        return frames
    }

    /** Adds [prefix]-named features of [window] (all NaN when null), with unmeasured bands NaN. */
    private fun addFeatures(features: MutableMap<String, Double>, prefix: String, window: DoubleArray?, rateHz: Int, rawHz: Double) {
        val names = MotionFeatures.names(rateHz.toDouble())
        val values = window?.let { MotionFeatures.compute(it, rateHz.toDouble()) }
        names.forEachIndexed { i, name -> features[prefix + name] = values?.get(i) ?: Double.NaN }
        for (band in MotionFeatures.bands(rateHz.toDouble())) {
            if (rawHz < 2 * band.toHz * NYQUIST_MARGIN) features[prefix + band.name] = Double.NaN
        }
    }

    /**
     * The gyro/accel ratio: rotation power over shaking power (0 to 25 Hz). High in a pocket
     * (the phone turns with each step), low in a car. NaN without gyroscope data.
     */
    private fun ratio(features: Map<String, Double>): Double {
        val shake = MotionFeatures.bands(GYR_RATE_HZ.toDouble()).sumOf { features.getValue("acc_${it.name}") }
        val turn = features.getValue("gyr_spec_energy")
        return (turn + RATIO_FLOOR) / (shake + RATIO_FLOOR)
    }

    /** The [size] values of [series] from [start] on, or null if any is missing. */
    private fun window(series: EvenSeries, start: Long, size: Int): DoubleArray? {
        if (series.values.isEmpty()) return null
        val first = (start - series.startNanos) / series.stepNanos
        if (first < 0 || first + size > series.values.size) return null
        val values = series.values.copyOfRange(first.toInt(), first.toInt() + size)
        return if (values.any { it.isNaN() }) null else values
    }

    /** Counts raw samples in time ranges that only move forward, without rescanning from the start. */
    private class SampleCounter(private val samples: List<MotionSample>) {
        private var from = 0
        private var to = 0

        fun count(startNanos: Long, endNanos: Long): Int {
            while (from < samples.size && samples[from].timestampNanos < startNanos) from++
            if (to < from) to = from
            while (to < samples.size && samples[to].timestampNanos < endNanos) to++
            return to - from
        }
    }
}
