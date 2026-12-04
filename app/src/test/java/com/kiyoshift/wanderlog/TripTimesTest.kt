package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.Span
import com.kiyoshift.wanderlog.analysis.TripAge
import com.kiyoshift.wanderlog.analysis.TripTimes
import com.kiyoshift.wanderlog.analysis.TripWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class TripTimesTest {
    private val zone = TimeZone.getTimeZone("America/New_York")
    private val hour = 3_600_000L
    // Wednesday 2 December 2026, 21:00 in Philadelphia (02:00 UTC on 3 December).
    private val now = 1_796_263_200_000L

    @Test
    fun localDaysFollowTheLocalClockNotUtc() {
        // 21:00 local is already the next day in UTC, but still Wednesday here.
        assertEquals(3, TripTimes.dayOfWeek(TripTimes.localDay(now, zone)))
        assertEquals(TripTimes.localDay(now, zone), TripTimes.localDay(now - 20 * hour, zone))
    }

    @Test
    fun todayYesterdayAndThePastWeekGetTheirOwnGroups() {
        val window = TripWindow.Recent(Span.MONTH)
        assertEquals(TripAge.TODAY, TripTimes.style(now - 2 * hour, now, window, zone)?.age)
        assertEquals(TripAge.YESTERDAY, TripTimes.style(now - 24 * hour, now, window, zone)?.age)
        assertEquals(TripAge.PAST_WEEK, TripTimes.style(now - 50 * hour, now, window, zone)?.age)
        // 6 days before today is still the past week (as the "Last 7 days" pill counts); 7 is older.
        assertEquals(TripAge.PAST_WEEK, TripTimes.style(now - 6 * 24 * hour, now, window, zone)?.age)
        assertEquals(TripAge.OLDER, TripTimes.style(now - 7 * 24 * hour, now, window, zone)?.age)
    }

    @Test
    fun aSpanCountsCalendarDaysAndOlderTripsAreFainter() {
        val window = TripWindow.Recent(Span.THREE_DAYS)
        val recent = TripTimes.style(now - hour, now, window, zone)!!
        val older = TripTimes.style(now - 60 * hour, now, window, zone)!! // Monday
        assertTrue(recent.opacity > older.opacity)
        assertTrue(older.opacity >= TripTimes.MIN_OPACITY)
        assertNull(TripTimes.style(now - 70 * hour, now, window, zone)) // Sunday: outside
    }

    @Test
    fun allShowsEveryPastTripAndFadesLikeAMonth() {
        val window = TripWindow.Recent(Span.ALL)
        val yearAgo = TripTimes.style(now - 365 * 24 * hour, now, window, zone)!!
        assertEquals(TripTimes.MIN_OPACITY, yearAgo.opacity, 1e-9)
        assertEquals(TripAge.OLDER, yearAgo.age)
        val month = TripWindow.Recent(Span.MONTH)
        assertEquals(
            TripTimes.style(now - 10 * 24 * hour, now, month, zone)!!.opacity,
            TripTimes.style(now - 10 * 24 * hour, now, window, zone)!!.opacity, 1e-9,
        )
        assertNull(TripTimes.style(now + 48 * hour, now, window, zone)) // the future: never
    }

    @Test
    fun aPickedDayShowsOnlyThatDayFullyOpaque() {
        val monday = TripTimes.localDay(now - 48 * hour, zone)
        val window = TripWindow.Day(monday)
        assertEquals(1.0, TripTimes.style(now - 48 * hour, now, window, zone)!!.opacity, 0.0)
        assertNull(TripTimes.style(now - 2 * hour, now, window, zone))
    }
}
