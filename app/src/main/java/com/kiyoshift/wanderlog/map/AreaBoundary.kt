package com.kiyoshift.wanderlog.map

import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.MultiPolygon
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

/**
 * The outline of a city or other area. No Android imports, so it can be unit tested on the
 * PC. [outlines] holds one closed ring per separate piece of the area; gaps inside a piece
 * are ignored.
 */
class AreaBoundary(private val outlines: List<List<Point>>) {

    init {
        require(outlines.isNotEmpty()) { "An area needs at least one outline" }
    }

    // The smallest north-up rectangle containing the area.
    val north: Double = outlines.flatten().maxOf { it.latitude() }
    val south: Double = outlines.flatten().minOf { it.latitude() }
    val east: Double = outlines.flatten().maxOf { it.longitude() }
    val west: Double = outlines.flatten().minOf { it.longitude() }

    /**
     * True if the position is inside the area. Counts how many edges a line running east
     * from the position crosses: an odd number means inside.
     */
    fun contains(latitude: Double, longitude: Double): Boolean {
        var inside = false
        for (ring in outlines) {
            for ((a, b) in ring.zipWithNext()) {
                val straddles = (a.latitude() > latitude) != (b.latitude() > latitude)
                if (!straddles) continue
                val alongEdge = (latitude - a.latitude()) / (b.latitude() - a.latitude())
                val crossing = a.longitude() + alongEdge * (b.longitude() - a.longitude())
                if (longitude < crossing) inside = !inside
            }
        }
        return inside
    }

    /**
     * The stretches of longitude inside the area along one latitude, west to east. Same rule
     * as [contains], but each edge is looked at once for a whole row of positions instead of
     * once per position, which is what makes the fog texture fast to set up.
     */
    fun insideRanges(latitude: Double): List<ClosedFloatingPointRange<Double>> {
        val crossings = ArrayList<Double>()
        for (ring in outlines) {
            for ((a, b) in ring.zipWithNext()) {
                val straddles = (a.latitude() > latitude) != (b.latitude() > latitude)
                if (!straddles) continue
                val alongEdge = (latitude - a.latitude()) / (b.latitude() - a.latitude())
                crossings.add(a.longitude() + alongEdge * (b.longitude() - a.longitude()))
            }
        }
        // Going east, each crossing switches between outside and inside.
        crossings.sort()
        return crossings.chunked(2).filter { it.size == 2 }.map { it[0]..it[1] }
    }

    /**
     * A fast test for many positions: true if a position is inside the area or within
     * [margin] degrees of it (checked north, south, east and west). The inside stretches of
     * each latitude are worked out once and kept, so positions on a grid or on repeating
     * latitudes cost little. Testing each against the whole outline took seconds on the phone.
     */
    fun tester(margin: Double = 0.0): (latitude: Double, longitude: Double) -> Boolean {
        val rows = HashMap<Double, List<ClosedFloatingPointRange<Double>>>()
        return { latitude, longitude ->
            val ranges = rows.getOrPut(latitude) {
                if (margin == 0.0) insideRanges(latitude)
                else listOf(latitude - margin, latitude, latitude + margin).flatMap { insideRanges(it) }
            }
            ranges.any { longitude >= it.start - margin && longitude <= it.endInclusive + margin }
        }
    }

    /** Each separate piece of the area as its own shape. */
    fun pieces(): List<Polygon> = outlines.map { Polygon.fromLngLats(listOf(it)) }

    /** The edges of all pieces, for drawing the boundary as a line. */
    fun outlineLines(): MultiLineString = MultiLineString.fromLngLats(outlines)

    /** A shape covering the whole world except the area, used to hide everything outside. */
    fun outsideMask(): Polygon {
        val world = listOf(
            Point.fromLngLat(-180.0, -85.0),
            Point.fromLngLat(180.0, -85.0),
            Point.fromLngLat(180.0, 85.0),
            Point.fromLngLat(-180.0, 85.0),
            Point.fromLngLat(-180.0, -85.0),
        )
        // The first ring is the filled shape; every following ring is a hole in it.
        return Polygon.fromLngLats(listOf(world) + outlines)
    }

    companion object {
        /** Reads the first shape of a GeoJSON file: one polygon or several. */
        fun fromGeoJson(json: String): AreaBoundary {
            val geometry = FeatureCollection.fromJson(json).features()?.firstOrNull()?.geometry()
            val polygons = when (geometry) {
                is Polygon -> listOf(geometry.coordinates())
                is MultiPolygon -> geometry.coordinates()
                else -> throw IllegalArgumentException("Expected a polygon boundary")
            }
            // In each polygon the first ring is the outline.
            return AreaBoundary(polygons.map { it.first() })
        }
    }
}
