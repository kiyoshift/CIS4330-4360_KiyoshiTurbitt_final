package com.kiyoshift.wanderlog.map

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.kiyoshift.wanderlog.analysis.Span
import com.kiyoshift.wanderlog.analysis.TripTimes
import com.kiyoshift.wanderlog.analysis.TripWindow
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs

/**
 * The time filter at the top of the map: one pill per span (today, last 3 days, last 7 days,
 * last month) and a calendar button that drops down the current and previous week, where a
 * day can be picked. Swiping the calendar right shows the two weeks before; left comes back.
 * Picking a day clears the pills; picking a pill clears the day.
 */
class TimeFilterBar(
    private val activity: Activity,
    private val chips: ChipGroup,
    private val calendarButton: Button,
    private val calendarPane: LinearLayout,
    initial: TripWindow,
    private val onChange: (TripWindow) -> Unit,
) {
    var window: TripWindow = initial
        private set

    /** Days that have trips get a dot in the calendar. */
    private var tripDays: Set<Long> = emptySet()
    private val zone: TimeZone get() = TimeZone.getDefault()
    private var settingChips = false
    /** How many two-week pages back from the current one the calendar shows. */
    private var pagesBack = 0

    // A swipe is any mostly sideways drag of at least SWIPE_DP. The day cells pass their
    // touches here too, so a swipe turns the page instead of picking a day; raw screen
    // positions are used because the cells are replaced when the page turns.
    private var downX = 0f
    private var downY = 0f

    /** Watches a touch; true when it ends a swipe that turned the page (the touch is used up). */
    private fun swiped(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
            }
            MotionEvent.ACTION_UP -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                val minPx = SWIPE_DP * activity.resources.displayMetrics.density
                if (abs(dx) < minPx || abs(dx) < 1.5f * abs(dy)) return false
                // Like turning pages: right goes back in time, left comes forward, never past
                // the current weeks.
                val newPage = if (dx > 0) pagesBack + 1 else (pagesBack - 1).coerceAtLeast(0)
                if (newPage != pagesBack && !turning) turnPage(newPage, if (dx > 0) 1f else -1f)
                return true
            }
        }
        return false
    }

    private val passSwipes = View.OnTouchListener { _, event -> swiped(event) }

    /** True while the dates slide, so a second swipe waits for the first. */
    private var turning = false

    /**
     * Slides the dates out toward [direction] (1 right, -1 left), draws page [newPage], and
     * slides its dates in from the other side. The weekday names stay in place.
     */
    private fun turnPage(newPage: Int, direction: Float) {
        turning = true
        val distance = calendarPane.width * SLIDE_SHARE
        val outgoing = sliding()
        outgoing.forEachIndexed { i, view ->
            view.animate().translationX(direction * distance).alpha(0f).setDuration(SLIDE_MS).withEndAction {
                if (i != outgoing.lastIndex) return@withEndAction
                pagesBack = newPage
                drawCalendar()
                for (incoming in sliding()) {
                    incoming.translationX = -direction * distance
                    incoming.alpha = 0f
                    incoming.animate().translationX(0f).alpha(1f).setDuration(SLIDE_MS)
                }
                turning = false
            }
        }
        if (outgoing.isEmpty()) {
            pagesBack = newPage
            drawCalendar()
            turning = false
        }
    }

    /** The calendar's rows that change with the page: all but the weekday names (row 1). */
    private fun sliding(): List<View> =
        (0 until calendarPane.childCount).filter { it != 1 }.map { calendarPane.getChildAt(it) }

    init {
        for (span in Span.entries) {
            chips.addView(Chip(activity).apply {
                id = View.generateViewId()
                text = span.title
                tag = span
                isCheckable = true
                isCheckedIconVisible = false
            })
        }
        chips.isSingleSelection = true
        chips.isSelectionRequired = false
        showChips()
        chips.setOnCheckedStateChangeListener { group, checkedIds ->
            if (settingChips) return@setOnCheckedStateChangeListener
            val span = checkedIds.firstOrNull()?.let { group.findViewById<Chip>(it).tag as Span }
            if (span == null) {
                // Tapping the chosen pill again would leave nothing chosen: keep it chosen.
                showChips()
                return@setOnCheckedStateChangeListener
            }
            choose(TripWindow.Recent(span))
        }
        calendarButton.setOnClickListener {
            calendarPane.visibility =
                if (calendarPane.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            // A slide still running is stopped (its end step then never runs).
            sliding().forEach { it.animate().cancel() }
            turning = false
            pagesBack = 0
            if (calendarPane.visibility == View.VISIBLE) drawCalendar()
        }
        // The pane itself takes every touch that starts outside a day, so it sees the whole swipe.
        calendarPane.setOnTouchListener { _, event -> swiped(event) || event.actionMasked == MotionEvent.ACTION_DOWN }
        showCalendarButton()
    }

    fun setTripDays(days: Set<Long>) {
        tripDays = days
        if (calendarPane.visibility == View.VISIBLE) drawCalendar()
    }

    private fun choose(chosen: TripWindow) {
        window = chosen
        showChips()
        showCalendarButton()
        calendarPane.visibility = View.GONE
        onChange(chosen)
    }

    /** Checks the pill of the current span, or none when a day is picked. */
    private fun showChips() {
        settingChips = true
        val span = (window as? TripWindow.Recent)?.span
        val chip = (0 until chips.childCount).map { chips.getChildAt(it) as Chip }.find { it.tag == span }
        if (chip != null) chips.check(chip.id) else chips.clearCheck()
        settingChips = false
    }

    private fun showCalendarButton() {
        val day = (window as? TripWindow.Day)?.day
        calendarButton.text = if (day == null) "📅 ▾" else "📅 ${weekdayName(day)} ${dayOfMonth(day)} ▾"
    }

    /**
     * Two rows, Sunday to Saturday: the previous week, then the current one, or the two
     * weeks [pagesBack] pages earlier, under the dates they cover.
     */
    private fun drawCalendar() {
        calendarPane.removeAllViews()
        val today = TripTimes.localDay(System.currentTimeMillis(), zone)
        val laterWeekStart = today - TripTimes.dayOfWeek(today) - 14L * pagesBack
        val first = laterWeekStart - 7
        val last = laterWeekStart + 6
        calendarPane.addView(label("${monthDay(first)} to ${monthDay(last)}", Color.DKGRAY, bold = false).apply {
            setOnTouchListener(passSwipes)
        })
        calendarPane.addView(row(WEEKDAYS.map { label(it, Color.GRAY, bold = false) }))
        for (weekStart in listOf(laterWeekStart - 7, laterWeekStart)) {
            calendarPane.addView(row((0 until 7).map { offset -> dayCell(weekStart + offset, today) }))
        }
    }

    private fun dayCell(day: Long, today: Long): TextView {
        val hasTrips = day in tripDays
        val future = day > today
        val picked = (window as? TripWindow.Day)?.day == day
        // A dot under days with trips; the date in bold for today.
        val text = "${dayOfMonth(day)}\n${if (hasTrips) "•" else " "}"
        return label(text, if (future) Color.LTGRAY else Color.BLACK, bold = day == today).apply {
            if (picked) setBackgroundColor(Color.rgb(210, 225, 250))
            if (!future) setOnClickListener { choose(TripWindow.Day(day)) }
            setOnTouchListener(passSwipes)
        }
    }

    private fun row(cells: List<TextView>): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        cells.forEach { addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
    }

    private fun label(text: String, color: Int, bold: Boolean): TextView = TextView(activity).apply {
        this.text = text
        gravity = Gravity.CENTER
        setTextColor(color)
        textSize = 15f
        val pad = (8 * activity.resources.displayMetrics.density).toInt()
        setPadding(0, pad, 0, pad)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    /** A local calendar day as a UTC calendar, which shows its date without shifting it. */
    private fun calendarOf(day: Long): Calendar =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = day * DAY_MS }

    private fun dayOfMonth(day: Long): Int = calendarOf(day).get(Calendar.DAY_OF_MONTH)

    private fun monthDay(day: Long): String =
        "${MONTH_NAMES[calendarOf(day).get(Calendar.MONTH)]} ${dayOfMonth(day)}"

    private fun weekdayName(day: Long): String = WEEKDAY_NAMES[TripTimes.dayOfWeek(day)]

    private companion object {
        const val DAY_MS = 86_400_000L
        /** How far a finger must move sideways to turn the calendar's page. */
        const val SWIPE_DP = 48f
        /** How long each half of the page turn's slide takes, and how far it goes (share of width). */
        const val SLIDE_MS = 140L
        const val SLIDE_SHARE = 0.35f
        val WEEKDAYS = listOf("S", "M", "T", "W", "T", "F", "S")
        val WEEKDAY_NAMES = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        val MONTH_NAMES = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    }
}
