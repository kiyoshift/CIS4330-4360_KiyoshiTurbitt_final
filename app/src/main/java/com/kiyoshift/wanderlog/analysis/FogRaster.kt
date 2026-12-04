package com.kiyoshift.wanderlog.analysis

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The pixel grid the fog is drawn on: a rectangle of [width] x [height] pixels from [west] to
 * [east] and [north] to [south]. Make one with [onTiles] (or [fitting] in tests).
 *
 * Rows are evenly spaced in Web Mercator, the map's projection, so the picture lines up with
 * the streets when the map stretches it between its corners.
 */
class FogGrid(
    val south: Double, val west: Double, val north: Double, val east: Double,
    val width: Int, val height: Int,
) {
    /** Ground size of one pixel, east to west, at the grid's middle latitude. */
    val metersPerPixel: Double =
        (east - west) * Geo.METERS_PER_DEGREE * cos((south + north) / 2 * PI / 180) / width

    private val topY = mercatorY(north)
    private val bottomY = mercatorY(south)

    /** Column of a longitude, in pixels from the west edge (fractional). */
    fun x(longitude: Double): Double = (longitude - west) / (east - west) * width
    /** Row of a latitude, in pixels from the north edge (fractional). */
    fun y(latitude: Double): Double = (topY - mercatorY(latitude)) / (topY - bottomY) * height

    fun longitudeAt(x: Double): Double = west + x / width * (east - west)
    fun latitudeAt(y: Double): Double {
        val mercator = topY - y / height * (topY - bottomY)
        return atan(sinh(mercator)) * 180 / PI
    }

    companion object {
        /**
         * The map tiles at [zoom] that cover a rectangle, each [FogRaster.PIECE_PX] pixels on a side.
         * Pieces sit on exact tile edges, so no hairline gap opens between them.
         */
        fun onTiles(south: Double, west: Double, north: Double, east: Double, zoom: Int): FogGrid {
            val tiles = 1 shl zoom
            val left = floor((west + 180) / 360 * tiles).toInt()
            val right = floor((east + 180) / 360 * tiles).toInt() + 1
            fun tileY(latitude: Double) = (1 - mercatorY(latitude) / PI) / 2 * tiles
            val top = floor(tileY(north)).toInt()
            val bottom = floor(tileY(south)).toInt() + 1
            fun latitudeOf(tileY: Int) = atan(sinh(PI * (1 - 2.0 * tileY / tiles))) * 180 / PI
            return FogGrid(
                latitudeOf(bottom), left * 360.0 / tiles - 180, latitudeOf(top), right * 360.0 / tiles - 180,
                (right - left) * FogRaster.PIECE_PX, (bottom - top) * FogRaster.PIECE_PX,
            )
        }

        /** A rectangle exactly, with square pixels and at most [maxSidePx] on a side. */
        fun fitting(south: Double, west: Double, north: Double, east: Double, maxSidePx: Int): FogGrid {
            val metersEast = (east - west) * Geo.METERS_PER_DEGREE * cos((south + north) / 2 * PI / 180)
            val metersNorth = (north - south) * Geo.METERS_PER_DEGREE
            val metersPerPixel = maxOf(metersEast, metersNorth) / maxSidePx
            return FogGrid(
                south, west, north, east,
                ceil(metersEast / metersPerPixel).toInt(), ceil(metersNorth / metersPerPixel).toInt(),
            )
        }

        private fun mercatorY(latitude: Double): Double = ln(tan(PI / 4 + latitude * PI / 360))
    }
}

/**
 * A finished fog picture: one ARGB color per pixel, row by row from the north-west corner.
 * [level] says which level of detail it is (see [FogRaster.LEVELS]).
 */
class FogImage(val grid: FogGrid, val pixels: IntArray, val level: Int = 0)

/**
 * Draws the fog of war as a picture, on a background thread, once per change in the trips.
 * The map then only stretches the picture while zooming, so the fog never flickers or shows
 * half drawn. No Android imports, so it can be unit tested on the PC.
 *
 * Each fog spot is blurred into a Gaussian bell of clearing; along a walked street the bells
 * add up to the street's score. The Perlin texture ([FogNoise]) adds patchy clearing, and the
 * total at each pixel sets the fog's color and opacity in [fogColor].
 *
 * The fog is drawn at [LEVELS] levels of detail, each with bands twice as wide on a picture
 * half as wide, shown over its own zoom range, so a walked street keeps about the same width
 * on screen at every zoom.
 */
object FogRaster {
    /**
     * The map tile zoom whose tiles hold level 0's pixels, 256 to a tile side: about 15 m per
     * pixel in Philadelphia. One more is sharper when zoomed in but takes four times the
     * memory (4 bytes per pixel, about 21 MB now) and drawing time.
     */
    const val SHARPEST_TILE_ZOOM = 13

    /** One piece of a picture (one map tile) is this many pixels on a side. */
    const val PIECE_PX = 256

    /** How many levels of detail are drawn. */
    const val LEVELS = 4

    /** The tile zoom of [level]'s picture: half as many pixels across for each coarser level. */
    fun tileZoom(level: Int): Int = SHARPEST_TILE_ZOOM - level

    /** One walk's band spread at [level]: twice as wide for each coarser level. */
    fun bandSigmaM(level: Int): Double = BAND_SIGMA_M * (1 shl level)

    /**
     * How soft one walk's band is: the bell's spread in meters (visible half-width about 30 m).
     */
    const val BAND_SIGMA_M = 16.0

    /** At full thinning, the texture clears as much as this many walks. */
    const val NOISE_SCORE = 0.7

    /**
     * Draws [points] on [grid] at [level] (band width [bandSigmaM]). Pixels outside the area
     * stay transparent; [insideRanges] gives the stretches of longitude inside the area along
     * a latitude (see AreaBoundary).
     */
    fun render(
        grid: FogGrid,
        points: List<FogPoint>,
        level: Int = 0,
        insideRanges: (latitude: Double) -> List<ClosedFloatingPointRange<Double>>,
    ): FogImage {
        val scores = clearing(grid, points, bandSigmaM(level))
        val texture = Texture(grid)
        val pixels = IntArray(grid.width * grid.height)
        for (row in 0 until grid.height) {
            val latitude = grid.latitudeAt(row + 0.5)
            for (range in insideRanges(latitude)) {
                // The area's edge rarely falls on a pixel's edge: a pixel half inside the area
                // gets half the fog, which smooths the edge instead of a stair step.
                val from = grid.x(range.start).coerceIn(0.0, grid.width.toDouble())
                val to = grid.x(range.endInclusive).coerceIn(0.0, grid.width.toDouble())
                for (column in floor(from).toInt() until ceil(to).toInt()) {
                    val coverage = (minOf(column + 1.0, to) - maxOf(column.toDouble(), from)).coerceIn(0.0, 1.0)
                    val score = scores[row * grid.width + column].coerceAtMost(FogPoints.MAX_SCORE.toFloat()) +
                        NOISE_SCORE * texture.at(column, row)
                    pixels[row * grid.width + column] = fogColor(score, coverage, level)
                }
            }
        }
        return FogImage(grid, pixels, level)
    }

    /**
     * The texture ([FogNoise]) over [grid], worked out every [TEXTURE_STEP_M] and blended in
     * between. Its smallest patches are 400 m across, so this looks the same as working it
     * out at every pixel, which took most of the drawing time on the phone.
     */
    private class Texture(grid: FogGrid) {
        private val step = (TEXTURE_STEP_M / grid.metersPerPixel).toInt().coerceAtLeast(1)
        private val columns = grid.width / step + 2
        private val samples: FloatArray

        init {
            val rows = grid.height / step + 2
            val metersPerDegreeEast = Geo.METERS_PER_DEGREE * cos((grid.south + grid.north) / 2 * PI / 180)
            samples = FloatArray(columns * rows)
            for (j in 0 until rows) {
                val northM = grid.latitudeAt(j * step + 0.5) * Geo.METERS_PER_DEGREE
                for (i in 0 until columns) {
                    val eastM = grid.longitudeAt(i * step + 0.5) * metersPerDegreeEast
                    samples[j * columns + i] = FogNoise.thinning(eastM, northM).toFloat()
                }
            }
        }

        /** The texture at a pixel, blended from the four samples around it. */
        fun at(column: Int, row: Int): Double {
            val i = column / step
            val j = row / step
            val tx = (column % step).toDouble() / step
            val ty = (row % step).toDouble() / step
            val top = samples[j * columns + i] * (1 - tx) + samples[j * columns + i + 1] * tx
            val bottom = samples[(j + 1) * columns + i] * (1 - tx) + samples[(j + 1) * columns + i + 1] * tx
            return top * (1 - ty) + bottom * ty
        }
    }

    /** How far apart the texture is worked out; blended in between. */
    private const val TEXTURE_STEP_M = 100.0

    /**
     * Each pixel's clearing score from the trips and stays, before the texture.
     * Each bell is normalized so bells along a line sum to the spot's score whatever [sigmaM]
     * is; a wider spot (a busier street) gets a wider bell of the same total.
     */
    fun clearing(grid: FogGrid, points: List<FogPoint>, sigmaM: Double = BAND_SIGMA_M): FloatArray {
        val scores = FloatArray(grid.width * grid.height)
        for (spot in FogPoints.spots(points)) {
            val sigmaPx = sigmaM * spot.width / grid.metersPerPixel
            val height = spot.weight * FogPoints.CELL_METERS / (sigmaM * sqrt(2 * PI))
            val cx = grid.x(spot.longitude)
            val cy = grid.y(spot.latitude)
            val reach = 3 * sigmaPx // beyond three spreads the bell is under 1% of its height
            val left = floor(cx - reach).toInt().coerceAtLeast(0)
            val right = ceil(cx + reach).toInt().coerceAtMost(grid.width - 1)
            val top = floor(cy - reach).toInt().coerceAtLeast(0)
            val bottom = ceil(cy + reach).toInt().coerceAtMost(grid.height - 1)
            for (row in top..bottom) {
                val dy = row + 0.5 - cy
                for (column in left..right) {
                    val dx = column + 0.5 - cx
                    val d2 = (dx * dx + dy * dy) / (sigmaPx * sigmaPx)
                    if (d2 > 9) continue
                    scores[row * grid.width + column] += (height * exp(-d2 / 2)).toFloat()
                }
            }
        }
        return scores
    }

    /**
     * The fog's color at a clearing [score] (texture included), as ARGB; [coverage] is how much
     * of the pixel lies inside the area; [level] is the level of detail. Thin fog is a lighter
     * blue-gray than thick fog, which makes the texture's patches read as mist.
     */
    fun fogColor(score: Double, coverage: Double = 1.0, level: Int = LEVELS - 1): Int {
        val light = (score / NOISE_SCORE).coerceIn(0.0, 1.0) // 0 thick, 1 thin
        val red = FOG_RED + (MIST_RED - FOG_RED) * light
        val green = FOG_GREEN + (MIST_GREEN - FOG_GREEN) * light
        val blue = FOG_BLUE + (MIST_BLUE - FOG_BLUE) * light
        val alpha = (255 * opacity(score, level) * coverage).toInt().coerceIn(0, 255)
        return (alpha shl 24) or (red.toInt() shl 16) or (green.toInt() shl 8) or blue.toInt()
    }

    /**
     * How opaque the fog is, from 0 (clear) to 1, at a clearing score (1 per walk, 0.4 per
     * drive). Sharper levels, shown zoomed in, start from a thicker fog ([LEVEL_OPACITY]).
     */
    fun opacity(score: Double, level: Int = LEVELS - 1): Double =
        LEVEL_OPACITY[level.coerceIn(0, LEVELS - 1)] * exp(-score / 2)

    // A blue-gray wash, lighter where it is thin, so the map stays readable underneath.
    private const val FOG_RED = 45.0
    private const val FOG_GREEN = 50.0
    private const val FOG_BLUE = 62.0
    private const val MIST_RED = 80.0
    private const val MIST_GREEN = 86.0
    private const val MIST_BLUE = 100.0
    const val FOG_OPACITY = 0.6
    /**
     * Where no trip went, by level of detail, sharpest (most zoomed in) first: darker the
     * closer you zoom in; the two coarsest keep [FOG_OPACITY].
     */
    private val LEVEL_OPACITY = doubleArrayOf(0.74, 0.67, FOG_OPACITY, FOG_OPACITY)
}
