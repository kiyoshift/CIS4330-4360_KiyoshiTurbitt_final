package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.ModeSmoother
import com.kiyoshift.wanderlog.analysis.TimedMode
import com.kiyoshift.wanderlog.analysis.TransportTree
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Not a regular test: checks the generated [TransportTree] and [ModeSmoother] against the
 * Python training on real data. After `training/train.py` has written predictions.csv into
 * every session, this reads each session's frames.csv, predicts and smooths every frame in
 * Kotlin and requires the same answer for every frame. Skipped unless a folder is given:
 *
 *   .\gradlew :app:testDebugUnitTest --tests "*CheckTree*" --rerun "-Psessions=C:/path/to/sessions"
 */
class CheckTree {
    @Test
    fun kotlinTreeAgreesWithPython() {
        val path = System.getProperty("wanderlog.sessions")
        assumeTrue("No sessions folder given; skipped", !path.isNullOrBlank())
        var checked = 0
        for (session in File(path!!).listFiles().orEmpty().sorted()) {
            val frames = File(session, "frames.csv")
            val expected = File(session, "predictions.csv")
            if (!frames.isFile || !expected.isFile) continue
            val rows = frames.readLines().filter { it.isNotBlank() }
            val names = rows.first().split(",")
            val header = expected.readLines().first().split(",")
            val predictions = expected.readLines().drop(1).map { line -> header.zip(line.split(",")).toMap() }
            val featureRows = rows.drop(1).map { line ->
                names.zip(line.split(",").map { it.toDouble() }).toMap()
            }.filter { !it.getValue("end_ns").isNaN() }
            assertEquals("${session.name}: frame count", predictions.size, featureRows.size)
            val accelOnly = featureRows.map { TimedMode(it.getValue("timestamp_ns").toLong(), TransportTree.accelOnly(it)) }
            val smoothed = ModeSmoother.smooth(accelOnly)
            featureRows.indices.forEach { i ->
                val row = predictions[i]
                assertEquals("${session.name} accel only", row.getValue("accel_only"), accelOnly[i].mode.csvName)
                assertEquals("${session.name} smoothed", row.getValue("accel_smoothed"), smoothed[i].mode.csvName)
                if (row.getValue("with_gyro").isNotEmpty()) {
                    assertEquals("${session.name} with gyro", row.getValue("with_gyro"), TransportTree.withGyro(featureRows[i]).csvName)
                }
                checked++
            }
        }
        assumeTrue("No predictions.csv found; run training/train.py first", checked > 0)
        println("Kotlin and Python agree on all $checked frames")
    }
}
