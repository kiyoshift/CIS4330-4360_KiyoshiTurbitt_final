package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.FogInput
import com.kiyoshift.wanderlog.analysis.FogPoint
import com.kiyoshift.wanderlog.analysis.FogPoints
import com.kiyoshift.wanderlog.analysis.StayPoint
import com.kiyoshift.wanderlog.analysis.footPieces
import com.kiyoshift.wanderlog.analysis.modeAt
import com.kiyoshift.wanderlog.data.LabelSpan
import com.kiyoshift.wanderlog.data.TrackPoint
import com.kiyoshift.wanderlog.logging.Label
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos

class FogPointsTest {
    private val second = 1_000_000_000L
    private val metersPerDegree = 111_320.0

    /** A made-up fix, placed in meters east of an arbitrary point. */
    private fun fix(atSecond: Int, east: Double) = TrackPoint(
        timestampNanos = atSecond * second,
        latitude = 40.0,
        longitude = -75.0 + east / (metersPerDegree * cos(40.0 * PI / 180)),
        accuracyM = 5f,
        speedMps = null,
    )

    private fun label(label: Label, from: Int, to: Int?) =
        LabelSpan(label, from * second, to?.let { it * second })

    /** Walks 200 m east in fixes 2 m apart. */
    private val walkEast = (0..100).map { fix(it, it * 2.0) }
    private val walking = listOf(label(Label.WALKING, 0, 1000))

    private fun fog(vararg sessions: FogInput) = FogPoints.compute(sessions.toList())

    /** The score of the spot nearest to [east] meters along the made-up street. */
    private fun scoreAt(points: List<FogPoint>, east: Double): Double {
        val longitude = fix(0, east).longitude
        return points.minByOrNull { Math.abs(it.longitude - longitude) + Math.abs(it.latitude - 40.0) }!!.score
    }

    @Test
    fun oneWalkScoresOneAllAlongTheStreet() {
        val points = fog(FogInput(listOf(walkEast), walking))
        for (east in listOf(0.0, 50.0, 100.0, 199.0)) assertEquals(1.0, scoreAt(points, east), 1e-9)
    }

    @Test
    fun aStayClearsADiskAndEachStayCounts() {
        val center = fix(0, 100.0)
        val stay = StayPoint(0, 600 * second, center.latitude, center.longitude)
        val once = fog(FogInput(emptyList(), emptyList(), listOf(stay)))
        assertEquals(FogPoints.stayWeight(stay), scoreAt(once, 100.0), 1e-9)
        assertEquals(FogPoints.stayWeight(stay), scoreAt(once, 125.0), 1e-9)
        // No spot's center is farther out than the radius.
        val metersEast = metersPerDegree * cos(40.0 * PI / 180)
        assertTrue(once.all {
            Math.hypot((it.latitude - 40.0) * metersPerDegree, (it.longitude - center.longitude) * metersEast) <=
                FogPoints.STAY_RADIUS_M
        })
        // A filled disk: about pi * 3^2 spots of 10 m.
        assertTrue(once.size in 25..32)
        val twice = fog(FogInput(listOf(walkEast), walking, listOf(stay, stay)))
        assertEquals(1.0 + 2 * FogPoints.stayWeight(stay), scoreAt(twice, 100.0), 1e-9)
    }

    @Test
    fun aLongerStayClearsMoreUpToTwoHours() {
        fun stayOf(minutes: Int) = StayPoint(0, minutes * 60 * second, 40.0, -75.0)
        assertEquals(1.0 + 2.0 / 6, FogPoints.stayWeight(stayOf(10)), 1e-9) // 10 min: a third of an hour
        assertEquals(3.0, FogPoints.stayWeight(stayOf(60)), 1e-9)
        assertEquals(FogPoints.MAX_STAY_WEIGHT, FogPoints.stayWeight(stayOf(120)), 1e-9)
        assertEquals(FogPoints.MAX_STAY_WEIGHT, FogPoints.stayWeight(stayOf(600)), 1e-9) // a night counts as 2 h
        // A one-hour stay alone does not reach the hotspots; two of them do.
        val one = fog(FogInput(emptyList(), emptyList(), listOf(stayOf(60))))
        assertTrue(FogPoints.hotspots(one).isEmpty())
        val two = fog(FogInput(emptyList(), emptyList(), listOf(stayOf(120), stayOf(120))))
        assertEquals(2 * FogPoints.MAX_STAY_WEIGHT - FogPoints.HOTSPOT_FROM, FogPoints.hotspots(two).maxOf { it.strength }, 1e-9)
    }

    @Test
    fun walkingThereAndBackInOneTripCountsOnce() {
        val back = (101..200).map { fix(it, (200 - it) * 2.0) }
        val points = fog(FogInput(listOf(walkEast + back), walking))
        assertTrue(points.all { it.score == 1.0 })
    }

    @Test
    fun separateTripsAddUp() {
        val points = fog(FogInput(listOf(walkEast, walkEast), walking))
        assertEquals(2.0, scoreAt(points, 100.0), 1e-9)
    }

    @Test
    fun sessionsAddUpToo() {
        val points = fog(FogInput(listOf(walkEast), walking), FogInput(listOf(walkEast), walking))
        assertEquals(2.0, scoreAt(points, 100.0), 1e-9)
    }

    @Test
    fun drivingClearsLessThanWalking() {
        val driving = listOf(label(Label.DRIVING, 0, 1000))
        assertEquals(0.4, scoreAt(fog(FogInput(listOf(walkEast), driving)), 100.0), 1e-9)
    }

    @Test
    fun unlabeledCountsAsDriving() {
        assertEquals(0.4, scoreAt(fog(FogInput(listOf(walkEast), emptyList())), 100.0), 1e-9)
    }

    @Test
    fun aSpotReachedOnFootAndByCarInOneTripTakesTheLargerWeight() {
        // Drive east, then walk back west over the same street.
        val back = (101..200).map { fix(it, (200 - it) * 2.0) }
        val labels = listOf(label(Label.DRIVING, 0, 100), label(Label.WALKING, 100, null))
        assertTrue(fog(FogInput(listOf(walkEast + back), labels)).all { it.score == 1.0 })
    }

    @Test
    fun manyTripsAreCappedAtTheMaximum() {
        val points = fog(FogInput(List(20) { walkEast }, walking))
        assertEquals(FogPoints.MAX_SCORE, scoreAt(points, 100.0), 1e-9)
    }

    @Test
    fun fixesFarApartLeaveNoGapsBetweenThem() {
        // Two fixes 200 m apart: every spot along the line between them is cleared.
        val points = fog(FogInput(listOf(listOf(fix(0, 0.0), fix(20, 200.0))), walking))
        val cellDegrees = FogPoints.CELL_METERS / (metersPerDegree * cos(40.0 * PI / 180))
        val longitudes = points.map { it.longitude }.sorted()
        assertTrue(longitudes.zipWithNext().all { (a, b) -> b - a < cellDegrees * 1.01 })
        assertTrue(points.size >= 20)
    }

    @Test
    fun noTripsNoFogPoints() {
        assertTrue(fog().isEmpty())
    }

    @Test
    fun moreScoreDrawsAWiderBandWithinLimits() {
        assertEquals(1.0, FogPoints.widthFactor(1.0), 1e-9)
        assertEquals(2.0, FogPoints.widthFactor(4.0), 1e-9)
        assertEquals(2.0, FogPoints.widthFactor(FogPoints.MAX_SCORE), 1e-9)
        assertEquals(0.63, FogPoints.widthFactor(0.4), 0.01)
    }

    @Test
    fun modeAtUsesTheNewLabelFromTheSwitchOn() {
        val labels = listOf(label(Label.STILL, 0, 10), label(Label.WALKING, 10, null))
        assertEquals(Label.STILL, modeAt(labels, 9 * second))
        assertEquals(Label.WALKING, modeAt(labels, 10 * second))
        assertEquals(Label.WALKING, modeAt(labels, 500 * second)) // open label: no END yet
        assertNull(modeAt(labels, -1))
    }

    @Test
    fun aTripIsCutWhereItChangesBetweenOnFootAndDriving() {
        // Walk 0-9 s, still 9-12 s (counts as on foot), drive 12-20 s, then no label.
        val labels = listOf(
            label(Label.WALKING, 0, 9), label(Label.STILL, 9, 12), label(Label.DRIVING, 12, 20),
        )
        val trip = (0..24 step 2).map { fix(it, it * 10.0) } // fixes at 0, 2, ..., 24 s
        val pieces = footPieces(trip, labels)
        // On foot up to the fix at 12 s (index 6), driving from there; the fix at 12 s is shared.
        // No label after 20 s counts as driving, so it stays in the driving piece.
        assertEquals(listOf((0..6) to true, (6..12) to false), pieces)
        assertEquals(emptyList<Pair<IntRange, Boolean>>(), footPieces(emptyList(), labels))
    }

    @Test
    fun onlySpotsVisitedPastFullClearingAreHotspots() {
        // Twelve stays at the start of the street, one walk along it.
        val stays = (1..12).map { StayPoint(it * 100 * second, it * 100 * second + 60 * second, 40.0, fix(0, 0.0).longitude) }
        val points = fog(FogInput(listOf(walkEast), walking, stays))
        val hotspots = FogPoints.hotspots(points)
        assertTrue(hotspots.isNotEmpty())
        // The stays' disk glows: 12 stays and the walk, past the hotspot threshold.
        val expected = 12 * FogPoints.stayWeight(stays[0]) + 1.0
        assertEquals(expected - FogPoints.HOTSPOT_FROM, hotspots.maxOf { it.strength }, 1e-9)
        // 100 m along the street, passed once, is no hotspot; its uncapped score is kept.
        val far = fix(0, 100.0).longitude
        assertTrue(hotspots.none { Math.abs(it.longitude - far) * metersPerDegree * cos(40.0 * PI / 180) < 20 })
        assertEquals(FogPoints.MAX_SCORE, points.maxOf { it.score }, 1e-9)
        assertEquals(expected, points.maxOf { it.uncapped }, 1e-9)
    }
}
