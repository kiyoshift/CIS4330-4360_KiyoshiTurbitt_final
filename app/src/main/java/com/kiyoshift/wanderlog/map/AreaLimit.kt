package com.kiyoshift.wanderlog.map

import android.graphics.Color
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource

/**
 * Limits the map to one area: fades out the detail outside it and restricts panning and
 * zooming.
 */
class AreaLimit(private val boundary: AreaBoundary) {

    private val bounds =
        LatLngBounds.from(boundary.north, boundary.east, boundary.south, boundary.west)

    /** The map style's own layers of names and icons. */
    private var nameLayers: List<SymbolLayer> = emptyList()

    /**
     * Adds the cover over the outside and the edge line. Call this before adding other
     * layers, so that paths and the location dot stay on top.
     */
    fun addMask(style: Style) {
        style.addSource(GeoJsonSource(MASK_SOURCE, boundary.outsideMask()))
        style.addSource(GeoJsonSource(EDGE_SOURCE, boundary.outlineLines()))
        val layers = style.layers
        nameLayers = layers.filterIsInstance<SymbolLayer>()
        // The cover goes above the drawn map but below the names, so names crossing the edge
        // are not cut off; it is nearly opaque, leaving only strong colors faintly visible.
        val firstNameAbove = layers.getOrNull(layers.indexOfLast { it !is SymbolLayer } + 1)
        val cover = FillLayer(MASK_LAYER, MASK_SOURCE).withProperties(
            PropertyFactory.fillColor(COVER_COLOR),
            PropertyFactory.fillOpacity(COVER_OPACITY),
        )
        val edge = LineLayer(EDGE_LAYER, EDGE_SOURCE).withProperties(
            PropertyFactory.lineColor(EDGE_COLOR),
            PropertyFactory.lineWidth(EDGE_WIDTH),
        )
        add(style, cover, below = firstNameAbove)
        add(style, edge, below = firstNameAbove)
        hideAreaName(style)
    }

    /**
     * Hides the area's own city name (it sat in the middle of the map, which is all one city).
     * The style's city labels keep their own rule and also skip this name; other cities and
     * neighborhood names stay.
     */
    private fun hideAreaName(style: Style) {
        val notArea = Expression.neq(Expression.get("name"), Expression.literal(AREA_NAME))
        for (id in CITY_LABEL_LAYERS) {
            val layer = style.getLayer(id) as? SymbolLayer ?: continue
            layer.setFilter(layer.filter?.let { Expression.all(it, notArea) } ?: notArea)
        }
    }

    private fun add(style: Style, layer: Layer, below: Layer?) {
        if (below == null) style.addLayer(layer) else style.addLayerBelow(layer, below.id)
    }

    /** Shows names whose position is outside the area faintly. */
    private fun fadeOutsideNames() {
        val tests = boundary.pieces().map { Expression.within(it) }
        val opacity = Expression.switchCase(
            Expression.any(*tests.toTypedArray()), Expression.literal(1f),
            Expression.literal(OUTSIDE_NAME_OPACITY),
        )
        for (layer in nameLayers) {
            layer.setProperties(
                PropertyFactory.textOpacity(opacity),
                PropertyFactory.iconOpacity(opacity),
            )
        }
    }

    fun apply(map: MapLibreMap) {
        fadeOutsideNames()
        // The furthest zoom allowed is the one at which the whole area fits on screen.
        val wholeArea = map.getCameraForLatLngBounds(bounds) ?: return
        map.setMinZoomPreference(wholeArea.zoom)
        map.setLatLngBoundsForCameraTarget(bounds)
        val camera = map.cameraPosition
        val target = camera.target
        if (target == null || !bounds.contains(target) || camera.zoom < wholeArea.zoom) {
            map.moveCamera(CameraUpdateFactory.newCameraPosition(wholeArea))
        }
    }

    private companion object {
        /** The area's own city label, hidden on the map. */
        const val AREA_NAME = "Philadelphia"
        /** The style's layers of city names. */
        val CITY_LABEL_LAYERS = listOf("label_city", "label_city_capital")
        const val MASK_SOURCE = "outside-area"
        const val MASK_LAYER = "outside-area-fill"
        const val EDGE_SOURCE = "area-edge"
        const val EDGE_LAYER = "area-edge-line"

        // Appearance. A warm, light cover keeps it distinct from a future gray fog.
        val COVER_COLOR = Color.rgb(226, 223, 216)
        const val COVER_OPACITY = 0.77f
        val EDGE_COLOR = Color.rgb(120, 116, 108)
        const val EDGE_WIDTH = 1.5f
        const val OUTSIDE_NAME_OPACITY = 0.4f
    }
}
