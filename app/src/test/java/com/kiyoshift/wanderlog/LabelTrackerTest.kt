package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.logging.CsvFile
import com.kiyoshift.wanderlog.logging.CsvRows
import com.kiyoshift.wanderlog.logging.Label
import com.kiyoshift.wanderlog.logging.LabelChange
import com.kiyoshift.wanderlog.logging.LabelEvent
import com.kiyoshift.wanderlog.logging.LabelTracker
import org.junit.Assert.assertEquals
import org.junit.Test

class LabelTrackerTest {
    private val tracker = LabelTracker(Label.STILL)

    @Test
    fun aSessionBeginsAndFinishesWithItsStartingLabel() {
        assertEquals(LabelChange(Label.STILL, LabelEvent.START), tracker.begin())
        assertEquals(LabelChange(Label.STILL, LabelEvent.END), tracker.finish())
    }

    @Test
    fun switchingEndsTheOldLabelThenStartsTheNewOne() {
        val changes = tracker.switchTo(Label.WALKING)

        assertEquals(
            listOf(
                LabelChange(Label.STILL, LabelEvent.END),
                LabelChange(Label.WALKING, LabelEvent.START),
            ),
            changes,
        )
        assertEquals(Label.WALKING, tracker.activeLabel)
        assertEquals(LabelChange(Label.WALKING, LabelEvent.END), tracker.finish())
    }

    @Test
    fun switchingToTheActiveLabelRecordsNothing() {
        assertEquals(emptyList<LabelChange>(), tracker.switchTo(Label.STILL))
    }

    @Test
    fun labelRowUsesTheLoggedNames() {
        val row = CsvRows.label(7L, LabelChange(Label.STILL, LabelEvent.END))

        assertEquals("2,7,still,END", row)
        assertEquals(CsvFile.LABELS.header.split(",").size, row.split(",").size)
    }
}
