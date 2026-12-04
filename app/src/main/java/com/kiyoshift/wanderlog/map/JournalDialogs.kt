package com.kiyoshift.wanderlog.map

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.kiyoshift.wanderlog.R
import com.kiyoshift.wanderlog.analysis.JournalEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The diary's small windows: a stop's entries and the box to write one, as panels that slide
 * up from the bottom without dimming the map (so the stop and its trips stay in view above
 * them), and the choice between two stops of a tapped line. The panels are laid out in
 * res/layout/journal_panel.xml: a drag handle, the stop's title with a close button, the
 * body, and one main button (Add entry, or Save).
 */
object JournalDialogs {
    private val day = SimpleDateFormat("EEE MMM d, yyyy", Locale.US)
    private val time = SimpleDateFormat("h:mm a", Locale.US)

    /** A stop's title: its place's name if it is at one, then its day and times. */
    fun titleOf(startMs: Long, endMs: Long, placeName: String?): String =
        listOfNotNull(placeName, "${day.format(Date(startMs))}, ${time.format(Date(startMs))} to ${time.format(Date(endMs))}")
            .joinToString("\n")

    /** How much of the screen's height the entries panel may take at most. */
    const val PANEL_SHARE = 0.45

    /**
     * A stop's entries, oldest written first, each with edit and delete buttons, and an Add
     * entry button for another. With no entries yet, it goes straight to writing the first.
     * [done] is called when the panels close for good: not when one hands on to the next, nor
     * after [add], [edit] or [delete], whose callers decide what comes next.
     */
    fun showStop(
        activity: Activity,
        title: String,
        entries: List<JournalEntry>,
        add: (String) -> Unit,
        edit: (JournalEntry, String) -> Unit,
        delete: (JournalEntry) -> Unit,
        done: () -> Unit,
    ) {
        if (entries.isEmpty()) {
            write(activity, title, "", add, done)
            return
        }
        val sheet = sheet(activity)
        var handedOn = false
        sheet.setOnDismissListener { if (!handedOn) done() }
        val panel = panel(sheet, title)
        val inflater = LayoutInflater.from(sheet.context)
        val rows = LinearLayout(sheet.context).apply { orientation = LinearLayout.VERTICAL }
        for ((i, entry) in entries.withIndex()) {
            val row = inflater.inflate(R.layout.journal_entry_row, rows, false)
            row.findViewById<TextView>(R.id.entry_text).text = entry.text
            row.findViewById<TextView>(R.id.entry_written).text = "Written ${day.format(Date(entry.createdMs))}"
            row.findViewById<View>(R.id.entry_divider).visibility = if (i == entries.lastIndex) View.GONE else View.VISIBLE
            row.findViewById<Button>(R.id.entry_edit).setOnClickListener {
                handedOn = true
                sheet.dismiss()
                write(activity, title, entry.text, { edit(entry, it) }, done)
            }
            row.findViewById<Button>(R.id.entry_delete).setOnClickListener {
                AlertDialog.Builder(activity)
                    .setMessage("Delete this journal entry?")
                    .setPositiveButton("Delete") { _, _ ->
                        handedOn = true
                        sheet.dismiss()
                        delete(entry)
                    }
                    .setNegativeButton("Keep", null)
                    .show()
            }
            rows.addView(row)
        }
        // The entries scroll inside the panel, which never grows past PANEL_SHARE of the screen.
        val density = activity.resources.displayMetrics.density
        val maxRows = (activity.resources.displayMetrics.heightPixels * PANEL_SHARE - 200 * density).roundToInt()
        panel.findViewById<FrameLayout>(R.id.panel_body).addView(object : ScrollView(sheet.context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(maxRows, View.MeasureSpec.AT_MOST))
        }.apply { addView(rows) })
        panel.findViewById<Button>(R.id.panel_action).apply {
            text = "Add entry"
            setOnClickListener {
                handedOn = true
                sheet.dismiss()
                write(activity, title, "", add, done)
            }
        }
        sheet.setContentView(panel)
        sheet.show()
    }

    /**
     * A box to write or change an entry; [save] gets the text unless it is left empty, and
     * otherwise (closed, empty) [done] is called.
     */
    fun write(activity: Activity, title: String, initial: String, save: (String) -> Unit, done: () -> Unit) {
        val sheet = sheet(activity)
        var saved = false
        sheet.setOnDismissListener { if (!saved) done() }
        val panel = panel(sheet, title)
        val box = LayoutInflater.from(sheet.context).inflate(R.layout.journal_write, panel.findViewById<FrameLayout>(R.id.panel_body), true)
            .findViewById<EditText>(R.id.write_text).apply {
                setText(initial)
                setSelection(initial.length)
            }
        panel.findViewById<Button>(R.id.panel_action).apply {
            text = "Save"
            setOnClickListener {
                val text = box.text.toString().trim()
                saved = text.isNotEmpty()
                sheet.dismiss()
                if (saved) save(text)
            }
        }
        sheet.setContentView(panel)
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        sheet.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        sheet.show()
        box.requestFocus()
    }

    /** Asks which of several stops to open; each choice is a title and what to do. */
    fun choose(activity: Activity, choices: List<Pair<String, () -> Unit>>) {
        AlertDialog.Builder(activity)
            .setTitle("Which stop?")
            .setItems(choices.map { it.first }.toTypedArray()) { _, i -> choices[i].second() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** A panel that slides up from the bottom and leaves the map undimmed. */
    private fun sheet(activity: Activity) = BottomSheetDialog(activity).apply {
        window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    }

    /**
     * The panel's frame: the stop's title (its place name, or else its day) in the heading,
     * the rest of the title below it, and a close button.
     */
    private fun panel(sheet: BottomSheetDialog, title: String): View {
        val panel = LayoutInflater.from(sheet.context).inflate(R.layout.journal_panel, null)
        val lines = title.split("\n")
        panel.findViewById<TextView>(R.id.panel_title).text = lines.first()
        panel.findViewById<TextView>(R.id.panel_subtitle).apply {
            text = lines.drop(1).joinToString("\n")
            visibility = if (lines.size > 1) View.VISIBLE else View.GONE
        }
        panel.findViewById<Button>(R.id.panel_close).setOnClickListener { sheet.dismiss() }
        return panel
    }
}
