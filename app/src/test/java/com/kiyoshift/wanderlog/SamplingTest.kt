package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.SamplingPolicy
import com.kiyoshift.wanderlog.analysis.SamplingSettings
import com.kiyoshift.wanderlog.analysis.TurnDetector
import com.kiyoshift.wanderlog.analysis.TurnSignal
import com.kiyoshift.wanderlog.data.MotionSample
import com.kiyoshift.wanderlog.logging.Label
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SamplingTest {
    private val s = 1_000_000_000L
    private val ms = 1_000_000L

    /** Feeds [seconds] of 50 Hz data: gravity along the phone's y axis, rotation [gyro] (rad/s) at each time. */
    private fun feed(detector: TurnDetector, fromMs: Long, seconds: Int, gyro: (tMs: Long) -> Triple<Float, Float, Float>) {
        for (i in 0 until seconds * 50) {
            val t = fromMs + i * 20L
            detector.addAccel(MotionSample(t * ms, 0f, 9.81f, 0f))
            val (x, y, z) = gyro(t)
            detector.addGyro(MotionSample(t * ms, x, y, z))
        }
    }

    @Test
    fun aRightAngleAroundGravityIsATurn() {
        // 90 degrees over 3 s around the phone's y axis, which is where gravity points.
        val detector = TurnDetector(TurnSignal.YAW)
        feed(detector, 0, 1) { Triple(0f, 0f, 0f) }
        feed(detector, 1_000, 3) { Triple(0f, (PI / 2 / 3).toFloat(), 0f) }
        assertTrue(detector.turning)
        assertEquals(90.0, kotlin.math.abs(detector.recentDeg), 3.0)
    }

    @Test
    fun rotationAroundAHorizontalAxisIsNotATurnForYawButIsForMagnitude() {
        // Pedaling: swinging around the phone's x axis, which is horizontal here.
        val swing = { t: Long -> Triple((2.0 * sin(2 * PI * t / 1000.0)).toFloat(), 0f, 0f) }
        val yaw = TurnDetector(TurnSignal.YAW).also { feed(it, 0, 4, swing) }
        val magnitude = TurnDetector(TurnSignal.MAGNITUDE).also { feed(it, 0, 4, swing) }
        assertFalse(yaw.turning)
        assertTrue(magnitude.turning)
    }

    @Test
    fun aWobbleLeftAndRightCancelsOut() {
        val wobble = { t: Long -> Triple(0f, (1.0 * sin(2 * PI * t / 1000.0)).toFloat(), 0f) }
        val detector = TurnDetector(TurnSignal.YAW).also { feed(it, 0, 4, wobble) }
        assertFalse(detector.turning)
    }

    @Test
    fun drivingTakesAFixAtTurnsButNotTooOften() {
        val policy = SamplingPolicy()
        assertTrue(policy.shouldTakeFix(0, Label.DRIVING, turning = false)) // the first fix
        assertFalse(policy.shouldTakeFix(1 * s, Label.DRIVING, turning = true)) // under 2 s
        assertTrue(policy.shouldTakeFix(2 * s, Label.DRIVING, turning = true))
        assertFalse(policy.shouldTakeFix(15 * s, Label.DRIVING, turning = false))
        assertTrue(policy.shouldTakeFix(22 * s, Label.DRIVING, turning = false)) // 20 s without one
    }

    @Test
    fun stillAndWalkingUseTheirGaps() {
        val policy = SamplingPolicy()
        assertTrue(policy.shouldTakeFix(0, Label.STILL, turning = false))
        assertFalse(policy.shouldTakeFix(59 * s, Label.STILL, turning = true)) // turns only count when driving
        assertTrue(policy.shouldTakeFix(60 * s, Label.STILL, turning = false))
        assertTrue(policy.shouldTakeFix(63 * s, Label.WALKING, turning = false)) // the mode changed
        assertFalse(policy.shouldTakeFix(70 * s, Label.WALKING, turning = false))
        assertTrue(policy.shouldTakeFix(73 * s, Label.WALKING, turning = false))
    }

    @Test
    fun theFixedBaselineIgnoresModesAndTurns() {
        val policy = SamplingPolicy(SamplingSettings.fixed(5 * s))
        val taken = (0L..20L).filter { policy.shouldTakeFix(it * s, if (it < 10) Label.STILL else Label.DRIVING, turning = true) }
        assertEquals(listOf(0L, 5L, 10L, 15L, 20L), taken)
    }
}
