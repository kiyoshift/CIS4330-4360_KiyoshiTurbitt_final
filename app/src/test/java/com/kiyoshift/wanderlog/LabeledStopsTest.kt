package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.StayPointDetector
import com.kiyoshift.wanderlog.analysis.addEndStops
import com.kiyoshift.wanderlog.data.LabelSpan
import com.kiyoshift.wanderlog.data.TrackPoint
import com.kiyoshift.wanderlog.logging.Label
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos

class LabeledStopsTest {
    private val second = 1_000_000_000L

    /** A made-up fix, placed in meters east of an arbitrary point. */
    private fun fix(atSecond: Int, east: Double, accuracy: Float = 5f) = TrackPoint(
        timestampNanos = atSecond * second,
        latitude = 40.0,
        longitude = -75.0 + east / (111_320 * cos(40.0 * PI / 180)),
        accuracyM = accuracy,
        speedMps = null,
    )

    private fun waiting(seconds: IntRange, east: Double = 0.0) = seconds.map { fix(it, east) }

    private fun label(label: Label, from: Int, to: Int?) =
        LabelSpan(label, from * second, to?.let { it * second })

    /** Wait 20 s, walk 240 m east, wait 20 s. */
    private val walk = waiting(0..19) +
        (20..219).map { fix(it, (it - 20) * 1.2) } +
        waiting(220..240, east = 240.0)

    private fun times(track: List<TrackPoint>, labels: List<LabelSpan>) =
        addEndStops(track, StayPointDetector.detect(track), labels)
            .map { it.startNanos / second to it.endNanos / second }

    @Test
    fun stillAtBothEndsMakesTwoStops() {
        val labels = listOf(
            label(Label.STILL, 0, 20),
            label(Label.WALKING, 20, 220),
            label(Label.STILL, 220, 240),
        )

        assertEquals(listOf(0L to 20L, 220L to 240L), times(walk, labels))
    }

    @Test
    fun otherLabelsAtTheEndsAndStillInTheMiddleMakeNoStop() {
        val labels = listOf(
            label(Label.WALKING, 0, 100),
            label(Label.STILL, 100, 130),
            label(Label.WALKING, 130, 240),
        )

        assertEquals(emptyList<Pair<Long, Long>>(), times(walk, labels))
    }

    @Test
    fun aWholeSessionOfStillIsOneStop() {
        assertEquals(
            listOf(0L to 30L),
            times(waiting(0..30), listOf(label(Label.STILL, 0, 30))),
        )
    }

    @Test
    fun aRoundTripThatStaysCloseIsOneStop() {
        val track = waiting(0..60)
        val labels = listOf(
            label(Label.STILL, 0, 20),
            label(Label.WALKING, 20, 40),
            label(Label.STILL, 40, 60),
        )

        assertEquals(listOf(0L to 60L), times(track, labels))
    }

    @Test
    fun aLabeledStopJoinsTheDetectedStayItLeadsInto() {
        // The detector starts 60 s in, after the label has already ended.
        val labels = listOf(label(Label.STILL, 0, 30), label(Label.WALKING, 30, 600))

        assertEquals(listOf(0L to 600L), times(waiting(0..600), labels))
    }

    @Test
    fun aLabeledStopJoinsTheDetectedStayItOverlaps() {
        val labels = listOf(label(Label.STILL, 0, 200), label(Label.WALKING, 200, 600))

        assertEquals(listOf(0L to 600L), times(waiting(0..600), labels))
    }

    @Test
    fun aGpsPauseDoesNotJoinTwoDifferentPlaces() {
        val track = waiting(0..20) + waiting(300..900, east = 500.0)
        val labels = listOf(label(Label.STILL, 0, 20), label(Label.DRIVING, 20, 900))

        assertEquals(listOf(0L to 20L, 300L to 900L), times(track, labels))
    }

    @Test
    fun aLabelWithoutAUsableFixMakesNoStop() {
        val track = listOf(fix(0, 0.0, accuracy = 80f), fix(10, 12.0))
        val labels = listOf(label(Label.STILL, 0, 5), label(Label.WALKING, 5, 10))

        assertEquals(emptyList<Pair<Long, Long>>(), times(track, labels))
    }

    @Test
    fun aLabelWithoutAnEndLastsToTheLastFix() {
        val labels = listOf(label(Label.WALKING, 0, 220), label(Label.STILL, 220, null))

        assertEquals(listOf(220L to 240L), times(walk, labels))
    }
}
