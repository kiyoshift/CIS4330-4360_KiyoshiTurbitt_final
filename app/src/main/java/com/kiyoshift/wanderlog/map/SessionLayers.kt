package com.kiyoshift.wanderlog.map

import com.kiyoshift.wanderlog.analysis.DatedStay
import com.kiyoshift.wanderlog.analysis.PlaceVisits
import com.kiyoshift.wanderlog.analysis.StayPoint
import com.kiyoshift.wanderlog.analysis.TripAge
import com.kiyoshift.wanderlog.analysis.TripStyle
import com.kiyoshift.wanderlog.analysis.footPieces
import com.kiyoshift.wanderlog.data.LabelSpan
import com.kiyoshift.wanderlog.data.Place
import com.kiyoshift.wanderlog.data.SessionClock
import com.kiyoshift.wanderlog.data.TrackPoint
import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * What is drawn for one session: its trips, and its stays, which join the trips' ends. [clock] turns times into wall-clock time; without it (an old
 * session with no meta.json) nothing can be dated. [modes] says how each stretch of time
 * was traveled: manual labels or the classifier's predictions (the Predicted switch). [name]
 * is the session's folder name, which journal entries use to find their stop.
 */
class DrawnSession(
    val trips: List<List<TrackPoint>>,
    val stays: List<StayPoint>,
    val clock: SessionClock? = null,
    val modes: List<LabelSpan> = emptyList(),
    val name: String = "",
)

/**
 * Draws sessions on the map: a line for each trip, solid where it was walked (or still) and
 * dotted where it was driven, by the session's [DrawnSession.modes]. The color says the day:
 * today, yesterday, the rest of the past week, and older; each trip's opacity comes from the
 * time filter; older trips also get thinner lines, so recent ones stand out among many. On the
 * lines, from street level in only: a bullseye in the line's color for each stop between the
 * first and last trip shown of a recording, except at a named place (its pin stands for it),
 * and a solid dot in the line's color, of the same size and ringed in white, where that
 * recording's shown trips begin and where they end. Close up, a stop with journal entries
 * says how many in gray text below it. Each mark and line knows its stops, so a tap can find
 * them ([stopAt], [stopsOfLineAt]). One stop can be focused on: then only the trips to and
 * from it are drawn. All of it goes below the layer [belowLayer] (the raised
 * buildings, so a building in front of a street hides that stretch of line in 3D), or on top
 * if the style has no such layer.
 */
class SessionLayers(private val style: Style, belowLayer: String?) {

    // A "source" holds the shapes to draw; a "layer" says how they look. Both layers draw from
    // one source, each keeping only its own pieces: the map cannot dot some lines of a layer.
    private val tripSource = GeoJsonSource(TRIP_SOURCE)
    private val isOnFoot = Expression.eq(Expression.get(FOOT), Expression.literal(true))
    private val drivenLines = LineLayer(DRIVEN_LAYER, TRIP_SOURCE)
        .withFilter(Expression.not(isOnFoot))
        .withProperties(
            PropertyFactory.lineColor(Expression.get(COLOR)),
            PropertyFactory.lineOpacity(Expression.get(OPACITY)),
            // Dots: dashes of almost no length with round ends, spaced two line widths apart.
            // Slightly wider than the solid lines, so the dots stay visible zoomed out.
            PropertyFactory.lineWidth(lineWidth(5f)),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineDasharray(arrayOf(0.1f, 2f)),
        )
    private val walkedLines = LineLayer(WALKED_LAYER, TRIP_SOURCE)
        .withFilter(isOnFoot)
        .withProperties(
            PropertyFactory.lineColor(Expression.get(COLOR)),
            PropertyFactory.lineOpacity(Expression.get(OPACITY)),
            PropertyFactory.lineWidth(lineWidth(4f)),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )


    // Stops and the start and end symbols: points in a second source, drawn above the lines.
    private val markSource = GeoJsonSource(MARK_SOURCE)
    private val isStop = Expression.eq(Expression.get(KIND), Expression.literal(STOP))
    // A bullseye: a white disk ringed in the line's color, then a dot of that color on top.
    // Its round, hollow look sets it apart from a line of the same color.
    private val stopRings = CircleLayer(RING_LAYER, MARK_SOURCE)
        .apply { minZoom = MARKS_FROM_ZOOM }
        .withFilter(isStop)
        .withProperties(
            PropertyFactory.circleRadius(shrinking(7f)),
            PropertyFactory.circleColor(Color.WHITE),
            PropertyFactory.circleStrokeWidth(shrinking(3.5f)),
            PropertyFactory.circleStrokeColor(Expression.get(COLOR)),
            PropertyFactory.circleOpacity(Expression.get(OPACITY)),
            PropertyFactory.circleStrokeOpacity(Expression.get(OPACITY)),
        )
    private val stopDots = CircleLayer("trip-stops-dot", MARK_SOURCE)
        .apply { minZoom = MARKS_FROM_ZOOM }
        .withFilter(isStop)
        .withProperties(
            PropertyFactory.circleRadius(shrinking(3.5f)),
            PropertyFactory.circleColor(Expression.get(COLOR)),
            PropertyFactory.circleOpacity(Expression.get(OPACITY)),
        )
    // Where a recording's shown trips begin and end: a solid dot in the line's color, as big
    // as a bullseye (7 + 3.5 dp) and ringed in white so it shows on the fog and over other
    // lines. Solid, so it is not mistaken for a (hollow) stop.
    private val ends = CircleLayer(ENDS_LAYER, MARK_SOURCE)
        .apply { minZoom = MARKS_FROM_ZOOM }
        .withFilter(Expression.not(isStop))
        .withProperties(
            PropertyFactory.circleRadius(shrinking(8.5f)),
            PropertyFactory.circleColor(Expression.get(COLOR)),
            PropertyFactory.circleStrokeWidth(shrinking(2f)),
            PropertyFactory.circleStrokeColor(Color.WHITE),
            PropertyFactory.circleOpacity(Expression.get(OPACITY)),
            PropertyFactory.circleStrokeOpacity(Expression.get(OPACITY)),
        )
    // "2 journal entries" in gray below a stop that has any, only close up. Added on top of
    // everything ([addNoteLabelsOnTop]), so a place's name never covers it; it takes no room
    // from other labels either, so the place names still show.
    private val noteLabels = SymbolLayer("trip-stop-notes", MARK_SOURCE)
        .apply { minZoom = NOTE_LABELS_FROM_ZOOM }
        .withFilter(Expression.has(NOTE_LABEL))
        .withProperties(
            PropertyFactory.textField(Expression.get(NOTE_LABEL)),
            PropertyFactory.textFont(arrayOf("Noto Sans Regular")), // a font the map has
            PropertyFactory.textSize(12f),
            PropertyFactory.textColor(Color.rgb(100, 100, 100)),
            PropertyFactory.textHaloColor(Color.WHITE),
            PropertyFactory.textHaloWidth(1.5f),
            PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
            PropertyFactory.textOffset(arrayOf(0f, 1.1f)),
            PropertyFactory.textAllowOverlap(true),
            PropertyFactory.textIgnorePlacement(true),
        )
    private val allLayers = listOf(drivenLines, walkedLines, stopRings, stopDots, ends, noteLabels)

    // The last drawn trips, kept to draw them again when the places, notes or focus change.
    private var lastSessions: List<DrawnSession> = emptyList()
    private var lastStyleOf: (Long) -> TripStyle? = { null }
    private var places: List<Place> = emptyList()
    private var noteCounts: Map<DatedStay, Int> = emptyMap()
    private var focus: DatedStay? = null
    private var focusStyleOf: (Long) -> TripStyle? = { null }
    /** The stops drawn, by the number their marks and lines carry. */
    private var stopIds: List<DatedStay> = emptyList()

    init {
        style.addSource(tripSource)
        style.addSource(markSource)
        val below = belowLayer?.takeIf { style.getLayer(it) != null }
        // In drawing order: dotted under solid, so a walk along a street you also drove stays
        // readable, then the marks on top of the lines.
        for (layer in allLayers - noteLabels) {
            if (below == null) style.addLayer(layer) else style.addLayerBelow(layer, below)
        }
    }

    /** Adds the journal labels as the map's top layer; call once the places are added. */
    fun addNoteLabelsOnTop() {
        style.addLayer(noteLabels)
    }

    /**
     * Replaces what is drawn with the trips that [styleOf] shows: it gets a moment's
     * wall-clock time and returns how to draw it, or null to leave it out.
     */
    fun show(sessions: List<DrawnSession>, styleOf: (wallMs: Long) -> TripStyle?) {
        lastSessions = sessions
        lastStyleOf = styleOf
        draw()
    }

    /** Sets the named places, whose stops get no bullseye, and draws the trips again. */
    fun setPlaces(places: List<Place>) {
        if (places == this.places) return
        this.places = places
        draw()
    }

    /** Sets how many journal entries each stop has, and draws the trips again. */
    fun setNoteCounts(counts: Map<DatedStay, Int>) {
        if (counts == noteCounts) return
        noteCounts = counts
        draw()
    }

    /**
     * Draws only the trips to and from [stop] and its own mark, styled by [styleOf] (which
     * should show them whatever the time filter); null goes back to everything.
     */
    fun focus(stop: DatedStay?, styleOf: (wallMs: Long) -> TripStyle? = { null }) {
        focus = stop
        focusStyleOf = styleOf
        draw()
    }

    private fun draw() {
        // Each trip is joined only to the stays of its own session. Older trips come first,
        // so newer ones are drawn on top of them; the same goes for the marks.
        val lines = mutableListOf<Pair<Long, Feature>>()
        val marks = mutableListOf<Pair<Long, Feature>>()
        val ids = LinkedHashMap<DatedStay, Int>()
        fun idOf(stop: DatedStay) = ids.getOrPut(stop) { ids.size }
        val focused = focus
        val styleOf = if (focused != null) focusStyleOf else lastStyleOf
        for (session in lastSessions) {
            val clock = session.clock ?: continue
            fun dated(stay: StayPoint) =
                DatedStay(stay.latitude, stay.longitude, clock.wallMs(stay.startNanos), clock.wallMs(stay.endNanos), session.name)
            val shown = session.trips.mapNotNull { trip ->
                val middle = clock.wallMs(trip[trip.size / 2].timestampNanos)
                val before = before(trip, session.stays)?.let(::dated)
                val after = after(trip, session.stays)?.let(::dated)
                if (focused != null && focused != before && focused != after) return@mapNotNull null
                styleOf(middle)?.let { ShownTrip(trip, middle, it, before, after) }
            }
            for (trip in shown) {
                toLines(trip.points, session.stays, session.modes).forEach { line ->
                    trip.before?.let { line.addNumberProperty(BEFORE, idOf(it)) }
                    trip.after?.let { line.addNumberProperty(AFTER, idOf(it)) }
                    lines += trip.middle to line.styled(trip.style)
                }
            }
            val first = shown.firstOrNull() ?: continue
            val last = shown.last()
            // Where the recording's shown trips begin and end: the stay center they are joined
            // to, or else their own first and last fix. A stay there gets this symbol instead
            // of a bullseye. Focused on a stop, only that stop's own mark is drawn.
            if (focused == null || focused == first.before) {
                val start = first.before?.let { Point.fromLngLat(it.longitude, it.latitude) }
                    ?: first.points.first().let { Point.fromLngLat(it.longitude, it.latitude) }
                marks += first.middle to Feature.fromGeometry(start).apply { addStringProperty(KIND, START) }
                    .withStop(first.before, ::idOf).styled(first.style)
            }
            if (focused == null || focused == last.after) {
                val end = last.after?.let { Point.fromLngLat(it.longitude, it.latitude) }
                    ?: last.points.last().let { Point.fromLngLat(it.longitude, it.latitude) }
                marks += last.middle to Feature.fromGeometry(end).apply { addStringProperty(KIND, END) }
                    .withStop(last.after, ::idOf).styled(last.style)
            }
            // A bullseye for each stop between them, in the color of its own day.
            for (stay in session.stays) {
                if (stay.startNanos < first.points.first().timestampNanos || stay.endNanos > last.points.last().timestampNanos) continue
                if (places.any { PlaceVisits.contains(it, stay.latitude, stay.longitude) }) continue
                val stop = dated(stay)
                if (focused != null && focused != stop) continue
                val style = styleOf(stop.startMs) ?: continue
                marks += stop.startMs to Feature.fromGeometry(Point.fromLngLat(stay.longitude, stay.latitude))
                    .apply { addStringProperty(KIND, STOP) }.withStop(stop, ::idOf).styled(style)
            }
        }
        stopIds = ids.keys.toList()
        tripSource.setGeoJson(FeatureCollection.fromFeatures(lines.sortedBy { it.first }.map { it.second }))
        markSource.setGeoJson(FeatureCollection.fromFeatures(marks.sortedBy { it.first }.map { it.second }))
    }

    private class ShownTrip(
        val points: List<TrackPoint>,
        val middle: Long,
        val style: TripStyle,
        val before: DatedStay?,
        val after: DatedStay?,
    )

    /** Tags a mark with its stop (if it is at one) and that stop's journal label. */
    private fun Feature.withStop(stop: DatedStay?, idOf: (DatedStay) -> Int): Feature = apply {
        if (stop == null) return@apply
        addNumberProperty(STOP_ID, idOf(stop))
        val notes = noteCounts[stop] ?: 0
        if (notes > 0) addStringProperty(NOTE_LABEL, if (notes == 1) "1 journal entry" else "$notes journal entries")
    }

    /** The stop whose bullseye (or start or end dot) is drawn at or near a screen position. */
    fun stopAt(map: MapLibreMap, screen: PointF, tolerancePx: Float): DatedStay? =
        map.queryRenderedFeatures(box(screen, tolerancePx), RING_LAYER, ENDS_LAYER)
            .firstNotNullOfOrNull { stopOf(it, STOP_ID) }

    /** The stops before and after the trip line drawn at or near a screen position. */
    fun stopsOfLineAt(map: MapLibreMap, screen: PointF, tolerancePx: Float): List<DatedStay> {
        val line = map.queryRenderedFeatures(box(screen, tolerancePx), WALKED_LAYER, DRIVEN_LAYER).firstOrNull()
            ?: return emptyList()
        return listOfNotNull(stopOf(line, BEFORE), stopOf(line, AFTER))
    }

    private fun box(screen: PointF, tolerancePx: Float) =
        RectF(screen.x - tolerancePx, screen.y - tolerancePx, screen.x + tolerancePx, screen.y + tolerancePx)

    private fun stopOf(feature: Feature, property: String): DatedStay? =
        feature.getNumberProperty(property)?.toInt()?.let { stopIds.getOrNull(it) }

    fun setVisible(visible: Boolean) {
        val visibility = PropertyFactory.visibility(if (visible) Property.VISIBLE else Property.NONE)
        for (layer in allLayers) layer.setProperties(visibility)
    }

    private fun Feature.styled(style: TripStyle): Feature = apply {
        addStringProperty(COLOR, colorOf(style.age))
        addNumberProperty(WIDTH, widthOf(style.age))
        addNumberProperty(OPACITY, style.opacity)
    }

    // A trip may start the moment a stay ends (stored trips share that timestamp).
    private fun before(trip: List<TrackPoint>, stays: List<StayPoint>) =
        stays.lastOrNull { it.endNanos <= trip.first().timestampNanos }

    private fun after(trip: List<TrackPoint>, stays: List<StayPoint>) =
        stays.firstOrNull { it.startNanos >= trip.last().timestampNanos }


    /**
     * The lines for one trip, one per stretch traveled on foot or in a vehicle ([footPieces]),
     * joined to the centers of the stays before and after it, so that the wandering recorded
     * inside a stay is not drawn. Pieces too short to draw are left out.
     */
    private fun toLines(trip: List<TrackPoint>, stays: List<StayPoint>, modes: List<LabelSpan>): List<Feature> {
        val before = before(trip, stays)
        val after = after(trip, stays)
        val pieces = footPieces(trip, modes)
        return pieces.mapIndexedNotNull { i, (range, onFoot) ->
            val positions = listOfNotNull(before?.takeIf { i == 0 }?.let { Point.fromLngLat(it.longitude, it.latitude) }) +
                range.map { Point.fromLngLat(trip[it].longitude, trip[it].latitude) } +
                listOfNotNull(after?.takeIf { i == pieces.size - 1 }?.let { Point.fromLngLat(it.longitude, it.latitude) })
            if (positions.size < 2) return@mapIndexedNotNull null
            Feature.fromGeometry(LineString.fromLngLats(positions)).apply { addBooleanProperty(FOOT, onFoot) }
        }
    }

    companion object {
        /**
         * A size of [full] dp from street level in, shrinking to half when zoomed out, like the
         * place pins (PlaceLayers): much slower than the map, which halves every zoom level.
         */
        private fun shrinking(full: Float): Expression = Expression.interpolate(
            Expression.linear(), Expression.zoom(),
            Expression.stop(PlaceLayers.SMALLEST_PIN_ZOOM, full / 2),
            Expression.stop(PlaceLayers.FULL_PIN_ZOOM, full),
        )

        /**
         * A line [full] dp wide (times the trip's age factor, see [widthOf]) from street level
         * in, and half that zoomed out to the whole city, where many lines lie side by side.
         */
        private fun lineWidth(full: Float): Expression = Expression.interpolate(
            Expression.linear(), Expression.zoom(),
            Expression.stop(PlaceLayers.SMALLEST_PIN_ZOOM, Expression.product(Expression.literal(full / 2), Expression.get(WIDTH))),
            Expression.stop(PlaceLayers.FULL_PIN_ZOOM, Expression.product(Expression.literal(full), Expression.get(WIDTH))),
        )

        /** How wide an age group's lines are, as a share of a recent trip's. */
        private fun widthOf(age: TripAge): Double = when (age) {
            TripAge.TODAY, TripAge.YESTERDAY -> 1.0
            TripAge.PAST_WEEK -> 0.8
            TripAge.OLDER -> 0.65
        }

        /** The trip line color for an age group. */
        fun colorOf(age: TripAge): String = when (age) {
            TripAge.TODAY -> TODAY_COLOR
            TripAge.YESTERDAY -> YESTERDAY_COLOR
            TripAge.PAST_WEEK -> PAST_WEEK_COLOR
            TripAge.OLDER -> OLDER_COLOR
        }

        private const val TRIP_SOURCE = "trips"
        private const val DRIVEN_LAYER = "trip-lines-driven"
        private const val WALKED_LAYER = "trip-lines-walked"
        private const val RING_LAYER = "trip-stops-ring"
        private const val ENDS_LAYER = "trip-ends"
        private const val COLOR = "color"
        private const val OPACITY = "opacity"
        private const val FOOT = "foot"
        private const val WIDTH = "width"
        private const val BEFORE = "stop_before"
        private const val AFTER = "stop_after"
        private const val STOP_ID = "stop_id"
        private const val NOTE_LABEL = "notes"
        /** Bullseyes and end dots show from this zoom in; further out they bury the lines. */
        private const val MARKS_FROM_ZOOM = 14f
        /** The gray "1 journal entry" labels show from this zoom in. */
        private const val NOTE_LABELS_FROM_ZOOM = 16f
        private const val MARK_SOURCE = "trip-marks"
        private const val KIND = "kind"
        private const val STOP = "stop"
        private const val START = "trip-start"
        private const val END = "trip-end"

        // Warm to cool: the warmer the color, the more recent the trip.
        private const val TODAY_COLOR = "#F0386B" // hot pink
        private const val YESTERDAY_COLOR = "#C026D3" // magenta: orange clashed with the hotspot glow
        private const val PAST_WEEK_COLOR = "#8B5CF6" // violet
        private const val OLDER_COLOR = "#3B5BDB" // deep blue, darker than the map's water
    }
}
