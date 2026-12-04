package com.kiyoshift.wanderlog.analysis

import com.kiyoshift.wanderlog.data.LabelSpan

/**
 * Turns smoothed frame modes into intervals (mode, start, end): the same form as manual
 * labels, so stays, trips and the fog can use either. No Android imports.
 */
object ModeIntervals {
    /**
     * Frames are 4 s long and start every 2 s; each stands for its middle 2 s, which tiles the
     * time. Consecutive frames with one mode form one interval; a hole longer than
     * [ModeSmoother.MAX_GAP_NANOS] ends it.
     */
    fun of(frames: List<TimedMode>): List<LabelSpan> {
        val spans = ArrayList<LabelSpan>()
        val quarter = MotionFrames.FRAME_NANOS / 4
        for ((i, frame) in frames.withIndex()) {
            val from = frame.startNanos + quarter
            val to = frame.startNanos + 3 * quarter
            val last = spans.lastOrNull()
            val joins = i > 0 && last != null && last.label == frame.mode &&
                frame.startNanos - frames[i - 1].startNanos <= ModeSmoother.MAX_GAP_NANOS
            if (joins) spans[spans.lastIndex] = last!!.copy(endNanos = to) else spans.add(LabelSpan(frame.mode, from, to))
        }
        return spans
    }
}
