package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.logging.CsvFile
import com.kiyoshift.wanderlog.logging.CsvRows
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class CsvRowsTest {
    @Test
    fun xyzRowHasVersionTimestampAndValues() {
        val row = CsvRows.xyz(123_456_789_012L, 0.5f, -9.81f, 0f)

        assertEquals("2,123456789012,0.5,-9.81,0.0", row)
    }

    @Test
    fun xyzRowHasOneValuePerHeaderColumn() {
        val columns = CsvRows.xyz(1L, 1f, 2f, 3f).split(",").size

        assertEquals(CsvFile.ACCEL.header.split(",").size, columns)
        assertEquals(CsvFile.GYRO.header.split(",").size, columns)
    }

    @Test
    fun gpsRowHasAllValuesInHeaderOrder() {
        val row = CsvRows.gps(5L, 40.5, -74.25, 8f, 1.5f, 90f, 12.5)

        assertEquals("2,5,40.5,-74.25,8.0,1.5,90.0,12.5", row)
        assertEquals(CsvFile.GPS.header.split(",").size, row.split(",").size)
    }

    @Test
    fun gpsRowLeavesMissingValuesEmpty() {
        val row = CsvRows.gps(5L, 40.5, -74.25, 8f, null, null, null)

        assertEquals("2,5,40.5,-74.25,8.0,,,", row)
    }

    @Test
    fun screenRowSaysOnOrOff() {
        assertEquals("2,5,ON", CsvRows.screen(5L, true))
        assertEquals("2,6,OFF", CsvRows.screen(6L, false))
        assertEquals(CsvFile.SCREEN.header.split(",").size, CsvRows.screen(5L, true).split(",").size)
    }

    @Test
    fun activityRowHasNameAndConfidence() {
        val row = CsvRows.activity(5L, "IN_VEHICLE", 87)

        assertEquals("2,5,IN_VEHICLE,87", row)
        assertEquals(CsvFile.ACTIVITY.header.split(",").size, row.split(",").size)
    }

    @Test
    fun placementRowHasTheChosenPlacement() {
        val row = CsvRows.placement(5L, "car_mount")

        assertEquals("2,5,car_mount", row)
        assertEquals(CsvFile.PLACEMENT.header.split(",").size, row.split(",").size)
    }

    @Test
    fun decimalsUseAPointInACommaLanguage() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)

            assertEquals("2,1,1.5,2.5,3.5", CsvRows.xyz(1L, 1.5f, 2.5f, 3.5f))
        } finally {
            Locale.setDefault(original)
        }
    }
}
