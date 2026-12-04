package com.kiyoshift.wanderlog.analysis

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Distances between GPS positions, shared by stays, places, fog and the sampling replay.
 * No Android imports.
 *
 * A flat-earth approximation: within a city its error is far below GPS noise.
 */
object Geo {
    const val METERS_PER_DEGREE = 111_320.0

    /** Distance in meters between two positions. */
    fun metersBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
        hypot((lat2 - lat1) * METERS_PER_DEGREE, (lon2 - lon1) * METERS_PER_DEGREE * cos(lat1 * PI / 180))
}
