package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.MotionFeatures
import com.kiyoshift.wanderlog.analysis.MotionFrames
import com.kiyoshift.wanderlog.analysis.Resampler
import com.kiyoshift.wanderlog.data.MotionSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class MotionFeaturesTest {
    private val rate = 50.0
    private val ms = 1_000_000L

    private fun features(window: DoubleArray, rateHz: Double = rate) =
        MotionFeatures.names(rateHz).zip(MotionFeatures.compute(window, rateHz)).toMap()

    @Test
    fun aConstantSignalHasNoMovement() {
        val f = features(DoubleArray(200) { 9.8 })
        assertEquals(9.8, f.getValue("mean"), 1e-9)
        assertEquals(0.0, f.getValue("std"), 1e-9)
        assertEquals(0.0, f.getValue("spec_energy"), 1e-9)
        assertEquals(0.0, f.getValue("spec_entropy"), 1e-9)
        assertEquals(0.0, f.getValue("dom_freq"), 1e-9)
        assertEquals(0.0, f.getValue("kurtosis"), 1e-9)
        assertEquals(0.0, f.getValue("mean_cross_rate"), 1e-9)
        assertEquals(0.0, f.getValue("peakiness"), 1e-9)
    }

    @Test
    fun aSineHasNoSkewFlatKurtosisAndCrossesTwicePerCycle() {
        val f = features(DoubleArray(200) { 9.8 + 1.5 * sin(2 * PI * 2.0 * it / rate + 0.3) })
        assertEquals(0.0, f.getValue("skew"), 1e-6)
        assertEquals(-1.5, f.getValue("kurtosis"), 1e-6) // a sine never has spikes
        assertEquals(4.0, f.getValue("mean_cross_rate"), 0.3) // 16 crossings in 4 s, give or take the edges
    }

    @Test
    fun rareSpikesGiveHighKurtosisAndPositiveSkew() {
        // Calm, with a short jolt every second, like heel strikes.
        val f = features(DoubleArray(200) { 9.8 + if (it % 50 == 0) 6.0 else 0.0 })
        assertTrue(f.getValue("kurtosis") > 5)
        assertTrue(f.getValue("skew") > 1)
    }

    @Test
    fun aTwoHertzSwingIsFoundAndItsPowerIsTheVariance() {
        // Like walking: gravity plus a 2 Hz swing of amplitude 1.5.
        val f = features(DoubleArray(200) { 9.8 + 1.5 * sin(2 * PI * 2.0 * it / rate) })
        assertEquals(2.0, f.getValue("dom_freq"), 1e-9)
        assertEquals(1.5 * 1.5 / 2, f.getValue("spec_energy"), 1e-6) // variance of a sine
        assertEquals(f.getValue("std") * f.getValue("std"), f.getValue("spec_energy"), 1e-9) // Parseval
        assertEquals(f.getValue("spec_energy"), f.getValue("band_1_3"), 1e-6)
        assertTrue(f.getValue("spec_entropy") < 0.05)
        assertEquals(1.0, f.getValue("peakiness"), 1e-6)
    }

    @Test
    fun onlyBandsBelowHalfTheRateExist() {
        assertTrue("band_15_25" in MotionFeatures.names(50.0))
        assertTrue("band_25_50" !in MotionFeatures.names(50.0))
        assertTrue("band_25_50" in MotionFeatures.names(100.0))
    }

    @Test
    fun engineHumGoesIntoTheTopBandButNotTheShape() {
        // A faint 30 Hz hum, like an idling engine, plus a slow 2 Hz sway, at 100 Hz.
        val f = features(DoubleArray(400) { 9.8 + 0.05 * sin(2 * PI * 30.0 * it / 100) + 0.5 * sin(2 * PI * 2.0 * it / 100) }, 100.0)
        assertEquals(0.05 * 0.05 / 2, f.getValue("band_25_50"), 1e-6)
        assertEquals(2.0, f.getValue("dom_freq"), 1e-9) // the shape features look at 0 to 25 Hz only
        assertEquals(1.0, f.getValue("peakiness"), 1e-6)
    }

    @Test
    fun noiseIsSpreadOut() {
        val random = Random(1)
        val f = features(DoubleArray(200) { 9.8 + random.nextDouble(-1.0, 1.0) })
        assertTrue(f.getValue("spec_entropy") > 0.8)
        assertTrue(f.getValue("peakiness") < 0.1)
    }

    @Test
    fun percentilesInterpolateLikeNumpy() {
        val f = features(DoubleArray(200) { it.toDouble() })
        assertEquals(19.9, f.getValue("p10"), 1e-9)
        assertEquals(99.5, f.getValue("p50"), 1e-9)
        assertEquals(179.1, f.getValue("p90"), 1e-9)
    }

    @Test
    fun resamplingPutsUnevenSamplesOnAnAlignedGrid() {
        // Uneven times, a vector of length 5 throughout, starting off the grid at 7 ms.
        val times = listOf(7L, 15, 33, 41, 70, 95, 101)
        val series = Resampler.magnitudes(times.map { MotionSample(it * ms, 3f, 4f, 0f) }, 50)
        assertEquals(20 * ms, series.startNanos)
        assertEquals(5, series.values.size) // 20, 40, 60, 80, 100 ms
        series.values.forEach { assertEquals(5.0, it, 1e-6) }
    }

    @Test
    fun aLongHoleIsAGapNotAStraightLine() {
        val samples = listOf(MotionSample(0, 0f, 0f, 1f), MotionSample(20 * ms, 0f, 0f, 1f), MotionSample(500 * ms, 0f, 0f, 9f))
        val values = Resampler.magnitudes(samples, 50).values
        assertEquals(1.0, values[1], 1e-9)
        assertTrue(values[2].isNaN() && values[24].isNaN())
        assertEquals(9.0, values[25], 1e-9)
    }

    /** One sample every [stepMs] from [fromMs] to [toMs], magnitude 9.8. */
    private fun steady(fromMs: Long, toMs: Long, stepMs: Long = 10) =
        (fromMs until toMs step stepMs).map { MotionSample(it * ms, 0f, 0f, 9.8f) }

    @Test
    fun framesAre4SecondsEvery2Seconds() {
        val frames = MotionFrames.frames(steady(0, 10_000), steady(0, 10_000, 20))
        // Samples up to 9.99 s: frames start at 0, 2, 4 and 6 s (the last one ends with them).
        assertEquals(listOf(0L, 2_000L, 4_000L, 6_000L), frames.map { it.startNanos / ms })
        assertEquals(4_000L, (frames[0].endNanos - frames[0].startNanos) / ms)
        assertEquals(MotionFrames.NAMES, frames[0].features.keys.toList())
        assertEquals(0.0, frames[0].features.getValue("gyr_std"), 1e-9)
        assertEquals(0.0, frames[0].features.getValue("acc_band_25_50"), 1e-9) // 100 Hz raw: measured
        assertEquals(1.0, frames[0].features.getValue("gyr_acc_ratio"), 1e-9) // both still: floor over floor
    }

    @Test
    fun aBandTheRawRateCannotReachIsMissingNotZero() {
        val frames = MotionFrames.frames(steady(0, 10_000, 20), emptyList()) // an older 50 Hz recording
        assertTrue(frames.all { it.features.getValue("acc_band_25_50").isNaN() })
        assertTrue(frames.all { !it.features.getValue("acc_band_15_25").isNaN() })
    }

    @Test
    fun framesStartOnTheGyroscopeGrid() {
        // Accelerometer samples from 10 ms: its 100 Hz grid starts at 10 ms, the first frame at 20 ms.
        val frames = MotionFrames.frames(steady(10, 10_000), steady(0, 10_000, 20))
        assertEquals(20L, frames.first().startNanos / ms)
        assertTrue(!frames.first().features.getValue("gyr_mean").isNaN())
    }

    @Test
    fun framesTouchingAnAccelGapAreSkippedAndMissingGyroIsNaN() {
        val accel = steady(0, 3_000) + steady(5_000, 14_000)
        val frames = MotionFrames.frames(accel, emptyList())
        assertTrue(frames.isNotEmpty())
        // No frame spans the hole between 3 and 5 s.
        assertTrue(frames.all { it.startNanos >= 5_000 * ms })
        assertTrue(frames.all { it.features.getValue("gyr_mean").isNaN() && it.features.getValue("gyr_acc_ratio").isNaN() })
        assertEquals(MotionFrames.NAMES, frames.first().features.keys.toList())
    }
}
