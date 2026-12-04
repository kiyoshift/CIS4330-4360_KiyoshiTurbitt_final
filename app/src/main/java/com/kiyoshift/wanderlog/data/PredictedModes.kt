package com.kiyoshift.wanderlog.data

import com.kiyoshift.wanderlog.analysis.ModeIntervals
import com.kiyoshift.wanderlog.analysis.ModeSmoother
import com.kiyoshift.wanderlog.analysis.MotionFrames
import com.kiyoshift.wanderlog.analysis.TimedMode
import com.kiyoshift.wanderlog.analysis.TransportTree
import com.kiyoshift.wanderlog.logging.CsvFile
import com.kiyoshift.wanderlog.logging.Label
import java.io.File

/**
 * The classifier's modes for one recorded session, as intervals like the manual labels:
 * accelerometer -> frames -> decision tree -> smoothing -> intervals. No Android imports.
 */
object PredictedModes {
    /**
     * The predicted intervals of [session], from [cache] if nothing changed since they were
     * made. Empty for a session without accelerometer data (such as a stored one).
     *
     * Uses the accelerometer-only tree (the gyroscope did not help, and some phones lack one).
     * Saved predictions are redone when the accelerometer file grows or the tree is retrained
     * ([TransportTree.VERSION]).
     */
    // One session at a time: the trip and fog threads may ask for the same session at once,
    // and the second then finds the first one's saved result instead of redoing it.
    @Synchronized
    fun read(session: File, cache: TextCache): List<LabelSpan> {
        val accel = File(session, CsvFile.ACCEL.fileName)
        if (!accel.isFile) return emptyList()
        val name = "modes-${session.name}.txt"
        val key = "${TransportTree.VERSION};${accel.length()}"
        cache.read(name, key)?.let { lines -> return lines.mapNotNull(::parse) }
        // No gyroscope data is passed in: the accel-only tree does not need it.
        val frames = MotionFrames.frames(MotionReader.read(accel), emptyList())
        val modes = frames.map { TimedMode(it.startNanos, TransportTree.accelOnly(it.features)) }
        val spans = ModeIntervals.of(ModeSmoother.smooth(modes))
        cache.write(name, key, spans.map { "${it.label.csvName},${it.startNanos},${it.endNanos}" })
        return spans
    }

    private fun parse(line: String): LabelSpan? {
        val parts = line.split(",")
        val label = Label.entries.find { it.csvName == parts.getOrNull(0) } ?: return null
        val start = parts.getOrNull(1)?.toLongOrNull() ?: return null
        return LabelSpan(label, start, parts.getOrNull(2)?.toLongOrNull())
    }
}
