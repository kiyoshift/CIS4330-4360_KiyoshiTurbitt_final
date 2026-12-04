package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.map.AreaBoundary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AreaBoundaryTest {
    // Two separate squares: longitude 0 to 10 and 20 to 30, latitude 0 to 10.
    private val twoSquares = AreaBoundary.fromGeoJson(
        """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},
        "geometry":{"type":"MultiPolygon","coordinates":[
        [[[0,0],[10,0],[10,10],[0,10],[0,0]]],
        [[[20,0],[30,0],[30,10],[20,10],[20,0]]]]}}]}"""
    )

    @Test
    fun containsPositionsInAnyPieceOnly() {
        assertTrue(twoSquares.contains(5.0, 5.0))
        assertTrue(twoSquares.contains(5.0, 25.0))
        assertFalse(twoSquares.contains(5.0, 15.0))
        assertFalse(twoSquares.contains(15.0, 5.0))
        assertFalse(twoSquares.contains(5.0, -1.0))
    }

    @Test
    fun givesTheInsideStretchesOfOneLatitude() {
        assertEquals(listOf(0.0..10.0, 20.0..30.0), twoSquares.insideRanges(5.0))
        assertEquals(emptyList<ClosedFloatingPointRange<Double>>(), twoSquares.insideRanges(15.0))
    }

    @Test
    fun insideStretchesAgreeWithContains() {
        val city = AreaBoundary.fromGeoJson(File("src/main/assets/areas/philadelphia.geojson").readText())
        var latitude = city.south + 0.001
        while (latitude < city.north) {
            val ranges = city.insideRanges(latitude)
            val test = city.tester()
            var longitude = city.west
            while (longitude < city.east) {
                assertEquals(city.contains(latitude, longitude), ranges.any { longitude in it })
                assertEquals(city.contains(latitude, longitude), test(latitude, longitude))
                longitude += 0.0037
            }
            latitude += 0.0041
        }
    }

    @Test
    fun knowsItsSurroundingRectangle() {
        assertEquals(
            listOf(10.0, 0.0, 30.0, 0.0),
            listOf(twoSquares.north, twoSquares.south, twoSquares.east, twoSquares.west),
        )
    }

    @Test
    fun maskIsTheWorldWithOneHolePerPiece() {
        assertEquals(3, twoSquares.outsideMask().coordinates().size)
    }

    @Test
    fun givesEachPieceAndItsEdgeSeparately() {
        assertEquals(listOf(1, 1), twoSquares.pieces().map { it.coordinates().size })
        assertEquals(2, twoSquares.outlineLines().coordinates().size)
    }

    @Test
    fun theIncludedBoundaryCoversCityHallButNotCamden() {
        val file = File("src/main/assets/areas/philadelphia.geojson")
        val city = AreaBoundary.fromGeoJson(file.readText())

        assertTrue(city.contains(39.9526, -75.1635))
        assertFalse(city.contains(39.9459, -75.1196))
    }
}
