package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.FogNoise
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class FogNoiseTest {
    private fun sample(): List<Double> =
        (0 until 100).flatMap { i -> (0 until 100).map { j -> FogNoise.thinning(i * 97.0, j * 113.0) } }

    @Test
    fun staysBetweenZeroAndOneAndUsesMostOfThatRange() {
        val values = sample()
        assertTrue(values.all { it in 0.0..1.0 })
        assertTrue("thickest ${values.min()}", values.min() < 0.2)
        assertTrue("thinnest ${values.max()}", values.max() > 0.8)
        assertEquals(0.5, values.average(), 0.1)
    }

    @Test
    fun isSmoothAtTheGridSpacing() {
        // Neighbors one texture point apart differ only a little: patches, not speckles.
        val steps = (0 until 1000).map { i ->
            val east = i * 37.0
            abs(FogNoise.thinning(east + FogNoise.SPACING_M, 500.0) - FogNoise.thinning(east, 500.0))
        }
        assertTrue("mean step ${steps.average()}", steps.average() < 0.15)
    }

    @Test
    fun isTheSameEveryTime() {
        assertEquals(FogNoise.thinning(1234.0, 5678.0), FogNoise.thinning(1234.0, 5678.0), 0.0)
    }
}
