package com.kiyoshift.wanderlog.analysis

import com.kiyoshift.wanderlog.data.LabelSpan
import com.kiyoshift.wanderlog.data.TrackPoint
import com.kiyoshift.wanderlog.logging.Label

/**
 * The transport mode at a moment, read from label intervals. Today the intervals are the
 * manual labels; later the classifier's predictions arrive in the same form, so callers do
 * not change. No Android imports, so it can be unit tested on the PC.
 */
fun modeAt(labels: List<LabelSpan>, timeNanos: Long): Label? =
    // At a switch the END and START share one timestamp; the new label applies from then.
    labels.lastOrNull { span ->
        span.startNanos <= timeNanos && (span.endNanos == null || timeNanos < span.endNanos)
    }?.label

/** True for walking and still, which the map draws as on foot; false for driving or no label. */
fun isOnFoot(mode: Label?): Boolean = mode == Label.WALKING || mode == Label.STILL

/**
 * A trip cut where it changes between on foot and in a vehicle: each piece is a range of fix
 * indices and whether it was on foot.
 * Fixes with no mode count as driving; a still stretch inside a trip counts as on foot.
 * Neighboring pieces share the fix where the mode changes, so their lines join.
 */
fun footPieces(trip: List<TrackPoint>, modes: List<LabelSpan>): List<Pair<IntRange, Boolean>> {
    if (trip.isEmpty()) return emptyList()
    val onFoot = trip.map { isOnFoot(modeAt(modes, it.timestampNanos)) }
    val pieces = ArrayList<Pair<IntRange, Boolean>>()
    var start = 0
    for (i in 1 until trip.size) {
        if (onFoot[i] != onFoot[start]) {
            pieces += (start..i) to onFoot[start]
            start = i
        }
    }
    pieces += (start until trip.size) to onFoot[start]
    return pieces
}
