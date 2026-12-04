package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.DatedStay
import com.kiyoshift.wanderlog.analysis.PlaceVisits
import com.kiyoshift.wanderlog.analysis.Visit
import com.kiyoshift.wanderlog.data.Place
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaceVisitsTest {
    private val metersPerDegree = 111_320.0
    private val cafe = Place(1L, "Cafe", 40.0, -75.0, 30.0)
    private val park = Place(2L, "Park", 40.01, -75.0, 200.0)

    /** A stay [north] meters north of the cafe, from [start] to [end] ms. */
    private fun stay(north: Double, start: Long, end: Long) =
        DatedStay(40.0 + north / metersPerDegree, -75.0, start, end)

    @Test
    fun aStayInsideTheCircleIsAVisitNewestFirst() {
        val visits = PlaceVisits.find(listOf(cafe, park), listOf(stay(10.0, 100, 200), stay(25.0, 500, 600), stay(45.0, 700, 800)))
        assertEquals(listOf(Visit(500, 600), Visit(100, 200)), visits[1L])
        assertEquals(emptyList<Visit>(), visits[2L])
    }

    @Test
    fun aPlaceVisitedOnlyInTheHiddenDataIsHidden() {
        val shop = Place(3L, "Shop", 40.02, -75.0, 30.0)
        val shownStays = listOf(stay(0.0, 100, 200)) // the cafe
        val otherStays = listOf(stay(0.0, 300, 400), stay(0.01 * metersPerDegree, 500, 600)) // cafe and park
        // Cafe: visited in both, shown. Park: only in the hidden data, hidden. Shop: never, shown.
        assertEquals(listOf(cafe, shop), PlaceVisits.shownWith(listOf(cafe, park, shop), shownStays, otherStays))
        // Nothing hidden: every place shows.
        assertEquals(listOf(cafe, park, shop), PlaceVisits.shownWith(listOf(cafe, park, shop), shownStays, emptyList()))
    }
}
