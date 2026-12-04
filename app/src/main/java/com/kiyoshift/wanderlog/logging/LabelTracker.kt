package com.kiyoshift.wanderlog.logging

// Rules for ground-truth labels. No Android imports, so this can be unit tested on the PC.

/** The transport modes that can be labeled. [csvName] is the text written to labels.csv. */
enum class Label(val csvName: String) {
    WALKING("walking"),
    DRIVING("driving"),
    STILL("still"),
}

enum class LabelEvent { START, END }

/** One line of ground truth: a label starting or ending. */
data class LabelChange(val label: Label, val event: LabelEvent)

/**
 * Keeps exactly one label active for a whole session and says which changes to record.
 * Create one per session, then call [begin] once, [switchTo] any number of times and
 * [finish] once.
 */
class LabelTracker(startingLabel: Label) {
    var activeLabel: Label = startingLabel
        private set

    /** The change to record when the session starts. */
    fun begin(): LabelChange = LabelChange(activeLabel, LabelEvent.START)

    /** The changes to record, in order. Empty if [label] is already active. */
    fun switchTo(label: Label): List<LabelChange> {
        if (label == activeLabel) return emptyList()
        val changes = listOf(
            LabelChange(activeLabel, LabelEvent.END),
            LabelChange(label, LabelEvent.START),
        )
        activeLabel = label
        return changes
    }

    /** The change to record when the session stops. */
    fun finish(): LabelChange = LabelChange(activeLabel, LabelEvent.END)
}
