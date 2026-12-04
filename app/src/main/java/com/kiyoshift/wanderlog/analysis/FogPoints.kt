package com.kiyoshift.wanderlog.analysis

import com.kiyoshift.wanderlog.data.LabelSpan
import com.kiyoshift.wanderlog.data.TrackPoint
import com.kiyoshift.wanderlog.logging.Label
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * One spot of about 10 m and how much the trips through it clear the fog there: [score] is
 * capped at [FogPoints.MAX_SCORE] (fully clear), [uncapped] is not (for hotspots).
 */
data class FogPoint(val latitude: Double, val longitude: Double, val score: Double, val uncapped: Double = score)

/** A spot visited past full clearing ("anti-fog"); [strength] is how far past, in walks. */
data class Hotspot(val latitude: Double, val longitude: Double, val strength: Double)

/**
 * A fog point as FogRaster draws it: how much density it adds ([weight]) and how wide its band
 * is, as a multiple of one walk's ([width]).
 */
data class FogSpot(val latitude: Double, val longitude: Double, val weight: Double, val width: Double)

/** One session's trips, with the labels that say how they were traveled, and its stays. */
class FogInput(
    val trips: List<List<TrackPoint>>,
    val labels: List<LabelSpan>,
    val stays: List<StayPoint> = emptyList(),
)

/**
 * Turns trips and stays into fog points: how much each spot is cleared, by how many trips
 * passed through it and how they traveled, and how many stays were there. The map draws the
 * points as soft bands (FogRaster). No Android imports, so it can be unit tested on the PC.
 */
object FogPoints {
    const val CELL_METERS = 10.0
    /** Half a cell, so a line between two fixes never skips a cell. */
    private const val STEP_METERS = CELL_METERS / 2

    /** No spot scores higher: enough to clear it almost completely. */
    const val MAX_SCORE = 8.0

    // How much one trip clears, by mode: on foot most, a drive least. A still stretch inside a
    // trip counts as on foot; unlabeled spots count as driving.
    fun weight(mode: Label?): Double = when (mode) {
        Label.WALKING, Label.STILL -> 1.0
        Label.DRIVING, null -> 0.4
    }

    // A stay clears a disk around its center: a short stop as much as one walk, each hour more
    // up to [MAX_STAY_WEIGHT] at 2 hours, so lingering clears more than passing through.
    // The radius is the stay rule's.
    const val STAY_RADIUS_M = 30.0
    const val STAY_WEIGHT = 1.0
    const val STAY_WEIGHT_PER_HOUR = 2.0
    const val MAX_STAY_WEIGHT = 5.0

    /** How much one stay clears each spot of its disk, by how long it lasted. */
    fun stayWeight(stay: StayPoint): Double {
        val hours = (stay.endNanos - stay.startNanos).coerceAtLeast(0) / NANOS_PER_HOUR
        return (STAY_WEIGHT + STAY_WEIGHT_PER_HOUR * hours).coerceAtMost(MAX_STAY_WEIGHT)
    }

    /** How much wider than one walk a spot's band is drawn: more passes, wider band. */
    fun widthFactor(score: Double): Double = sqrt(score).coerceIn(0.6, 2.0)

    /**
     * The spots to draw for [points]. A wider point spreads over more pixels and would add
     * more density, so its weight shrinks by the same factor: a band's center still gets
     * its score.
     */
    fun spots(points: List<FogPoint>): List<FogSpot> = points.map { point ->
        val width = widthFactor(point.score)
        FogSpot(point.latitude, point.longitude, point.score / width, width)
    }

    fun compute(sessions: List<FogInput>): List<FogPoint> {
        val totals = HashMap<Cell, Double>()
        for (session in sessions) {
            for (trip in session.trips) {
                // A trip counts once per spot (a street walked there and back is one visit);
                // if two modes of one trip touch a spot, the larger weight counts.
                val reached = HashMap<Cell, Double>()
                for ((from, to) in trip.zipWithNext()) {
                    val w = weight(modeAt(session.labels, from.timestampNanos))
                    for (cell in cellsAlong(from, to)) reached.merge(cell, w, ::maxOf)
                }
                trip.singleOrNull()?.let { only ->
                    val w = weight(modeAt(session.labels, only.timestampNanos))
                    reached.merge(Cell.of(only.latitude, only.longitude), w, ::maxOf)
                }
                for ((cell, w) in reached) totals.merge(cell, w, Double::plus)
            }
            for (stay in session.stays) {
                val w = stayWeight(stay)
                for (cell in cellsAround(stay.latitude, stay.longitude, STAY_RADIUS_M)) {
                    totals.merge(cell, w, Double::plus)
                }
            }
        }
        return totals.map { (cell, score) ->
            FogPoint(cell.centerLatitude(), cell.centerLongitude(), score.coerceAtMost(MAX_SCORE), score)
        }
    }

    // A spot becomes a hotspot once its uncapped score passes [HOTSPOT_FROM] (5 walks), about
    // where the fog is gone; its strength is the score beyond that.
    const val HOTSPOT_FROM = 5.0

    /** The spots of [points] scored past [HOTSPOT_FROM], with how far past. */
    fun hotspots(points: List<FogPoint>): List<Hotspot> = points
        .filter { it.uncapped > HOTSPOT_FROM }
        .map { Hotspot(it.latitude, it.longitude, it.uncapped - HOTSPOT_FROM) }

    // Between two fixes the trip follows the straight line the map draws.
    private fun cellsAlong(from: TrackPoint, to: TrackPoint): Set<Cell> {
        val north = (to.latitude - from.latitude) * Geo.METERS_PER_DEGREE
        val east = (to.longitude - from.longitude) * Geo.METERS_PER_DEGREE *
            cos(from.latitude * PI / 180)
        val steps = ceil(hypot(north, east) / STEP_METERS).toInt().coerceAtLeast(1)
        return (0..steps).mapTo(HashSet()) { i ->
            val along = i.toDouble() / steps
            Cell.of(
                from.latitude + (to.latitude - from.latitude) * along,
                from.longitude + (to.longitude - from.longitude) * along,
            )
        }
    }

    /** The cells whose centers lie within [radiusM] of a position. */
    private fun cellsAround(latitude: Double, longitude: Double, radiusM: Double): Set<Cell> {
        val metersEast = Geo.METERS_PER_DEGREE * cos(latitude * PI / 180)
        val reach = ceil(radiusM / CELL_METERS).toInt() + 1
        val center = Cell.of(latitude, longitude)
        val result = HashSet<Cell>()
        for (dRow in -reach..reach) {
            for (dColumn in -reach..reach) {
                val cell = Cell(center.row + dRow, center.column + dColumn)
                val north = (cell.centerLatitude() - latitude) * Geo.METERS_PER_DEGREE
                val east = (cell.centerLongitude() - longitude) * metersEast
                if (hypot(north, east) <= radiusM) result.add(cell)
            }
        }
        return result
    }

    /**
     * A square of about [CELL_METERS] on a side. Rows follow latitude; within a row, the
     * width in degrees of longitude is set by the row's latitude.
     */
    private data class Cell(val row: Long, val column: Long) {
        fun centerLatitude(): Double = (row + 0.5) * CELL_METERS / Geo.METERS_PER_DEGREE
        fun centerLongitude(): Double = (column + 0.5) * degreesWide(centerLatitude())

        companion object {
            fun of(latitude: Double, longitude: Double): Cell {
                val row = floor(latitude * Geo.METERS_PER_DEGREE / CELL_METERS).toLong()
                val rowCenter = (row + 0.5) * CELL_METERS / Geo.METERS_PER_DEGREE
                return Cell(row, floor(longitude / degreesWide(rowCenter)).toLong())
            }

            private fun degreesWide(latitude: Double): Double =
                CELL_METERS / (Geo.METERS_PER_DEGREE * cos(latitude * PI / 180))
        }
    }

    private const val NANOS_PER_HOUR = 3_600e9
}
