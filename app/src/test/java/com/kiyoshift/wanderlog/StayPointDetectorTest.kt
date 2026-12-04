package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.StayPointDetector
import com.kiyoshift.wanderlog.analysis.splitIntoTrips
import com.kiyoshift.wanderlog.data.LabelSpan
import com.kiyoshift.wanderlog.data.TrackPoint
import com.kiyoshift.wanderlog.logging.Label
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

class StayPointDetectorTest {
    private val second = 1_000_000_000L

    /** A made-up fix, placed in meters east and north of an arbitrary point. */
    private fun fix(atSecond: Int, east: Double, north: Double = 0.0, accuracy: Float = 5f) =
        TrackPoint(
            timestampNanos = atSecond * second,
            latitude = 40.0 + north / 111_320,
            longitude = -75.0 + east / (111_320 * cos(40.0 * PI / 180)),
            accuracyM = accuracy,
            speedMps = null,
        )

    /** One fix per second at one place, wobbling a few meters. */
    private fun waiting(seconds: IntRange, east: Double = 0.0) =
        seconds.map { fix(it, east + (it % 7 - 3), (it % 5 - 2).toDouble()) }

    /** Walk east to a stop, wait [stopSeconds] there, then walk on. */
    private fun walkStopWalk(stopSeconds: Int): List<TrackPoint> {
        val leave = 300 + stopSeconds
        return (0 until 300).map { fix(it, (it - 300) * 1.2) } +
            waiting(300 until leave) +
            (leave..leave + 300).map { fix(it, (it - leave) * 1.2) }
    }

    @Test
    fun waitingInOnePlaceIsOneStay() {
        val stays = StayPointDetector.detect(waiting(0..600))

        assertEquals(1, stays.size)
        assertEquals(60 * second, stays[0].startNanos)
        assertEquals(600 * second, stays[0].endNanos)
    }

    @Test
    fun steadyWalkingHasNoStay() {
        val walk = (0..900).map { fix(it, it * 1.2) }

        assertEquals(0, StayPointDetector.detect(walk).size)
    }

    @Test
    fun aStopBetweenWalksIsOneStayWithATripEachSide() {
        val track = walkStopWalk(stopSeconds = 600)

        val stays = StayPointDetector.detect(track)

        assertEquals(1, stays.size)
        // Arrived at 300 s and left at 900 s, give or take the lag of the running center.
        assertTrue(stays[0].startNanos in 250 * second..360 * second)
        assertTrue(stays[0].endNanos in 870 * second..960 * second)
        assertTrue(abs(stays[0].longitude - -75.0) * 111_320 < 30)
        assertEquals(2, splitIntoTrips(track, stays).size)
    }

    @Test
    fun aShortStopIsNotAStay() {
        assertEquals(0, StayPointDetector.detect(walkStopWalk(stopSeconds = 60)).size)
    }

    @Test
    fun aThreeMinuteStopIsAStay() {
        assertEquals(1, StayPointDetector.detect(walkStopWalk(stopSeconds = 180)).size)
    }

    @Test
    fun waitingWhileDrivingIsNotAStay() {
        // A long red light: still for 10 minutes, but labeled driving the whole time.
        val driving = listOf(LabelSpan(Label.DRIVING, 0, 700 * second))
        assertEquals(0, StayPointDetector.detect(waiting(0..600), driving).size)
        // An open driving label (no END yet) counts to the end of the recording.
        assertEquals(0, StayPointDetector.detect(waiting(0..600), listOf(LabelSpan(Label.DRIVING, 0, null))).size)
    }

    @Test
    fun aStayAfterParkingStartsOnlyOnceTheLeadInIsPastTheCar() {
        // Parked at 0 s, label switched from driving to still at 300 s.
        val labels = listOf(LabelSpan(Label.DRIVING, 0, 300 * second), LabelSpan(Label.STILL, 300 * second, null))
        val stays = StayPointDetector.detect(waiting(0..900), labels)
        assertEquals(1, stays.size)
        // Its first center averages the minute before it, which must not touch driving.
        assertTrue(stays[0].startNanos >= 360 * second)
    }

    @Test
    fun aGpsPauseCountsIfStillThereAfterward() {
        val track = waiting(0..120) + waiting(600..720)

        val stays = StayPointDetector.detect(track)

        assertEquals(1, stays.size)
        assertEquals(720 * second, stays[0].endNanos)
        assertTrue(stays[0].durationSeconds >= 600)
    }

    @Test
    fun aGpsPauseWithMovementIsNotAStay() {
        val track = waiting(0..120) + waiting(600..720, east = 500.0)

        // Two minutes at the new place make a stay there, but none spans the pause.
        assertTrue(StayPointDetector.detect(track).all { it.startNanos >= 600 * second })
    }

    @Test
    fun oneStrayFixDoesNotSplitAStay() {
        val track = waiting(0..600).map { if (it.timestampNanos == 300 * second) fix(300, 300.0) else it }

        assertEquals(1, StayPointDetector.detect(track).size)
    }

    @Test
    fun veryRoughFixesAreIgnored() {
        val track = waiting(0..600).map {
            if (it.timestampNanos % (10 * second) == 0L) fix(
                (it.timestampNanos / second).toInt(), 5000.0, accuracy = 80f,
            ) else it
        }

        assertEquals(1, StayPointDetector.detect(track).size)
    }

    @Test
    fun theWarmUpBeforeAStayIsNotATrip() {
        val track = waiting(0..600)
        val stays = StayPointDetector.detect(track)

        assertEquals(0, splitIntoTrips(track, stays).size)
    }

    @Test
    fun aLeftoverStretchThatGetsFarFromTheStayIsATrip() {
        // Same wait, but one fix during the warm-up is 60 m away.
        val track = waiting(0..600).map { if (it.timestampNanos == 30 * second) fix(30, 60.0) else it }
        val stays = StayPointDetector.detect(track)

        assertEquals(1, splitIntoTrips(track, stays).size)
    }

    @Test
    fun withoutStaysTheWholeTrackIsOneTrip() {
        val walk = (0..100).map { fix(it, it * 1.2) }

        assertEquals(listOf(walk), splitIntoTrips(walk, emptyList()))
    }
}
