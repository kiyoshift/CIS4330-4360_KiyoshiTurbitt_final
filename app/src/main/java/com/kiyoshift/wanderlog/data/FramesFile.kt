package com.kiyoshift.wanderlog.data

import com.kiyoshift.wanderlog.analysis.Frame
import com.kiyoshift.wanderlog.logging.CsvFile
import java.io.File

/**
 * Writes frames.csv, the features the Python training reads. No Android imports.
 *
 * Layout: `schema_version,timestamp_ns,end_ns,<feature names...>`, one row per frame, where
 * timestamp_ns is the frame's start. Frames carry no labels: Python takes them from
 * labels.csv, so a corrected label never needs the features recomputed.
 */
object FramesFile {
    const val FILE_NAME = "frames.csv"

    /** Version of this file's layout and features; raise it when either changes. */
    const val SCHEMA_VERSION = 3

    /** Writes [frames] to [file], replacing it. All frames must have the same feature names. */
    fun write(file: File, frames: List<Frame>) {
        val names = frames.firstOrNull()?.features?.keys?.toList() ?: emptyList()
        require(frames.all { it.features.keys.toList() == names }) {
            "Every frame needs the same feature names in the same order"
        }
        file.bufferedWriter().use { out ->
            out.write((listOf("schema_version", "timestamp_ns", "end_ns") + names).joinToString(","))
            out.write("\n")
            for (frame in frames) {
                // A string template always writes decimals with a point, whatever the language.
                val values = names.map { frame.features.getValue(it).toString() }
                out.write(
                    (listOf("$SCHEMA_VERSION", "${frame.startNanos}", "${frame.endNanos}") + values)
                        .joinToString(","),
                )
                out.write("\n")
            }
        }
    }

    /**
     * Writes frames.csv into every recorded session under [sessionsDir] that has motion data,
     * using [computeFrames] (normally `MotionFrames::frames`). Toy sessions have none and are
     * skipped. Returns how many frames each session got, by folder name.
     */
    fun exportAll(
        sessionsDir: File,
        computeFrames: (List<MotionSample>, List<MotionSample>) -> List<Frame>,
    ): Map<String, Int> {
        val counts = sortedMapOf<String, Int>()
        val folders = sessionsDir.listFiles { f -> File(f, CsvFile.ACCEL.fileName).isFile }
            ?: return counts
        for (folder in folders.sortedBy { it.name }) {
            val accel = MotionReader.read(File(folder, CsvFile.ACCEL.fileName))
            val gyro = MotionReader.read(File(folder, CsvFile.GYRO.fileName))
            val frames = computeFrames(accel, gyro)
            write(File(folder, FILE_NAME), frames)
            counts[folder.name] = frames.size
        }
        return counts
    }
}
