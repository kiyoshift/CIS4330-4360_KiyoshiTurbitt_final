package com.kiyoshift.wanderlog.data

import com.kiyoshift.wanderlog.logging.CsvFile
import com.kiyoshift.wanderlog.logging.Label
import com.kiyoshift.wanderlog.logging.LabelEvent
import java.io.File

/** One GPS fix of a recorded session. Null values were not measured. */
data class TrackPoint(
    val timestampNanos: Long,
    val latitude: Double,
    val longitude: Double,
    val accuracyM: Float?,
    val speedMps: Float?,
)

/**
 * Turns a session's timestamps (elapsedRealtimeNanos, which count from the phone's boot) into
 * wall-clock time, from the pair of readings meta.json holds for the session's start.
 */
data class SessionClock(val startWallMs: Long, val startElapsedNanos: Long) {
    fun wallMs(elapsedNanos: Long): Long = startWallMs + (elapsedNanos - startElapsedNanos) / 1_000_000
}

/** One label and the time it covers. [endNanos] is null if no END was recorded. */
data class LabelSpan(val label: Label, val startNanos: Long, val endNanos: Long?)

/** Reads recorded sessions back. No Android imports, so it can be unit tested on the PC. */
object SessionReader {
    /** Session folders that contain GPS data or stored trips, newest first. */
    fun listSessions(sessionsDir: File): List<File> =
        sessionsDir.listFiles { folder ->
            File(folder, CsvFile.GPS.fileName).isFile || StoredTrips.isStored(folder)
        }
            ?.sortedByDescending { it.name }
            ?: emptyList()

    /** The data rows of a CSV file, each as a map from column name to text. */
    fun readRows(file: File): List<Map<String, String>> {
        if (!file.isFile) return emptyList()
        // The last piece after splitting is empty or a line cut off by a killed app: dropped.
        val lines = file.readText().split('\n').dropLast(1).map { it.trimEnd('\r') }
        val header = lines.firstOrNull()?.split(',') ?: return emptyList()
        return lines.drop(1)
            .map { it.split(',') }
            .filter { it.size == header.size }
            .map { header.zip(it).toMap() }
    }

    /** The GPS fixes of a session in time order. Rows without a usable position are skipped. */
    fun readTrack(sessionDir: File): List<TrackPoint> =
        readRows(File(sessionDir, CsvFile.GPS.fileName))
            .mapNotNull { row -> toTrackPoint(row) }
            .sortedBy { it.timestampNanos }

    /** The labels of a session in time order, each START paired with its END. */
    fun readLabels(sessionDir: File): List<LabelSpan> {
        val spans = mutableListOf<LabelSpan>()
        // Rows were written in time order, and only one label is active at a time.
        for (row in readRows(File(sessionDir, CsvFile.LABELS.fileName))) {
            val time = row["timestamp_ns"]?.toLongOrNull() ?: continue
            val label = Label.entries.find { it.csvName == row["label"] } ?: continue
            if (row["event"] == LabelEvent.START.name) {
                spans.add(LabelSpan(label, time, endNanos = null))
            } else if (row["event"] == LabelEvent.END.name) {
                val open = spans.lastOrNull() ?: continue
                if (open.label == label && open.endNanos == null) {
                    spans[spans.lastIndex] = open.copy(endNanos = time)
                }
            }
        }
        return spans
    }

    /** The session's clock from meta.json, or null if it is missing or unreadable. */
    fun readClock(sessionDir: File): SessionClock? {
        val meta = File(sessionDir, META_FILE)
        if (!meta.isFile) return null
        val text = meta.readText()
        // meta.json is flat and written by the app, so two number fields are found directly
        // instead of adding a JSON library (Android's own one is missing in PC unit tests).
        fun number(key: String): Long? =
            Regex(""""$key"\s*:\s*(-?\d+)""").find(text)?.groupValues?.get(1)?.toLongOrNull()
        return SessionClock(
            startWallMs = number("start_wall_clock_ms") ?: return null,
            startElapsedNanos = number("start_elapsed_realtime_ns") ?: return null,
        )
    }

    private const val META_FILE = "meta.json"

    private fun toTrackPoint(row: Map<String, String>): TrackPoint? {
        return TrackPoint(
            timestampNanos = row["timestamp_ns"]?.toLongOrNull() ?: return null,
            latitude = row["lat"]?.toDoubleOrNull() ?: return null,
            longitude = row["lon"]?.toDoubleOrNull() ?: return null,
            accuracyM = row["accuracy_m"]?.toFloatOrNull(),
            speedMps = row["speed_mps"]?.toFloatOrNull(),
        )
    }
}
