package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.Frame
import com.kiyoshift.wanderlog.data.FramesFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FramesFileTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun writesHeaderAndOneRowPerFrame() {
        val file = folder.newFile()
        FramesFile.write(
            file,
            listOf(
                Frame(0L, 3_000L, linkedMapOf("acc_mean" to 9.81, "acc_std" to 0.5)),
                Frame(1_500L, 4_500L, linkedMapOf("acc_mean" to 10.0, "acc_std" to 2.25)),
            ),
        )

        assertEquals(
            "schema_version,timestamp_ns,end_ns,acc_mean,acc_std\n" +
                "${FramesFile.SCHEMA_VERSION},0,3000,9.81,0.5\n" +
                "${FramesFile.SCHEMA_VERSION},1500,4500,10.0,2.25\n",
            file.readText(),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesFramesWithDifferentFeatures() {
        FramesFile.write(
            folder.newFile(),
            listOf(Frame(0L, 1L, mapOf("a" to 1.0)), Frame(1L, 2L, mapOf("b" to 1.0))),
        )
    }

    @Test
    fun exportsEverySessionWithMotionDataAndSkipsTheRest() {
        val recorded = folder.newFolder("20261202_100000")
        File(recorded, "accel.csv").writeText(
            "schema_version,timestamp_ns,x,y,z\n2,10,0,0,9.81\n2,20,0,0,9.81\n",
        )
        val toy = folder.newFolder("toy_meeple_20261101")
        File(toy, "trips.csv").writeText("whatever\n")

        // A stand-in for the real frame code: one frame per accelerometer sample.
        val counts = FramesFile.exportAll(folder.root) { accel, gyro ->
            accel.map { Frame(it.timestampNanos, it.timestampNanos + 1, mapOf("gyro_n" to gyro.size.toDouble())) }
        }

        assertEquals(mapOf("20261202_100000" to 2), counts)
        assertEquals(3, File(recorded, FramesFile.FILE_NAME).readLines().size)
        assertFalse(File(toy, FramesFile.FILE_NAME).exists())
    }
}
