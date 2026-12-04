package com.kiyoshift.wanderlog.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import com.kiyoshift.wanderlog.analysis.Geo
import com.kiyoshift.wanderlog.data.Place
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Draws your places: a pin at the center and the name below, plus a gray circle for each
 * radius while a place is added or edited.
 * All pins look the same, white with a dark outline and dot, so they read as one kind of
 * mark among the colorful trip lines.
 * The place being edited gets only its pin and name here; PlaceCircleView draws its circle.
 * Add it last, so places sit above the fog.
 */
class PlaceLayers(private val style: Style, pinImage: Bitmap) {

    private val source = GeoJsonSource(SOURCE)

    init {
        style.addImage(PIN_IMAGE, pinImage)
        style.addSource(source)
        val isCircle = Expression.eq(Expression.get(KIND), Expression.literal(CIRCLE))
        style.addLayer(
            FillLayer(LOWEST_LAYER, SOURCE).withFilter(isCircle).withProperties(
                PropertyFactory.fillColor(Color.GRAY),
                PropertyFactory.fillOpacity(0.35f),
            )
        )
        style.addLayer(
            LineLayer("place-outlines", SOURCE).withFilter(isCircle).withProperties(
                PropertyFactory.lineColor(Color.rgb(70, 70, 70)),
                PropertyFactory.lineWidth(1.5f),
            )
        )
        style.addLayer(
            SymbolLayer(PIN_LAYER, SOURCE).withFilter(Expression.not(isCircle)).withProperties(
                PropertyFactory.iconImage(PIN_IMAGE),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                PropertyFactory.iconAllowOverlap(true),
                // Pins shrink as you zoom out, but much more slowly than the map (which halves
                // per zoom level): full size from street level, half size at the whole city.
                PropertyFactory.iconSize(
                    Expression.interpolate(
                        Expression.linear(), Expression.zoom(),
                        Expression.stop(SMALLEST_PIN_ZOOM, 0.55f),
                        Expression.stop(FULL_PIN_ZOOM, 0.85f),
                    ),
                ),
                // Names only from NAMES_FROM_ZOOM in; further out they crowd the map.
                PropertyFactory.textField(
                    Expression.step(Expression.zoom(), Expression.literal(""), Expression.stop(NAMES_FROM_ZOOM, Expression.get(NAME))),
                ),
                PropertyFactory.textFont(arrayOf("Noto Sans Bold")), // a font the map has
                PropertyFactory.textSize(13f),
                PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
                PropertyFactory.textOffset(arrayOf(0f, 0.3f)),
                PropertyFactory.textHaloColor(Color.WHITE),
                PropertyFactory.textHaloWidth(2f),
                PropertyFactory.textOptional(true),
            )
        )
    }

    /**
     * Draws [places] and, if given, the pin of the place being edited (unless [pinShown] is
     * false). A saved place that is being edited (same createdMs) is left out, so it is not
     * drawn twice.
     */
    fun show(
        places: List<Place>,
        editing: Place? = null,
        pinShown: Boolean = true,
    ) {
        val others = places.filter { it.createdMs != editing?.createdMs }
        // Radius circles only while a place is added or edited, to see how places overlap;
        // otherwise only pins and names.
        val circles = if (editing == null) emptyList() else others.map { place ->
            Feature.fromGeometry(circle(place)).apply { addStringProperty(KIND, CIRCLE) }
        }
        val pins = (others + listOfNotNull(editing?.takeIf { pinShown })).map { place ->
            Feature.fromGeometry(Point.fromLngLat(place.longitude, place.latitude)).apply {
                addStringProperty(KIND, PIN)
                addStringProperty(NAME, place.name)
                addStringProperty(CREATED, place.createdMs.toString())
            }
        }
        source.setGeoJson(FeatureCollection.fromFeatures(circles + pins))
    }

    /** Shows or hides all places (circles, pins and names); hidden pins cannot be tapped. */
    fun setVisible(visible: Boolean) {
        val visibility = PropertyFactory.visibility(if (visible) Property.VISIBLE else Property.NONE)
        for (id in listOf(LOWEST_LAYER, "place-outlines", PIN_LAYER)) style.getLayer(id)?.setProperties(visibility)
    }

    /** The createdMs of the pin drawn at or near a screen position, or null if none. */
    fun pinAt(map: MapLibreMap, screen: PointF, tolerancePx: Float): Long? {
        val box = RectF(screen.x - tolerancePx, screen.y - tolerancePx, screen.x + tolerancePx, screen.y + tolerancePx)
        return map.queryRenderedFeatures(box, PIN_LAYER).firstNotNullOfOrNull {
            it.getStringProperty(CREATED)?.toLongOrNull()
        }
    }

    /** The circle as a many-sided polygon; the map has no circle shape in meters. */
    private fun circle(place: Place): Polygon {
        val north = place.radiusM / Geo.METERS_PER_DEGREE
        val east = north / cos(place.latitude * PI / 180)
        val ring = (0..SIDES).map { i ->
            val angle = 2 * PI * i / SIDES
            Point.fromLngLat(place.longitude + east * sin(angle), place.latitude + north * cos(angle))
        }
        return Polygon.fromLngLats(listOf(ring))
    }

    companion object {
        /** The places' lowest layer (the radius circles); the location dot goes below it. */
        const val LOWEST_LAYER = "place-circles"
        private const val SOURCE = "places"
        private const val PIN_IMAGE = "place-pin"
        private const val KIND = "kind"
        private const val CIRCLE = "circle"
        private const val PIN = "pin"
        private const val NAME = "name"
        private const val CREATED = "created_ms"
        /** How thick a pin's outline is, as a share of the image's size; also the room above its head. */
        private const val OUTLINE_SHARE = 0.09f
        /** The pin's own color: white, which stands out on the fog and the trip lines. */
        private val PIN_COLOR = Color.WHITE
        /** The pin's outline and the dot in its head: dark slate gray. */
        private val PIN_DARK = Color.rgb(55, 63, 79)
        /**
         * Pins are full size from this zoom in, and half size at [SMALLEST_PIN_ZOOM] and out.
         * The trip lines' bullseyes and end dots shrink the same way (SessionLayers).
         */
        const val FULL_PIN_ZOOM = 15f
        const val SMALLEST_PIN_ZOOM = 11f
        /** Place names show from this zoom in. */
        private const val NAMES_FROM_ZOOM = 13.5f

        private const val PIN_LAYER = "place-pins"
        private const val SIDES = 64

        /**
         * A map pin drawn into an image, [sizePx] square, with its tip at the bottom edge so
         * the image's anchor is the pin's point: a white round head, narrowing to the tip,
         * ringed in dark slate, which keeps the white pin visible on the light map, with a dark
         * slate dot in the head.
         */
        fun pinBitmap(sizePx: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            // Thick enough to stay a clear dark line when the pin is drawn at half size.
            val ring = sizePx * OUTLINE_SHARE
            val radius = sizePx * 0.27f
            val centerX = sizePx / 2f
            val centerY = OUTLINE_SHARE * sizePx + radius
            val tipY = sizePx - ring / 2
            // The sides run from the tip to where they touch the round head.
            val angle = Math.toDegrees(Math.acos((radius / (tipY - centerY)).toDouble())).toFloat()
            val shape = Path().apply {
                moveTo(centerX, tipY)
                arcTo(
                    RectF(centerX - radius, centerY - radius, centerX + radius, centerY + radius),
                    90f - angle, -(360f - 2 * angle),
                )
                close()
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.style = Paint.Style.STROKE
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = ring
            paint.color = PIN_DARK
            canvas.drawPath(shape, paint)
            paint.style = Paint.Style.FILL
            paint.color = PIN_COLOR
            canvas.drawPath(shape, paint)
            paint.color = PIN_DARK
            canvas.drawCircle(centerX, centerY, radius * 0.38f, paint)
            return bitmap
        }
    }
}
