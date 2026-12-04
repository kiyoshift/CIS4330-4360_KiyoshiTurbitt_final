package com.kiyoshift.wanderlog.map

import android.app.Activity
import android.app.Dialog
import android.util.TypedValue
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.divider.MaterialDivider
import com.kiyoshift.wanderlog.R
import com.kiyoshift.wanderlog.analysis.JournalEntry
import kotlin.math.roundToInt

/**
 * The journal screen: a full screen in the app's own look (a top bar with a back arrow, then
 * a plain list), sliding in from the right. Every entry, by the date of its stop, newest
 * first, under its stop's title ([titleOf]: place name, day and times). Tapping an entry
 * closes the screen and calls [open].
 */
object JournalList {
    fun show(activity: Activity, entries: List<JournalEntry>, titleOf: (JournalEntry) -> String, open: (JournalEntry) -> Unit) {
        fun dp(value: Int) = (value * activity.resources.displayMetrics.density).roundToInt()
        fun color(attribute: Int) = TypedValue().also { activity.theme.resolveAttribute(attribute, it, true) }.data
        val screen = Dialog(activity, R.style.Theme_Wanderlog_Journal)

        val toolbar = MaterialToolbar(activity).apply {
            title = "Journal"
            subtitle = if (entries.size == 1) "1 entry" else "${entries.size} entries"
            setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
            setNavigationOnClickListener { screen.dismiss() }
        }
        val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        if (entries.isEmpty()) {
            rows.addView(TextView(activity).apply {
                text = "No entries yet. Zoom in and tap a stop's bullseye on a trip line, " +
                    "or a visit in a place's info, to write one."
                setPadding(dp(16), dp(16), dp(16), dp(16))
            })
        }
        // A ripple when touched, the theme's usual look for something tappable.
        val tappable = TypedValue().also {
            activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
        }.resourceId
        val sorted = entries.sortedWith(compareByDescending<JournalEntry> { it.stopStartMs }.thenBy { it.createdMs })
        for ((i, entry) in sorted.withIndex()) {
            if (i > 0) rows.addView(MaterialDivider(activity))
            rows.addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(12), dp(16), dp(12))
                setBackgroundResource(tappable)
                addView(TextView(activity).apply {
                    text = titleOf(entry)
                    textSize = 13f
                    setTextColor(color(com.google.android.material.R.attr.colorOnSurfaceVariant))
                })
                addView(TextView(activity).apply {
                    text = entry.text
                    textSize = 16f
                    setTextColor(color(com.google.android.material.R.attr.colorOnSurface))
                    setPadding(0, dp(4), 0, 0)
                })
                setOnClickListener {
                    screen.dismiss()
                    open(entry)
                }
            })
        }
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(android.R.attr.colorBackground))
            addView(toolbar)
            addView(ScrollView(activity).apply { addView(rows) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        // The screen reaches under the status and navigation bars; its content stays clear of them.
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        screen.setContentView(root)
        screen.window?.let { window ->
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true
        }
        screen.show()
    }
}
