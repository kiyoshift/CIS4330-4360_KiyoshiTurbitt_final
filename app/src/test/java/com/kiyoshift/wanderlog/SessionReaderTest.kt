package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.data.LabelSpan
import com.kiyoshift.wanderlog.data.SessionClock
import com.kiyoshift.wanderlog.data.SessionReader
import com.kiyoshift.wanderlog.data.TrackPoint
import com.kiyoshift.wanderlog.logging.Label
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SessionReaderTest {
    // A temporary folder that JUnit deletes after each test.
    @get:Rule
    val folder = TemporaryFolder()

    private val header =
        "schema_version,timestamp_ns,lat,lon,accuracy_m,speed_mps,bearing_deg,altitude_m\n"

    private fun session(name: String, gps: String?): File {
        val dir = folder.newFolder(name)
        if (gps != null) File(dir, "gps.csv").writeText(gps)
        return dir
    }

    @Test
    fun readsPositionsAndLeavesMissingValuesNull() {
        val dir = session("a", header + "1,20,40.5,-74.25,8.0,1.5,,\n1,30,40.6,-74.35,,,,\n")

        assertEquals(
            listOf(
                TrackPoint(20L, 40.5, -74.25, 8.0f, 1.5f),
                TrackPoint(30L, 40.6, -74.35, null, null),
            ),
            SessionReader.readTrack(dir),
        )
    }

    @Test
    fun dropsAnUnfinishedLastLineEvenIfItLooksValid() {
        val dir = session("a", header + "1,20,40.5,-74.25,8.0,1.5,,\n1,30,40.6,-74.3,8.0,1.5,,9")

        assertEquals(listOf(20L), SessionReader.readTrack(dir).map { it.timestampNanos })
    }

    @Test
    fun skipsBrokenRowsAndSortsByTime() {
        val dir = session(
            "a",
            header + "1,30,40.6,-74.3,,,,\n1,25,oops,-74.3,,,,\n1,26,40.6\n1,20,40.5,-74.2,,,,\n",
        )

        assertEquals(listOf(20L, 30L), SessionReader.readTrack(dir).map { it.timestampNanos })
    }

    @Test
    fun aMissingOrEmptyFileHasNoPoints() {
        assertEquals(emptyList<TrackPoint>(), SessionReader.readTrack(session("a", null)))
        assertEquals(emptyList<TrackPoint>(), SessionReader.readTrack(session("b", "")))
    }

    @Test
    fun pairsLabelRowsAndLeavesAnUnfinishedLabelOpen() {
        val dir = session("a", null)
        File(dir, "labels.csv").writeText(
            "schema_version,timestamp_ns,label,event\n" +
                "2,10,still,START\n2,20,still,END\n2,20,walking,START\n",
        )

        assertEquals(
            listOf(LabelSpan(Label.STILL, 10L, 20L), LabelSpan(Label.WALKING, 20L, null)),
            SessionReader.readLabels(dir),
        )
    }

    @Test
    fun readsTheSessionClockFromMeta() {
        val dir = session("a", null)
        assertEquals(null, SessionReader.readClock(dir))
        File(dir, "meta.json").writeText(
            "{\n  \"schema_version\": 2,\n  \"start_wall_clock_ms\": 1000,\n" +
                "  \"start_elapsed_realtime_ns\": 5000000000\n}\n",
        )
        val clock = SessionReader.readClock(dir)
        assertEquals(SessionClock(1000L, 5_000_000_000L), clock)
        assertEquals(3000L, clock!!.wallMs(7_000_000_000L))
    }

    @Test
    fun listsSessionsWithGpsDataNewestFirst() {
        session("20261129_100000", header)
        session("20261130_090000", header)
        session("20261201_080000", null)

        assertEquals(
            listOf("20261130_090000", "20261129_100000"),
            SessionReader.listSessions(folder.root).map { it.name },
        )
    }
}
