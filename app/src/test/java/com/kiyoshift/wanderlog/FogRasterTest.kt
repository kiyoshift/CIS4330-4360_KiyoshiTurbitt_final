package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.FogGrid
import com.kiyoshift.wanderlog.analysis.FogInput
import com.kiyoshift.wanderlog.analysis.FogPoints
import com.kiyoshift.wanderlog.analysis.FogRaster
import com.kiyoshift.wanderlog.data.LabelSpan
import com.kiyoshift.wanderlog.data.TrackPoint
import com.kiyoshift.wanderlog.logging.Label
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

class FogRasterTest {
    private val second = 1_000_000_000L
    private val metersPerDegree = 111_320.0

    // A made-up square area about 4 km across; the whole rectangle counts as inside.
    private val grid = FogGrid.fitting(39.98, -75.2, 40.016, -75.153, 2048)
    private val everywhere = { _: Double -> listOf(grid.west..grid.east) }

    /** A walk 1 km east along latitude 40.0, fixes 2 m apart. */
    private val walk = (0..500).map { i ->
        TrackPoint(i * second, 40.0, -75.18 + i * 2.0 / (metersPerDegree * cos(40.0 * PI / 180)), 5f, null)
    }
    private val walking = listOf(LabelSpan(Label.WALKING, 0, 1000 * second))

    private fun clearingAt(scores: FloatArray, latitude: Double, longitude: Double): Float =
        scores[grid.y(latitude).toInt() * grid.width + grid.x(longitude).toInt()]

    @Test
    fun rowsAndColumnsMapBackToTheirPositions() {
        assertEquals(40.0, grid.latitudeAt(grid.y(40.0)), 1e-9)
        assertEquals(-75.17, grid.longitudeAt(grid.x(-75.17)), 1e-9)
        assertEquals(grid.height.toDouble(), grid.y(grid.south), 1e-9)
        assertTrue(grid.width <= 2048 && grid.height <= 2048)
    }

    @Test
    fun aTileGridCoversTheRectangleWithWholeTiles() {
        val tiles = FogGrid.onTiles(39.98, -75.2, 40.016, -75.153, 13)
        assertTrue(tiles.west <= -75.2 && tiles.east >= -75.153 && tiles.south <= 39.98 && tiles.north >= 40.016)
        assertEquals(0, tiles.width % FogRaster.PIECE_PX)
        assertEquals(0, tiles.height % FogRaster.PIECE_PX)
        // Zoom 13 tiles are 360 / 8192 degrees wide; edges fall on whole tiles.
        val westTiles = (tiles.west + 180) / 360 * 8192
        assertEquals(Math.round(westTiles).toDouble(), westTiles, 1e-6)
        assertEquals(15.0, tiles.metersPerPixel, 1.0)
    }

    @Test
    fun oneWalkClearsAboutOneOnItsStreetAndNothingFarAway() {
        val points = FogPoints.compute(listOf(FogInput(listOf(walk), walking)))
        val scores = FogRaster.clearing(grid, points)
        val onStreet = clearingAt(scores, 40.0, -75.174)
        assertEquals(1.0, onStreet.toDouble(), 0.25)
        val north = 100.0 / metersPerDegree
        assertEquals(0.0, clearingAt(scores, 40.0 + north, -75.174).toDouble(), 0.01)
    }

    @Test
    fun aCoarserLevelHasWiderBandsJustAsClearInTheMiddle() {
        val points = FogPoints.compute(listOf(FogInput(listOf(walk), walking)))
        val coarse = FogGrid.fitting(grid.south, grid.west, grid.north, grid.east, 512)
        val scores = FogRaster.clearing(coarse, points, FogRaster.bandSigmaM(2))
        fun at(latitude: Double) =
            scores[coarse.y(latitude).toInt() * coarse.width + coarse.x(-75.174).toInt()].toDouble()
        assertEquals(1.0, at(40.0), 0.25)
        // 100 m off the street: nothing at level 0, but clearly cleared with 64 m bands.
        assertTrue(at(40.0 + 100.0 / metersPerDegree) > 0.2)
    }

    @Test
    fun outsideIsTransparentAndClearedFogIsThinner() {
        val none = FogRaster.render(grid, emptyList()) { emptyList() }
        assertTrue(none.pixels.all { it == 0 })
        assertTrue(FogRaster.fogColor(0.0) ushr 24 > FogRaster.fogColor(1.0) ushr 24)
        assertTrue(FogRaster.fogColor(1.0) ushr 24 > FogRaster.fogColor(FogPoints.MAX_SCORE) ushr 24)
        // Half a pixel inside the area gets half the fog.
        val full = FogRaster.fogColor(0.0) ushr 24
        assertEquals(full / 2.0, (FogRaster.fogColor(0.0, 0.5) ushr 24).toDouble(), 1.0)
        // Zoomed in (level 0) the untouched fog is thicker than zoomed out.
        assertTrue(FogRaster.fogColor(0.0, 1.0, 0) ushr 24 > FogRaster.fogColor(0.0, 1.0, FogRaster.LEVELS - 1) ushr 24)
    }

    @Test
    fun aCitySizedPictureIsFastEnough() {
        // About Philadelphia's size, to see the time on the PC (the phone is several times slower).
        val city = FogGrid.onTiles(39.87, -75.28, 40.14, -74.95, FogRaster.SHARPEST_TILE_ZOOM)
        val points = FogPoints.compute(listOf(FogInput(listOf(walk), walking)))
        val started = System.nanoTime()
        val image = FogRaster.render(city, points, 0) { listOf(city.west..city.east) }
        val ms = ((System.nanoTime() - started) / 1e6).roundToInt()
        println("City-sized fog (${city.width} x ${city.height}) in $ms ms")
        assertEquals(city.width * city.height, image.pixels.size)
    }
}
