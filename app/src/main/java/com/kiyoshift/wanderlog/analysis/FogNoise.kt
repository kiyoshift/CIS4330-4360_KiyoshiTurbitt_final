package com.kiyoshift.wanderlog.analysis

import kotlin.math.floor
import kotlin.random.Random

/**
 * The texture that makes the fog look like fog instead of a flat wash: patches where it is
 * a little thinner or thicker, from Perlin noise. Purely for looks: it depends on no data and
 * is the same on every launch. No Android imports, so it can be unit tested on the PC.
 */
object FogNoise {
    /** The scale of the smallest detail worth drawing: neighbors this far apart differ only a little. */
    const val SPACING_M = 200.0

    // Wavelengths of the noise layers in meters, largest first, and their strengths. Large
    // banks of fog with smaller wisps on top ("fractal" noise).
    private val OCTAVES = listOf(1_600.0 to 1.0, 800.0 to 0.5, 400.0 to 0.25)
    private const val SEED = 7

    /** The texture at a position in meters east and north: 0 is thickest, 1 thinnest. */
    fun thinning(eastM: Double, northM: Double): Double {
        var sum = 0.0
        var total = 0.0
        for ((wavelength, strength) in OCTAVES) {
            sum += strength * perlin.at(eastM / wavelength, northM / wavelength)
            total += strength
        }
        // Perlin noise stays roughly within -0.7..0.7, so this spreads it over 0..1.
        return (0.5 + 0.7 * sum / total).coerceIn(0.0, 1.0)
    }

    private val perlin = Perlin(SEED)
}

/**
 * Classic 2D Perlin noise: smooth random hills and valleys, about one per unit of distance.
 * Each whole-number grid corner gets a random slope; a point blends the four corners around
 * it with a smooth curve, so the result has no visible grid or edges.
 */
private class Perlin(seed: Int) {
    // A shuffled list of 0..255, repeated, picks each corner's slope.
    private val table: IntArray = (0 until 256).shuffled(Random(seed)).let { (it + it).toIntArray() }

    fun at(x: Double, y: Double): Double {
        val cellX = floor(x).toInt()
        val cellY = floor(y).toInt()
        val fx = x - cellX
        val fy = y - cellY
        val ix = cellX and 255
        val iy = cellY and 255
        val u = fade(fx)
        val v = fade(fy)
        val bottom = lerp(u, slope(corner(ix, iy), fx, fy), slope(corner(ix + 1, iy), fx - 1, fy))
        val top = lerp(
            u, slope(corner(ix, iy + 1), fx, fy - 1), slope(corner(ix + 1, iy + 1), fx - 1, fy - 1),
        )
        return lerp(v, bottom, top)
    }

    private fun corner(x: Int, y: Int): Int = table[table[x and 255] + (y and 255)]

    /** One of eight slope directions, dotted with the offset from its corner. */
    private fun slope(hash: Int, dx: Double, dy: Double): Double = when (hash and 7) {
        0 -> dx + dy
        1 -> -dx + dy
        2 -> dx - dy
        3 -> -dx - dy
        4 -> dx
        5 -> -dx
        6 -> dy
        else -> -dy
    }

    private fun fade(t: Double): Double = t * t * t * (t * (t * 6 - 15) + 10)
    private fun lerp(t: Double, a: Double, b: Double): Double = a + t * (b - a)
}
