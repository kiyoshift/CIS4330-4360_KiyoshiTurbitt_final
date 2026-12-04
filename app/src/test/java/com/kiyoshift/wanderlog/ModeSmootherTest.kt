package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.ModeSmoother
import com.kiyoshift.wanderlog.analysis.TimedMode
import com.kiyoshift.wanderlog.logging.Label
import com.kiyoshift.wanderlog.logging.Label.DRIVING
import com.kiyoshift.wanderlog.logging.Label.STILL
import com.kiyoshift.wanderlog.logging.Label.WALKING
import org.junit.Assert.assertEquals
import org.junit.Test

class ModeSmootherTest {
    private val second = 1_000_000_000L

    /** Frames every 2 s from [fromS], one per mode given. */
    private fun frames(vararg modes: Label, fromS: Long = 0) =
        modes.mapIndexed { i, mode -> TimedMode((fromS + 2L * i) * second, mode) }

    private fun modes(frames: List<TimedMode>) = frames.map { it.mode }

    @Test
    fun aSingleOddFrameIsOutvoted() {
        val smoothed = ModeSmoother.majority(frames(STILL, STILL, STILL, WALKING, STILL, STILL))
        assertEquals(List(6) { STILL }, modes(smoothed))
    }

    @Test
    fun aRealChangeComesThroughAfterAFewFrames() {
        val smoothed = ModeSmoother.majority(frames(STILL, STILL, STILL, WALKING, WALKING, WALKING, WALKING))
        // The third walking frame makes walking the majority of the last 5.
        assertEquals(listOf(STILL, STILL, STILL, STILL, STILL, WALKING, WALKING), modes(smoothed))
    }

    @Test
    fun aTieGoesToTheMostRecentMode() {
        val smoothed = ModeSmoother.majority(frames(STILL, WALKING))
        assertEquals(listOf(STILL, WALKING), modes(smoothed))
    }

    @Test
    fun theVoteDoesNotReachAcrossAHole() {
        // Walking, then 20 s with no frames, then still: the still frames vote alone.
        val smoothed = ModeSmoother.majority(frames(WALKING, WALKING, WALKING) + frames(STILL, fromS = 24))
        assertEquals(listOf(WALKING, WALKING, WALKING, STILL), modes(smoothed))
    }

    @Test
    fun aRedLightBetweenTwoDrivesBecomesDriving() {
        val light = List(30) { STILL } // 60 s
        val drive = List(5) { DRIVING } // 10 s, the shortest drive that counts
        val input = frames(*(drive + light + drive).toTypedArray())
        assertEquals(List(40) { DRIVING }, modes(ModeSmoother.bridge(input)))
    }

    @Test
    fun briefDrivingFlickersAreNotBridged() {
        // A phone on a desk, misread as driving for a frame now and then.
        val input = frames(*(List(10) { STILL } + DRIVING + List(10) { STILL } + DRIVING + List(10) { STILL }).toTypedArray())
        assertEquals(modes(input), modes(ModeSmoother.bridge(input)))
    }

    @Test
    fun aStopLongerThanTwoMinutesStaysStill() {
        val stop = List(61) { STILL } // 122 s
        val input = frames(*(List(5) { DRIVING } + stop + List(5) { DRIVING }).toTypedArray())
        assertEquals(modes(input), modes(ModeSmoother.bridge(input)))
    }

    @Test
    fun stillAfterWalkingIsNotBridged() {
        val input = frames(WALKING, STILL, STILL, DRIVING)
        assertEquals(modes(input), modes(ModeSmoother.bridge(input)))
    }

    @Test
    fun smoothingRunsBothSteps() {
        // A drive, a 20 s light with one frame misread as walking, then the drive goes on.
        val input = frames(*(List(5) { DRIVING } + List(4) { STILL } + WALKING + List(5) { STILL } + List(8) { DRIVING }).toTypedArray())
        assertEquals(List(input.size) { DRIVING }, modes(ModeSmoother.smooth(input)))
    }
}
