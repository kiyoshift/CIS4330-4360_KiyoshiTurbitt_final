package com.kiyoshift.wanderlog.analysis

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import java.util.concurrent.ConcurrentHashMap

/** A frequency band in Hz, from (included) to (excluded); its feature name is band_<from>_<to>. */
data class Band(val fromHz: Int, val toHz: Int) {
    val name get() = "band_${fromHz}_$toHz"
}

/**
 * The features of one window of magnitudes, for the transport-mode classifier. No Android
 * imports, so it can be unit tested on the PC, and the phone computes exactly what training saw.
 */
object MotionFeatures {
    /** Every band; a window only gets the ones below half its rate (see [bands]). */
    private val BANDS = listOf(Band(0, 1), Band(1, 3), Band(3, 6), Band(6, 15), Band(15, 25), Band(25, 50))

    // dom_freq, spec_entropy and peakiness use the spectrum up to 25 Hz only, which every
    // recording and both sensors cover; what is above goes into band_25_50 only.
    const val SHAPE_MAX_HZ = 25.0

    /** Movement power below this (in (m/s²)², or (rad/s)²) counts as none at all. */
    private const val NO_MOVEMENT = 1e-10

    /** The bands a window sampled at [rateHz] can hold: those that end at half the rate or below. */
    fun bands(rateHz: Double): List<Band> = BANDS.filter { it.toHz <= rateHz / 2 }

    /** Feature names, in the order [compute] returns them for a window sampled at [rateHz]. */
    fun names(rateHz: Double): List<String> =
        listOf("mean", "std", "min", "max", "p10", "p50", "p90", "skew", "kurtosis", "mean_cross_rate", "dom_freq") +
            bands(rateHz).map { it.name } +
            listOf("spec_energy", "spec_entropy", "peakiness")

    /** The features of [window], sampled at [rateHz], in the order of [names]. */
    fun compute(window: DoubleArray, rateHz: Double): List<Double> {
        val n = window.size
        val mean = window.average()
        val variance = window.sumOf { (it - mean) * (it - mean) } / n
        val sorted = window.sorted()

        // The mean (mostly gravity) is taken out before the spectrum, so it holds movement only.
        val power = powerSpectrum(DoubleArray(n) { window[it] - mean })
        val binHz = rateHz / n
        // Below NO_MOVEMENT the power is only rounding left over from taking out the mean.
        val total = power.sum().takeIf { it > NO_MOVEMENT } ?: 0.0
        val shapeBins = (1 until power.size).filter { it * binHz <= SHAPE_MAX_HZ }
        val shapeTotal = shapeBins.sumOf { power[it] }.takeIf { it > NO_MOVEMENT } ?: 0.0
        val strongest = shapeBins.maxByOrNull { power[it] } ?: 0
        val bands = bands(rateHz).map { band ->
            (1 until power.size).filter { it * binHz >= band.fromHz && it * binHz < band.toHz }.sumOf { power[it] }
        }
        // The shape of the values: skewness (spikes up or down) and kurtosis (rare sharp
        // spikes against a calm background, such as heel strikes), both 0 without movement.
        val moving = variance > NO_MOVEMENT
        val skew = if (moving) window.sumOf { (it - mean).let { d -> d * d * d } } / n / Math.pow(variance, 1.5) else 0.0
        val kurtosis = if (moving) window.sumOf { (it - mean).let { d -> d * d * d * d } } / n / (variance * variance) - 3 else 0.0
        return listOf(
            mean, sqrt(variance), sorted.first(), sorted.last(),
            percentile(sorted, 0.10), percentile(sorted, 0.50), percentile(sorted, 0.90),
            skew, kurtosis, if (moving) meanCrossings(window, mean) * rateHz / n else 0.0,
            if (shapeTotal > 0) strongest * binHz else 0.0,
        ) + bands + listOf(total, entropy(power, shapeBins, shapeTotal), peakiness(power, strongest, shapeTotal))
    }

    /**
     * The power at each frequency bin k = 1 .. n/2 (k * rate / n Hz), from a discrete Fourier
     * transform scaled so the powers add up to the variance (Parseval): each band energy is the
     * part of the variance at those frequencies. A plain DFT is fast enough for 400 values.
     * The cosine and sine of every angle it needs come from [waves], made once per window size.
     */
    private fun powerSpectrum(x: DoubleArray): DoubleArray {
        val n = x.size
        val (cosines, sines) = waves(n)
        val power = DoubleArray(n / 2 + 1)
        for (k in 1..n / 2) {
            var re = 0.0
            var im = 0.0
            var step = 0 // k * t, kept below n: the angle 2 pi k t / n repeats every n steps
            for (t in 0 until n) {
                re += x[t] * cosines[step]
                im -= x[t] * sines[step]
                step += k
                if (step >= n) step -= n
            }
            // Bins below n/2 stand for a positive and a negative frequency, so they count twice.
            val twice = if (2 * k == n) 1.0 else 2.0
            power[k] = twice * (re * re + im * im) / (n.toDouble() * n)
        }
        return power
    }

    /** cos and sin of 2 pi m / n for m = 0 until n, per window size n (shared between threads). */
    private val waveTables = ConcurrentHashMap<Int, Pair<DoubleArray, DoubleArray>>()

    private fun waves(n: Int): Pair<DoubleArray, DoubleArray> = waveTables.getOrPut(n) {
        DoubleArray(n) { cos(2 * PI * it / n) } to DoubleArray(n) { sin(2 * PI * it / n) }
    }

    /**
     * Spectral entropy, 0 to 1: how evenly the power is spread over [bins]. Walking's step
     * rhythm is a sharp peak (low); a car's vibration is spread out (high). 0 without movement.
     */
    private fun entropy(power: DoubleArray, bins: List<Int>, total: Double): Double {
        if (total <= 0) return 0.0
        var sum = 0.0
        for (k in bins) {
            val share = power[k] / total
            if (share > 0) sum -= share * ln(share)
        }
        return sum / ln(bins.size.toDouble())
    }

    /**
     * Peakiness, 0 to 1: the share of the power (0 to 25 Hz) in the strongest bin and its two
     * neighbors. A steady step rhythm scores high; road rumble scores low. 0 without movement.
     */
    private fun peakiness(power: DoubleArray, strongest: Int, total: Double): Double {
        if (total <= 0) return 0.0
        val peak = (strongest - 1..strongest + 1).filter { it >= 1 && it < power.size }.sumOf { power[it] }
        return minOf(1.0, peak / total)
    }

    /**
     * How often the signal crosses its mean. On the magnitude (always near 9.8, never 0) this
     * is what a zero-crossing count measures once the mean is taken out. A 2 Hz swing crosses
     * 4 times a second; noise crosses far more often.
     */
    private fun meanCrossings(window: DoubleArray, mean: Double): Int {
        var crossings = 0
        var previousSide = 0
        for (value in window) {
            val side = when {
                value > mean -> 1
                value < mean -> -1
                else -> continue // exactly on the mean: no side yet
            }
            if (previousSide != 0 && side != previousSide) crossings++
            previousSide = side
        }
        return crossings
    }

    /** The value [share] of the way through [sorted], between neighbors (as numpy does). */
    private fun percentile(sorted: List<Double>, share: Double): Double {
        val position = share * (sorted.size - 1)
        val below = position.toInt()
        val above = minOf(below + 1, sorted.size - 1)
        return sorted[below] + (sorted[above] - sorted[below]) * (position - below)
    }
}
