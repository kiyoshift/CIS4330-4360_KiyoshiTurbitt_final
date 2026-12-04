package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.data.MotionReader
import com.kiyoshift.wanderlog.data.MotionSample
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MotionReaderTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val header = "schema_version,timestamp_ns,x,y,z\n"

    private fun file(text: String): File = folder.newFile().apply { writeText(text) }

    @Test
    fun readsSamplesInTimeOrder() {
        val samples = MotionReader.read(file(header + "2,20,0.5,-1.0,9.8\n2,10,0.0,0.0,9.81\n"))

        assertEquals(
            listOf(MotionSample(10L, 0f, 0f, 9.81f), MotionSample(20L, 0.5f, -1f, 9.8f)),
            samples,
        )
    }

    @Test
    fun dropsAnUnfinishedLastLineEvenIfItLooksValid() {
        val samples = MotionReader.read(file(header + "2,10,0.0,0.0,9.81\n2,20,0.0,0.0,9.8"))

        assertEquals(listOf(10L), samples.map { it.timestampNanos })
    }

    @Test
    fun skipsBrokenRowsAndAcceptsWindowsLineEnds() {
        val samples = MotionReader.read(
            file(header + "2,10,0.0,0.0,9.81\r\n2,15,oops,0,0\n2,16,1.0\n2,20,1.0,2.0,3.0\n"),
        )

        assertEquals(listOf(10L, 20L), samples.map { it.timestampNanos })
    }

    @Test
    fun aMissingOrEmptyFileHasNoSamples() {
        assertEquals(emptyList<MotionSample>(), MotionReader.read(File(folder.root, "none.csv")))
        assertEquals(emptyList<MotionSample>(), MotionReader.read(file("")))
        assertEquals(emptyList<MotionSample>(), MotionReader.read(file(header)))
    }
}
