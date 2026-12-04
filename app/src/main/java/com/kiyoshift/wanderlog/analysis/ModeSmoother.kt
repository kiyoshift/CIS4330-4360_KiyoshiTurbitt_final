package com.kiyoshift.wanderlog.analysis

import com.kiyoshift.wanderlog.logging.Label

/** One frame's mode: the frame's start time and the mode predicted (or smoothed) for it. */
data class TimedMode(val startNanos: Long, val mode: Label)

/**
 * Smooths the classifier's per-frame modes, in two steps. No Android imports, so it can be
 * unit tested on the PC; training/smoothing.py does exactly the same for the evaluation.
 */
object ModeSmoother {
    /** The majority vote looks at frames that started within this long: 5 frames at a 2 s hop. */
    const val MAJORITY_WINDOW_NANOS = 10_000_000_000L

    /** The longest still stretch between two drives that counts as part of the drive. */
    const val MAX_BRIDGE_NANOS = 120_000_000_000L

    /** Each drive on either side of a bridged stop must last at least this long. */
    const val MIN_DRIVE_NANOS = 10_000_000_000L

    /** Frames further apart than this have a hole between them; neither step reaches across. */
    const val MAX_GAP_NANOS = 10_000_000_000L

    fun smooth(frames: List<TimedMode>): List<TimedMode> = bridge(majority(frames))

    /**
     * Step 1, majority vote: each frame takes the most common mode among the frames from the
     * last 10 s. It only looks back, so it works live; a tie goes to the most recent mode.
     */
    fun majority(frames: List<TimedMode>): List<TimedMode> = frames.indices.map { i ->
        val window = ArrayList<Label>()
        var j = i
        while (j >= 0 && frames[i].startNanos - frames[j].startNanos < MAJORITY_WINDOW_NANOS) {
            if (j < i && frames[j + 1].startNanos - frames[j].startNanos > MAX_GAP_NANOS) break
            window.add(frames[j].mode) // newest first
            j--
        }
        val counts = window.groupingBy { it }.eachCount()
        val most = counts.values.max()
        // `window` is newest first, so the first mode with the top count is the most recent.
        TimedMode(frames[i].startNanos, window.first { counts.getValue(it) == most })
    }

    /**
     * Step 2, bridging: a still stretch of at most 2 minutes between two drives becomes
     * driving (a red light or traffic) if each drive lasts at least 10 s, so a desk with an
     * occasional misread frame is not glued into a fake drive. It needs the frame after the
     * stretch, so live it only fixes the past.
     */
    fun bridge(frames: List<TimedMode>): List<TimedMode> {
        val result = frames.toMutableList()
        var i = 0
        while (i < frames.size) {
            if (frames[i].mode != Label.STILL) { i++; continue }
            var end = i // last frame of this still stretch
            while (end + 1 < frames.size && frames[end + 1].mode == Label.STILL && !hole(frames, end)) end++
            val drivingBefore = i > 0 && frames[i - 1].mode == Label.DRIVING && !hole(frames, i - 1) &&
                driveLength(frames, i - 1, -1) >= MIN_DRIVE_NANOS
            val drivingAfter = end + 1 < frames.size && frames[end + 1].mode == Label.DRIVING && !hole(frames, end) &&
                driveLength(frames, end + 1, 1) >= MIN_DRIVE_NANOS
            val length = frames[end].startNanos - frames[i].startNanos + MotionFrames.HOP_NANOS
            if (drivingBefore && drivingAfter && length <= MAX_BRIDGE_NANOS) {
                for (k in i..end) result[k] = TimedMode(frames[k].startNanos, Label.DRIVING)
            }
            i = end + 1
        }
        return result
    }

    /** How long the unbroken driving run through frame [k] lasts, walking in direction [step] (-1 or 1). */
    private fun driveLength(frames: List<TimedMode>, k: Int, step: Int): Long {
        var j = k
        while (j + step in frames.indices && frames[j + step].mode == Label.DRIVING && !hole(frames, minOf(j, j + step))) j += step
        return kotlin.math.abs(frames[j].startNanos - frames[k].startNanos) + MotionFrames.HOP_NANOS
    }

    /** Whether there is a hole between frame [i] and the next. */
    private fun hole(frames: List<TimedMode>, i: Int): Boolean =
        frames[i + 1].startNanos - frames[i].startNanos > MAX_GAP_NANOS
}
