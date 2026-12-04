package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.DatedStay
import com.kiyoshift.wanderlog.analysis.JournalEntry
import com.kiyoshift.wanderlog.analysis.JournalStops
import com.kiyoshift.wanderlog.data.JournalFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class JournalTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun stop(session: String, start: Long, end: Long) = DatedStay(40.0, -75.0, start, end, session)
    private fun entry(created: Long, session: String, start: Long, end: Long, text: String = "note") =
        JournalEntry(created, session, start, end, 40.0, -75.0, text)

    @Test
    fun anEntryGoesToTheStopOfItsSessionThatOverlapsItMost() {
        // The stop moved a little since the note was written (100-200 then, 120-230 now).
        val stops = listOf(stop("a", 0, 110), stop("a", 120, 230), stop("b", 100, 200))
        assertEquals(stops[1], JournalStops.stopOf(entry(1, "a", 100, 200), stops))
        // No overlapping stop in its own session: not on the map.
        assertNull(JournalStops.stopOf(entry(2, "a", 300, 400), stops))
        assertNull(JournalStops.stopOf(entry(3, "c", 100, 200), stops))
    }

    @Test
    fun aStopCanHaveSeveralEntriesOldestWrittenFirst() {
        val stops = listOf(stop("a", 100, 200), stop("a", 300, 400))
        val first = entry(5, "a", 100, 200)
        val second = entry(9, "a", 110, 190)
        val other = entry(7, "a", 300, 400)
        val byStop = JournalStops.byStop(listOf(second, other, first), stops)
        assertEquals(listOf(first, second), byStop[stops[0]])
        assertEquals(listOf(other), byStop[stops[1]])
    }

    @Test
    fun writesAndReadsBackCommasLineBreaksAndBackslashes() {
        val file = File(folder.root, JournalFile.FILE_NAME)
        val entries = listOf(
            entry(1, "20261201_101500", 100, 200, "Coffee, then a walk.\nSaw a heron \\ two."),
            entry(2, "20261202_090000", 300, 400, "Groceries"),
        )
        JournalFile.write(file, entries)
        assertEquals(entries, JournalFile.read(file))
    }

    @Test
    fun aCutOffLastRowIsSkipped() {
        val file = File(folder.root, JournalFile.FILE_NAME)
        JournalFile.write(file, listOf(entry(1, "a", 100, 200)))
        file.appendText("1,2,a,100")
        assertEquals(1, JournalFile.read(file).size)
    }
}
