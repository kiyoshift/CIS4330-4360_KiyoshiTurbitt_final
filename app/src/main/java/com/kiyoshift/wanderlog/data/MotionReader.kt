package com.kiyoshift.wanderlog.data

import java.io.File
import java.io.RandomAccessFile

/** One accelerometer or gyroscope reading. */
data class MotionSample(val timestampNanos: Long, val x: Float, val y: Float, val z: Float)

/**
 * Reads `accel.csv` and `gyro.csv` back. No Android imports, so it can run on the PC.
 * These files hold about 50 rows a second, so they are read line by line instead of through
 * [SessionReader.readRows], which would build a map for every row.
 */
object MotionReader {
    /** The readings in a motion file, in time order. A missing file gives none. */
    fun read(file: File): List<MotionSample> {
        if (!file.isFile || file.length() == 0L) return emptyList()
        val samples = ArrayList<MotionSample>()
        // Same rule as SessionReader.readRows: a last line without a newline was cut off by
        // a killed app and is dropped, even if it looks complete.
        val lastLineComplete = endsWithNewline(file)
        file.bufferedReader().use { reader ->
            reader.readLine() // header
            var line = reader.readLine()
            while (line != null) {
                val next = reader.readLine()
                if (next != null || lastLineComplete) parse(line)?.let { samples.add(it) }
                line = next
            }
        }
        // Sensor events arrive in order, so this is normally already sorted.
        samples.sortBy { it.timestampNanos }
        return samples
    }

    private fun endsWithNewline(file: File): Boolean =
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(raf.length() - 1)
            raf.read() == '\n'.code
        }

    /** A row is schema_version,timestamp_ns,x,y,z; anything unreadable is skipped. */
    private fun parse(line: String): MotionSample? {
        val parts = line.trimEnd('\r').split(',')
        if (parts.size != 5) return null
        return MotionSample(
            timestampNanos = parts[1].toLongOrNull() ?: return null,
            x = parts[2].toFloatOrNull() ?: return null,
            y = parts[3].toFloatOrNull() ?: return null,
            z = parts[4].toFloatOrNull() ?: return null,
        )
    }
}
