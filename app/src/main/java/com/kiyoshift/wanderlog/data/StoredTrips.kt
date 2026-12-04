package com.kiyoshift.wanderlog.data

import com.kiyoshift.wanderlog.analysis.StayPoint
import com.kiyoshift.wanderlog.logging.Label
import java.io.File

/**
 * A session kept as trips and stays instead of raw fixes. Experimental: only the made-up
 * month of toy data uses it for now. Later, raw fixes could be turned into this form after a
 * few days, which keeps a long history small. Trips are vertex lines; stays are given, not
 * detected; the labels come from each vertex's mode.
 */
class StoredSession(
    val trips: List<List<TrackPoint>>,
    val stays: List<StayPoint>,
    val labels: List<LabelSpan>,
)

/**
 * Reads sessions stored as trips.csv (schema_version, timestamp_ns, trip, lat, lon, mode: the
 * mode of the segment starting at that vertex) and stays.csv (schema_version, start_ns,
 * end_ns, lat, lon, place). No Android imports, so it can be unit tested on the PC.
 */
object StoredTrips {
    const val TRIPS_FILE = "trips.csv"
    const val STAYS_FILE = "stays.csv"

    fun isStored(sessionDir: File): Boolean = File(sessionDir, TRIPS_FILE).isFile

    fun read(sessionDir: File): StoredSession {
        val vertices = SessionReader.readRows(File(sessionDir, TRIPS_FILE)).mapNotNull { row ->
            Vertex(
                trip = row["trip"]?.toIntOrNull() ?: return@mapNotNull null,
                point = TrackPoint(
                    timestampNanos = row["timestamp_ns"]?.toLongOrNull() ?: return@mapNotNull null,
                    latitude = row["lat"]?.toDoubleOrNull() ?: return@mapNotNull null,
                    longitude = row["lon"]?.toDoubleOrNull() ?: return@mapNotNull null,
                    accuracyM = null,
                    speedMps = null,
                ),
                mode = Label.entries.find { it.csvName == row["mode"] },
            )
        }
        val trips = vertices.groupBy { it.trip }.toSortedMap().values
            .map { trip -> trip.sortedBy { it.point.timestampNanos } }
        val stays = SessionReader.readRows(File(sessionDir, STAYS_FILE)).mapNotNull { row ->
            StayPoint(
                startNanos = row["start_ns"]?.toLongOrNull() ?: return@mapNotNull null,
                endNanos = row["end_ns"]?.toLongOrNull() ?: return@mapNotNull null,
                latitude = row["lat"]?.toDoubleOrNull() ?: return@mapNotNull null,
                longitude = row["lon"]?.toDoubleOrNull() ?: return@mapNotNull null,
            )
        }.sortedBy { it.startNanos }
        return StoredSession(
            trips = trips.map { trip -> trip.map { it.point } },
            stays = stays,
            labels = trips.flatMap { labelSpans(it) },
        )
    }

    private class Vertex(val trip: Int, val point: TrackPoint, val mode: Label?)

    // Each run of vertices with one mode becomes one label interval, read like any other labels.
    private fun labelSpans(trip: List<Vertex>): List<LabelSpan> {
        val spans = mutableListOf<LabelSpan>()
        var runStart = 0
        for (i in 1..trip.size) {
            if (i < trip.size && trip[i].mode == trip[runStart].mode) continue
            val mode = trip[runStart].mode
            if (mode != null) {
                val end = trip.getOrNull(i)?.point?.timestampNanos ?: trip.last().point.timestampNanos
                spans.add(LabelSpan(mode, trip[runStart].point.timestampNanos, end))
            }
            runStart = i
        }
        return spans
    }
}
