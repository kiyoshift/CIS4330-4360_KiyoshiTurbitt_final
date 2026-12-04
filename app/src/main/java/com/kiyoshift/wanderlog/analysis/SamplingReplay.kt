package com.kiyoshift.wanderlog.analysis

import com.kiyoshift.wanderlog.data.LabelSpan
import com.kiyoshift.wanderlog.data.MotionSample
import com.kiyoshift.wanderlog.data.TrackPoint
import com.kiyoshift.wanderlog.logging.Label
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot

/** How the turn detector is set up for one replay; null means no turns at all. */
data class TurnSetup(val signal: TurnSignal, val thresholdDeg: Double)

/**
 * Replays a recording (GPS every 1 s) through [SamplingPolicy]: which fixes would the phone
 * have taken? Then measures what was lost. No Android imports; runs on the PC.
 *
 * The replay sees only what the phone would have seen at each moment: the mode from the
 * majority vote, known once its 4 s frame has ended, and the turn detector fed only samples up
 * to that moment. The recorded fix at each second stands in for the fix the phone would get if
 * it asked then (a real GPS can take a few seconds after a long pause).
 */
object SamplingReplay {
    /** The live mode over time: tree per frame, then the majority vote, as the phone would have it. */
    fun liveModes(accel: List<MotionSample>): List<TimedMode> {
        val frames = MotionFrames.frames(accel, emptyList())
        return ModeSmoother.majority(frames.map { TimedMode(it.startNanos, TransportTree.accelOnly(it.features)) })
    }

    /** The fixes of [track] that the policy with [settings] and [turns] would have taken. */
    fun keptFixes(
        track: List<TrackPoint>,
        accel: List<MotionSample>,
        gyro: List<MotionSample>,
        modes: List<TimedMode>,
        settings: SamplingSettings,
        turns: TurnSetup?,
    ): List<TrackPoint> {
        val policy = SamplingPolicy(settings)
        val detector = turns?.let { TurnDetector(it.signal, it.thresholdDeg) }
        var a = 0
        var g = 0
        var m = -1 // index of the latest mode already known
        return track.filter { fix ->
            val now = fix.timestampNanos
            if (detector != null) {
                // Feed the motion samples up to now, in time order across both sensors.
                while (a < accel.size || g < gyro.size) {
                    val nextAccel = accel.getOrNull(a)?.timestampNanos ?: Long.MAX_VALUE
                    val nextGyro = gyro.getOrNull(g)?.timestampNanos ?: Long.MAX_VALUE
                    if (minOf(nextAccel, nextGyro) > now) break
                    if (nextAccel <= nextGyro) detector.addAccel(accel[a++]) else detector.addGyro(gyro[g++])
                }
            }
            while (m + 1 < modes.size && modes[m + 1].startNanos + MotionFrames.FRAME_NANOS <= now) m++
            policy.shouldTakeFix(now, modes.getOrNull(m)?.mode, detector?.turning ?: false)
        }
    }

    /**
     * For each fix of the full [track], how far it lies from the path drawn through [kept]
     * (straight lines between the kept fixes before and after it), in meters. 0 for kept fixes.
     */
    fun pathErrors(track: List<TrackPoint>, kept: List<TrackPoint>): DoubleArray {
        if (kept.isEmpty()) return DoubleArray(0)
        var k = 0 // index of the first kept fix at or after the current fix
        return DoubleArray(track.size) { i ->
            val fix = track[i]
            while (k < kept.size && kept[k].timestampNanos < fix.timestampNanos) k++
            val after = kept.getOrNull(k)
            val before = kept.getOrNull(k - 1)
            when {
                after != null && after.timestampNanos == fix.timestampNanos -> 0.0
                before != null && after != null -> toSegment(fix, before, after)
                else -> meters(fix, (before ?: after)!!)
            }
        }
    }

    /** The mode each fix of [track] was traveled in, from [spans] (null where none covers it). */
    fun modeAt(track: List<TrackPoint>, spans: List<LabelSpan>): List<Label?> = track.map { fix ->
        spans.lastOrNull { it.startNanos <= fix.timestampNanos && (it.endNanos ?: Long.MAX_VALUE) > fix.timestampNanos }?.label
    }

    /**
     * How many of the [full] stays the [sparse] ones still find (a sparse stay within
     * [MATCH_M] and overlapping in time), and how many sparse stays match none.
     */
    fun stayMatch(full: List<StayPoint>, sparse: List<StayPoint>): Pair<Int, Int> {
        fun same(x: StayPoint, y: StayPoint) = x.startNanos < y.endNanos && y.startNanos < x.endNanos &&
            Geo.metersBetween(x.latitude, x.longitude, y.latitude, y.longitude) <= MATCH_M
        return full.count { f -> sparse.any { same(f, it) } } to sparse.count { s -> full.none { same(it, s) } }
    }

    private const val MATCH_M = 50.0

    private fun meters(p: TrackPoint, q: TrackPoint) = Geo.metersBetween(p.latitude, p.longitude, q.latitude, q.longitude)

    /** Distance from [p] to the segment [a]-[b], on a flat-earth approximation. */
    private fun toSegment(p: TrackPoint, a: TrackPoint, b: TrackPoint): Double {
        val east = Geo.METERS_PER_DEGREE * cos(a.latitude * PI / 180)
        val bx = (b.longitude - a.longitude) * east
        val by = (b.latitude - a.latitude) * Geo.METERS_PER_DEGREE
        val px = (p.longitude - a.longitude) * east
        val py = (p.latitude - a.latitude) * Geo.METERS_PER_DEGREE
        val lengthSquared = bx * bx + by * by
        val t = if (lengthSquared == 0.0) 0.0 else ((px * bx + py * by) / lengthSquared).coerceIn(0.0, 1.0)
        return hypot(px - t * bx, py - t * by)
    }


}
