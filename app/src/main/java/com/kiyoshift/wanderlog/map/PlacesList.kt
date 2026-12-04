package com.kiyoshift.wanderlog.map

import android.app.Activity
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.kiyoshift.wanderlog.data.Place
import kotlin.math.roundToInt

/** The saved places in one list: name and radius, each with a Delete button. */
object PlacesList {
    fun show(activity: Activity, places: List<Place>, delete: (Place) -> Unit) {
        val padding = (16 * activity.resources.displayMetrics.density).roundToInt()
        val rows = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
        }
        if (places.isEmpty()) {
            rows.addView(TextView(activity).apply {
                text = "No places yet. Hold a finger on the map to add one."
            })
        }
        for (place in places.sortedBy { it.name.lowercase() }) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(
                TextView(activity).apply {
                    text = "${place.name}\n${place.radiusM.roundToInt()} m radius"
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            row.addView(Button(activity).apply {
                text = "Delete"
                setOnClickListener {
                    AlertDialog.Builder(activity)
                        .setMessage("Delete “${place.name}”?")
                        .setPositiveButton("Delete") { _, _ ->
                            delete(place)
                            rows.removeView(row)
                        }
                        .setNegativeButton("Keep", null)
                        .show()
                }
            })
            rows.addView(row)
        }
        AlertDialog.Builder(activity)
            .setTitle("Places")
            .setView(ScrollView(activity).apply { addView(rows) })
            .setPositiveButton("Close", null)
            .show()
    }
}
