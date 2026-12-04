package com.kiyoshift.wanderlog.analysis

import java.util.TimeZone

/**
 * The time spans of the filter pills: today and the days before it, counted in calendar days;
 * [days] null means every day ("All").
 */
enum class Span(val days: Int?, val title: String) {
    TODAY(1, "Today"),
    THREE_DAYS(3, "Last 3 days"),
    WEEK(7, "Last 7 days"),
    MONTH(30, "Last month"),
    ALL(null, "All"),
}

/** Which trips the map shows: a recent span, or one calendar day picked in the calendar. */
sealed interface TripWindow {
    data class Recent(val span: Span) : TripWindow
    /** [day] is a local calendar day, counted from 1 January 1970 (see [TripTimes.localDay]). */
    data class Day(val day: Long) : TripWindow
}

/**
 * The color group of a trip: today, yesterday, the five days before (the rest of the last 7
 * days, as the "Last 7 days" pill counts them), and anything older.
 */
enum class TripAge { TODAY, YESTERDAY, PAST_WEEK, OLDER }

/** How one trip is drawn: its color group and how opaque it is (0 to 1). */
data class TripStyle(val age: TripAge, val opacity: Double)

/**
 * Which trips the time filter shows and how they are drawn. No Android imports, so it can be
 * unit tested on the PC. Times are wall-clock milliseconds; days are local calendar days.
 */
object TripTimes {
    private const val DAY_MS = 86_400_000L

    /** The faintest an old trip gets, so it never disappears completely. */
    const val MIN_OPACITY = 0.3

    /** The local calendar day of a moment, counted from 1 January 1970. */
    fun localDay(wallMs: Long, zone: TimeZone): Long =
        Math.floorDiv(wallMs + zone.getOffset(wallMs), DAY_MS)

    /** Sunday = 0 ... Saturday = 6. 1 January 1970 was a Thursday. */
    fun dayOfWeek(day: Long): Int = Math.floorMod(day + 4, 7L).toInt()

    /**
     * How a trip at [tripMs] is drawn at [nowMs], or null if [window] does not show it.
     * In a recent span, opacity fades with age down to MIN_OPACITY; a picked day shows all its
     * trips fully opaque.
     */
    fun style(tripMs: Long, nowMs: Long, window: TripWindow, zone: TimeZone): TripStyle? {
        val today = localDay(nowMs, zone)
        val day = localDay(tripMs, zone)
        val age = when (day) {
            today -> TripAge.TODAY
            today - 1 -> TripAge.YESTERDAY
            in today - 6..today - 2 -> TripAge.PAST_WEEK
            else -> TripAge.OLDER
        }
        return when (window) {
            is TripWindow.Day -> if (day == window.day) TripStyle(age, 1.0) else null
            is TripWindow.Recent -> {
                val days = window.span.days
                if (day > today || (days != null && day <= today - days)) return null
                // "All" fades like "Last month"; anything older stays at MIN_OPACITY.
                val fadeDays = days ?: Span.MONTH.days!!
                val ageDays = (nowMs - tripMs).coerceAtLeast(0L).toDouble() / DAY_MS
                val opacity = 1 - (1 - MIN_OPACITY) * ageDays / fadeDays
                TripStyle(age, opacity.coerceIn(MIN_OPACITY, 1.0))
            }
        }
    }
}
