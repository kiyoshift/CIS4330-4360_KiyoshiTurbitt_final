package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.ModeIntervals
import com.kiyoshift.wanderlog.analysis.TimedMode
import com.kiyoshift.wanderlog.data.LabelSpan
import com.kiyoshift.wanderlog.data.PredictedModes
import com.kiyoshift.wanderlog.data.TextCache
import com.kiyoshift.wanderlog.logging.Label.DRIVING
import com.kiyoshift.wanderlog.logging.Label.STILL
import com.kiyoshift.wanderlog.logging.Label.WALKING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ModeIntervalsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val s = 1_000_000_000L

    @Test
    fun eachFrameStandsForItsMiddleTwoSeconds() {
        val frames = listOf(TimedMode(0, STILL), TimedMode(2 * s, STILL), TimedMode(4 * s, WALKING))
        assertEquals(
            listOf(LabelSpan(STILL, 1 * s, 5 * s), LabelSpan(WALKING, 5 * s, 7 * s)),
            ModeIntervals.of(frames),
        )
    }

    @Test
    fun aHoleEndsAnInterval() {
        val frames = listOf(TimedMode(0, DRIVING), TimedMode(30 * s, DRIVING))
        assertEquals(
            listOf(LabelSpan(DRIVING, 1 * s, 3 * s), LabelSpan(DRIVING, 31 * s, 33 * s)),
            ModeIntervals.of(frames),
        )
    }

    @Test
    fun aSessionIsPredictedOnceThenReadFromTheCache() {
        // 20 s of a phone lying still at 100 Hz.
        val session = folder.newFolder("20261203_200000")
        File(session, "accel.csv").writeText(
            "schema_version,timestamp_ns,x,y,z\n" +
                (0 until 2_000).joinToString("") { "2,${it * 10_000_000L},0.0,0.0,9.81\n" },
        )
        val cache = TextCache(folder.newFolder("cache"))
        val first = PredictedModes.read(session, cache)
        assertTrue(first.isNotEmpty())
        assertTrue(File(folder.root, "cache/modes-20261203_200000.txt").isFile)
        assertEquals(first, PredictedModes.read(session, cache))
    }

    @Test
    fun aSessionWithoutMotionDataHasNoPredictions() {
        assertEquals(emptyList<LabelSpan>(), PredictedModes.read(folder.newFolder("stored"), TextCache(folder.newFolder("c"))))
    }
}
