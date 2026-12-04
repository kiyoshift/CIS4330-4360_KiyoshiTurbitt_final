package com.kiyoshift.wanderlog.map

import android.app.Activity
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.kiyoshift.wanderlog.analysis.DatedStay
import com.kiyoshift.wanderlog.data.Place
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * A place's info, shown when its pin is tapped: its radius and every visit, newest first.
 * Stops at a place have no bullseye, so each visit has its own journal button here: "Write"
 * or the number of entries; [open] opens that stop's entries (closing this window).
 */
object PlaceInfo {
    fun show(activity: Activity, place: Place, visits: List<DatedStay>, notesOf: (DatedStay) -> Int, open: (DatedStay) -> Unit) {
        val day = SimpleDateFormat("EEE MMM d, yyyy", Locale.US)
        val time = SimpleDateFormat("h:mm a", Locale.US)
        val padding = (20 * activity.resources.displayMetrics.density).roundToInt()
        val rows = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
        }
        fun line(text: String) = rows.addView(TextView(activity).apply { this.text = text })
        line("Radius ${place.radiusM.roundToInt()} m\n")
        lateinit var dialog: AlertDialog
        if (visits.isEmpty()) {
            line("No visits yet. A stay inside the circle counts as a visit.")
        } else {
            line(if (visits.size == 1) "1 visit" else "${visits.size} visits")
        }
        for (visit in visits) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val minutes = (visit.endMs - visit.startMs) / 60_000
            row.addView(
                TextView(activity).apply {
                    text = "${day.format(Date(visit.startMs))}, ${time.format(Date(visit.startMs))} to " +
                        "${time.format(Date(visit.endMs))} ($minutes min)"
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            val notes = notesOf(visit)
            row.addView(Button(activity, null, 0, com.google.android.material.R.style.Widget_Material3_Button_TextButton).apply {
                text = when (notes) {
                    0 -> "Write"
                    1 -> "1 entry"
                    else -> "$notes entries"
                }
                setOnClickListener {
                    dialog.dismiss()
                    open(visit)
                }
            })
            rows.addView(row)
        }
        dialog = AlertDialog.Builder(activity)
            .setTitle(place.name)
            .setView(ScrollView(activity).apply { addView(rows) })
            .setPositiveButton("Close", null)
            .show()
    }
}
