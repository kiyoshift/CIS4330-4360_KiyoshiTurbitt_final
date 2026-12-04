package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.ModeIntervals
import com.kiyoshift.wanderlog.analysis.ModeSmoother
import com.kiyoshift.wanderlog.analysis.SamplingReplay
import com.kiyoshift.wanderlog.analysis.SamplingSettings
import com.kiyoshift.wanderlog.analysis.StayPointDetector
import com.kiyoshift.wanderlog.analysis.TurnSetup
import com.kiyoshift.wanderlog.analysis.TurnSignal
import com.kiyoshift.wanderlog.data.MotionReader
import com.kiyoshift.wanderlog.data.SessionReader
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Not a test: replays every recorded session through the GPS sampling policies and writes
 * training/results/sampling.csv (counts and distances only, no positions), for
 * training/sampling_report.py. Skipped unless a folder is given:
 *
 *   .\gradlew :app:testDebugUnitTest --tests "*ReplaySampling*" --rerun "-Psessions=C:/path/to/sessions"
 */
class ReplaySampling {
    private val second = SamplingSettings.SECOND
    private companion object { const val HINDSIGHT = "hindsight:" }

    /** Every policy compared: name, settings, turn setup. */
    private val policies: List<Triple<String, SamplingSettings, TurnSetup?>> =
        listOf(5L, 10L, 20L, 30L).map { Triple("fixed ${it} s", SamplingSettings.fixed(it * second), null) } +
            Triple("mode only", SamplingSettings(useTurns = false), null) +
            // The mode rules alone, with other driving gaps: a fair benchmark at equal fix counts.
            listOf(5L, 10L, 15L).map {
                Triple("mode only (drive ${it} s)", SamplingSettings(drivingMaxGapNanos = it * second, useTurns = false), null)
            } +
            listOf(15.0, 30.0, 45.0, 60.0).map { Triple("mode + yaw ${it.toInt()} deg", SamplingSettings(), TurnSetup(TurnSignal.YAW, it)) } +
            listOf(30.0, 60.0, 90.0, 120.0).map { Triple("mode + magnitude ${it.toInt()} deg", SamplingSettings(), TurnSetup(TurnSignal.MAGNITUDE, it)) } +
            // With hindsight: modes after both smoothing steps, which a live phone cannot have.
            // Shows how much the live classifier's mistakes cost.
            Triple("$HINDSIGHT mode only", SamplingSettings(useTurns = false), null) +
            Triple("$HINDSIGHT mode + yaw 30 deg", SamplingSettings(), TurnSetup(TurnSignal.YAW, 30.0))

    private class Totals {
        val errors = HashMap<String, MutableList<Double>>() // by mode, and "all"
        val kept = HashMap<String, Int>()
        var stays = 0
        var staysFound = 0
        var staysExtra = 0
    }

    @Test
    fun replay() {
        val path = System.getProperty("wanderlog.sessions")
        assumeTrue("No sessions folder given; skipped", !path.isNullOrBlank())
        val totals = policies.associate { it.first to Totals() }
        for (session in File(path!!).listFiles().orEmpty().sorted()) {
            val accelFile = File(session, "accel.csv")
            val gyroFile = File(session, "gyro.csv")
            if (!accelFile.isFile || !gyroFile.isFile) continue
            val track = SessionReader.readTrack(session)
            if (track.size < 60) continue
            val accel = MotionReader.read(accelFile)
            val gyro = MotionReader.read(gyroFile)
            val live = SamplingReplay.liveModes(accel)
            // Modes for splitting the results and for the stay rule: manual labels where the
            // session has them, else the classifier's (fully smoothed), as on the map.
            val manual = SessionReader.readLabels(session)
            val spans = manual.ifEmpty { ModeIntervals.of(ModeSmoother.bridge(live)) }
            val modeOfFix = SamplingReplay.modeAt(track, spans).map { it?.csvName ?: "unknown" }
            val fullStays = StayPointDetector.detect(track, spans)
            println("${session.name}: ${track.size} fixes, ${fullStays.size} stays")
            val hindsight = ModeSmoother.bridge(live)
            for ((name, settings, turns) in policies) {
                val modes = if (name.startsWith(HINDSIGHT)) hindsight else live
                val kept = SamplingReplay.keptFixes(track, accel, gyro, modes, settings, turns)
                val keptTimes = kept.map { it.timestampNanos }.toHashSet()
                val errors = SamplingReplay.pathErrors(track, kept)
                val t = totals.getValue(name)
                errors.forEachIndexed { i, e ->
                    for (mode in listOf(modeOfFix[i], "all")) {
                        t.errors.getOrPut(mode) { ArrayList() }.add(e)
                        if (track[i].timestampNanos in keptTimes) t.kept[mode] = (t.kept[mode] ?: 0) + 1
                    }
                }
                val (found, extra) = SamplingReplay.stayMatch(fullStays, StayPointDetector.detect(kept, spans))
                t.stays += fullStays.size
                t.staysFound += found
                t.staysExtra += extra
            }
        }
        val out = File("../training/results/sampling.csv")
        out.parentFile?.mkdirs()
        out.bufferedWriter().use { w ->
            w.write("policy,mode,fixes,kept,kept_share,err_median_m,err_p90_m,err_p95_m,err_p99_m,err_max_m,stays,stays_found,stays_extra\n")
            for ((name, _, _) in policies) {
                val t = totals.getValue(name)
                for ((mode, errors) in t.errors.toSortedMap()) {
                    val sorted = errors.sorted()
                    fun pct(p: Double) = sorted[((sorted.size - 1) * p).toInt()]
                    val kept = t.kept[mode] ?: 0
                    val stays = if (mode == "all") "${t.stays},${t.staysFound},${t.staysExtra}" else ",,"
                    w.write("$name,$mode,${sorted.size},$kept,${"%.4f".format(kept.toDouble() / sorted.size)}," +
                        "${"%.1f".format(pct(0.5))},${"%.1f".format(pct(0.9))},${"%.1f".format(pct(0.95))},${"%.1f".format(pct(0.99))},${"%.1f".format(sorted.last())},$stays\n")
                }
            }
        }
        println("Wrote ${out.canonicalPath}")
    }
}
