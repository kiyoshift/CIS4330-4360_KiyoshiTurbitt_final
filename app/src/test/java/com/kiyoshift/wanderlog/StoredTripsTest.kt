package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.data.LabelSpan
import com.kiyoshift.wanderlog.data.SessionReader
import com.kiyoshift.wanderlog.data.StoredTrips
import com.kiyoshift.wanderlog.logging.Label
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StoredTripsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun session(trips: String, stays: String): File {
        val dir = folder.newFolder("toy_stored")
        File(dir, StoredTrips.TRIPS_FILE).writeText("schema_version,timestamp_ns,trip,lat,lon,mode\n$trips")
        File(dir, StoredTrips.STAYS_FILE).writeText("schema_version,start_ns,end_ns,lat,lon,place\n$stays")
        return dir
    }

    @Test
    fun groupsVerticesIntoTripsAndReadsStays() {
        val dir = session(
            trips = "2,100,0,40.0,-75.0,walking\n2,200,0,40.001,-75.0,walking\n" +
                "2,900,1,40.001,-75.0,walking\n2,1000,1,40.002,-75.0,walking\n",
            stays = "2,0,100,40.0,-75.0,Home\n2,200,900,40.001,-75.0,Cafe\n",
        )
        val stored = StoredTrips.read(dir)
        assertEquals(listOf(2, 2), stored.trips.map { it.size })
        assertEquals(listOf(0L, 200L), stored.stays.map { it.startNanos })
    }

    @Test
    fun eachRunOfOneModeBecomesALabelInterval() {
        // Walk to the car, drive, walk from the car: three intervals that meet end to start.
        val dir = session(
            trips = "2,0,0,40.0,-75.0,walking\n2,60,0,40.0,-75.001,driving\n" +
                "2,120,0,40.0,-75.01,driving\n2,180,0,40.0,-75.02,walking\n2,240,0,40.0,-75.021,walking\n",
            stays = "",
        )
        assertEquals(
            listOf(
                LabelSpan(Label.WALKING, 0, 60),
                LabelSpan(Label.DRIVING, 60, 180),
                LabelSpan(Label.WALKING, 180, 240),
            ),
            StoredTrips.read(dir).labels,
        )
    }

    @Test
    fun storedSessionsAreListedNextToRecordedOnes() {
        val dir = session(trips = "2,0,0,40.0,-75.0,walking\n", stays = "")
        assertTrue(StoredTrips.isStored(dir))
        assertEquals(listOf(dir), SessionReader.listSessions(dir.parentFile!!))
    }
}
