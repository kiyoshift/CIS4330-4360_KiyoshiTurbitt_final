package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.Geo
import org.junit.Assert.assertEquals
import org.junit.Test

class GeoTest {
    @Test
    fun degreeOfLatitudeIsTheConstant() {
        assertEquals(Geo.METERS_PER_DEGREE, Geo.metersBetween(40.0, -75.0, 41.0, -75.0), 1e-6)
    }

    @Test
    fun longitudeShrinksWithLatitude() {
        // At 60 degrees north a degree of longitude is half as long as at the equator.
        assertEquals(Geo.METERS_PER_DEGREE / 2, Geo.metersBetween(60.0, 0.0, 60.0, 1.0), 1e-6)
    }

    @Test
    fun diagonalIsPythagoras() {
        val north = Geo.metersBetween(0.0, 0.0, 0.0003, 0.0)
        val east = Geo.metersBetween(0.0, 0.0, 0.0, 0.0004)
        assertEquals(Math.hypot(north, east), Geo.metersBetween(0.0, 0.0, 0.0003, 0.0004), 1e-9)
    }
}
