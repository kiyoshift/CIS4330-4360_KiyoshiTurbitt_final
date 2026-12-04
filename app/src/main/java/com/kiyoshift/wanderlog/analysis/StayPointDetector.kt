package com.kiyoshift.wanderlog.analysis

import com.kiyoshift.wanderlog.data.LabelSpan
import com.kiyoshift.wanderlog.data.TrackPoint
import com.kiyoshift.wanderlog.logging.Label

// Stay points and trips. No Android imports, so this can be unit tested on the PC.

private const val NANOS_PER_SECOND = 1_000_000_000L

object StaySettings {
    /** The running center is the average position over this much time. */
    const val WINDOW_NANOS = 60 * NANOS_PER_SECOND

    /** The center has to hold still for this long. */
    const val SPAN_NANOS = 120 * NANOS_PER_SECOND

    /** "Holding still" means moving no farther than this from where the span began. */
    const val MAX_SHIFT_M = 30.0

    /** Fixes reporting a worse accuracy than this are not used. */
    const val WORST_ACCURACY_M = 50f
}

/** A stretch of time spent around one place. The position is the center of that place. */
data class StayPoint(
    val startNanos: Long,
    val endNanos: Long,
    val latitude: Double,
    val longitude: Double,
) {
    val durationSeconds: Long get() = (endNanos - startNanos) / NANOS_PER_SECOND
}

/** The average position over the window ending at [timeNanos]. */
private data class Center(val timeNanos: Long, val latitude: Double, val longitude: Double)

object StayPointDetector {

    /**
     * The stays in a track, in time order. [track] must be sorted by time. [labels] are the
     * session's label spans: no stay may overlap driving.
     */
    fun detect(track: List<TrackPoint>, labels: List<LabelSpan> = emptyList()): List<StayPoint> {
        val fixes = usableFixes(track)
        val driving = labels.filter { it.label == Label.DRIVING }
        return merge(steadySpans(runningCenters(fixes), driving)).map { summarize(fixes, it) }
    }

    // Step 1, the running center: the average of the fixes from the last 60 s, which moves only
    // when you do. The window is in time, not fixes; the price is about 30 s of lag.
    private fun runningCenters(fixes: List<TrackPoint>): List<Center> {
        val centers = mutableListOf<Center>()
        var oldest = 0
        var latitudeSum = 0.0
        var longitudeSum = 0.0
        for ((index, fix) in fixes.withIndex()) {
            latitudeSum += fix.latitude
            longitudeSum += fix.longitude
            // Drop fixes that have fallen out of the window.
            while (fixes[oldest].timestampNanos <= fix.timestampNanos - StaySettings.WINDOW_NANOS) {
                latitudeSum -= fixes[oldest].latitude
                longitudeSum -= fixes[oldest].longitude
                oldest++
            }
            // Warm-up: wait until a full window of time has passed.
            if (fix.timestampNanos - fixes[0].timestampNanos < StaySettings.WINDOW_NANOS) continue
            val count = index - oldest + 1
            centers.add(Center(fix.timestampNanos, latitudeSum / count, longitudeSum / count))
        }
        return centers
    }

    // Step 2, the stay test: over 2 minutes every center stays within 30 m of the first. No part
    // of the span (including the 60 s averaged into its first center) may overlap a driving
    // label, so a long red light is not a stay. Without labels the 2-minute test alone decides.
    private fun steadySpans(centers: List<Center>, driving: List<LabelSpan>): List<LongRange> {
        val spans = mutableListOf<LongRange>()
        var start = 0
        for (end in centers.indices) {
            val latestStart = centers[end].timeNanos - StaySettings.SPAN_NANOS
            // The span starts at the latest center that is at least 4 minutes old.
            while (start + 1 < end && centers[start + 1].timeNanos <= latestStart) start++
            if (centers[start].timeNanos > latestStart) continue
            val reference = centers[start]
            val leadIn = reference.timeNanos - StaySettings.WINDOW_NANOS
            if (driving.any { overlaps(it, leadIn, centers[end].timeNanos) }) continue
            val steady = (start..end).all { i ->
                Geo.metersBetween(
                    reference.latitude, reference.longitude,
                    centers[i].latitude, centers[i].longitude,
                ) <= StaySettings.MAX_SHIFT_M
            }
            if (steady) spans.add(reference.timeNanos..centers[end].timeNanos)
        }
        return spans
    }

    /** Whether a label span (open to the end of time if it never ended) touches from..to. */
    private fun overlaps(span: LabelSpan, from: Long, to: Long): Boolean =
        span.startNanos < to && (span.endNanos ?: Long.MAX_VALUE) > from

    /** Joins spans that overlap in time into single stays. Expects them in start order. */
    private fun merge(spans: List<LongRange>): List<LongRange> {
        val merged = mutableListOf<LongRange>()
        for (span in spans) {
            val previous = merged.lastOrNull()
            if (previous != null && span.first <= previous.last) {
                merged[merged.lastIndex] = previous.first..maxOf(previous.last, span.last)
            } else {
                merged.add(span)
            }
        }
        return merged
    }
}


/** The fixes accurate enough to place a stay. */
internal fun usableFixes(track: List<TrackPoint>): List<TrackPoint> =
    track.filter { (it.accuracyM ?: 0f) <= StaySettings.WORST_ACCURACY_M }

/** A stay over [span], placed at the average of its fixes. The span must contain one. */
internal fun summarize(fixes: List<TrackPoint>, span: LongRange): StayPoint {
    val during = fixes.filter { it.timestampNanos in span }
    return StayPoint(
        startNanos = span.first,
        endNanos = span.last,
        latitude = during.map { it.latitude }.average(),
        longitude = during.map { it.longitude }.average(),
    )
}

/** Whether a position is close enough to a stay's center to count as still there. */
internal fun StayPoint.isNear(latitude: Double, longitude: Double): Boolean =
    Geo.metersBetween(this.latitude, this.longitude, latitude, longitude) <=
        StaySettings.MAX_SHIFT_M


/**
 * Trips are the movement between stays: the fixes outside every stay, grouped by how many
 * stays came before them. [stays] must be in time order.
 */
fun splitIntoTrips(track: List<TrackPoint>, stays: List<StayPoint>): List<List<TrackPoint>> =
    track
        .filter { fix -> stays.none { fix.timestampNanos in it.startNanos..it.endNanos } }
        .groupBy { fix -> stays.count { it.endNanos < fix.timestampNanos } }
        // The key is the number of stays before the group, so its neighbors are the stays
        // just before and just after that position in the list.
        .filterNot { (staysBefore, fixes) ->
            val neighbors = listOfNotNull(
                stays.getOrNull(staysBefore - 1), stays.getOrNull(staysBefore),
            )
            neighbors.any { neverLeft(it, fixes) }
        }
        .values.toList()

// Fixes outside a stay are only a trip if one gets more than 30 m from a neighboring stay
// (otherwise the detector's 60 s warm-up would show as a trip).
private fun neverLeft(stay: StayPoint, fixes: List<TrackPoint>): Boolean =
    fixes.all { stay.isNear(it.latitude, it.longitude) }
