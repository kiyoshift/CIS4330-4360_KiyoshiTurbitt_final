package com.kiyoshift.wanderlog.analysis

import com.kiyoshift.wanderlog.data.LabelSpan
import com.kiyoshift.wanderlog.data.TrackPoint
import com.kiyoshift.wanderlog.logging.Label

// Stops that come from transport-mode labels. No Android imports, so this can be unit tested
// on the PC. The labels are manual for now; a classifier's output can take their place.

/**
 * The [detected] stays, plus a stop wherever the session begins or ends as "still".
 * [track] and [labels] must be sorted by time.
 */
fun addEndStops(
    track: List<TrackPoint>,
    detected: List<StayPoint>,
    labels: List<LabelSpan>,
): List<StayPoint> {
    val fixes = usableFixes(track)
    // Only a session's first and last labels make a stop, however short: they mark where a
    // recording began and ended, which the detector misses because it needs minutes of data.
    return listOfNotNull(labels.firstOrNull(), labels.lastOrNull())
        .distinct()
        .filter { it.label == Label.STILL }
        .mapNotNull { stopDuring(fixes, it) }
        // `fold` adds the stops one at a time, each to the result of the one before.
        .fold(detected) { stays, stop -> addStop(fixes, stays, stop) }
}

/**
 * Makes a new stop lasting as long as the label, placed at the average of the usable fixes
 * during it. Null if there are none.
 */
private fun stopDuring(fixes: List<TrackPoint>, label: LabelSpan): StayPoint? {
    // A session that was killed has no END, so the label lasts until the last fix.
    val end = label.endNanos ?: fixes.lastOrNull()?.timestampNanos ?: return null
    val span = label.startNanos..end
    if (fixes.none { it.timestampNanos in span }) return null
    return summarize(fixes, span)
}

/** Adds [stop], combining it with any stay that is part of the same visit. */
private fun addStop(
    fixes: List<TrackPoint>,
    stays: List<StayPoint>,
    stop: StayPoint,
): List<StayPoint> {
    val visit = stays.filter { isSameVisit(fixes, it, stop) } + stop
    val span = visit.minOf { it.startNanos }..visit.maxOf { it.endNanos }
    val others = stays.filter { it.endNanos < span.first || it.startNanos > span.last }
    return (others + summarize(fixes, span)).sortedBy { it.startNanos }
}

// Two stops are one visit if they overlap in time, or if their centers are within 30 m and
// no fix between them gets more than 30 m from both.
private fun isSameVisit(fixes: List<TrackPoint>, a: StayPoint, b: StayPoint): Boolean {
    val earlier = if (a.startNanos <= b.startNanos) a else b
    val later = if (earlier == a) b else a
    if (later.startNanos <= earlier.endNanos) return true
    if (!a.isNear(b.latitude, b.longitude)) return false
    return fixes
        .filter { it.timestampNanos in earlier.endNanos..later.startNanos }
        .all { a.isNear(it.latitude, it.longitude) || b.isNear(it.latitude, it.longitude) }
}
