package com.kiyoshift.wanderlog.map

import com.kiyoshift.wanderlog.analysis.Hotspot
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.HeatmapLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/**
 * "Anti-fog": a sunflower-yellow glow over the most visited spots (see FogPoints.hotspots), like
 * sunlight breaking through the fog, turning orange, red-orange and, at the very most visited
 * spot, deep crimson-purple. Saturated yellow is far from the fog's blue-gray and from
 * the trip colors (pink, orange, violet, blue), and stands out on the light map. A heatmap, so nearby
 * spots melt into one glow. It lies on the ground: below the layer [belowLayer] (the raised
 * buildings, so buildings stand in front of it in 3D), or on top if the style has no such
 * layer. Add it before the trip lines, so they are drawn on it. The fog lies over it, but
 * is nearly gone where hotspots are. The Fog chip shows and hides it with the fog.
 */
class HotspotLayer(style: Style, belowLayer: String?) {

    private val source = GeoJsonSource(SOURCE)
    private val layer = HeatmapLayer(LAYER, SOURCE).withProperties(
        // A spot's weight grows with the logarithm of its strength, reaching 1 at
        // [FULL_STRENGTH]: each doubling adds the same, so spots a few walks past the threshold
        // stay yellow to orange, and only a spot far beyond all others (home, with its nights)
        // reaches the hottest color.
        PropertyFactory.heatmapWeight(
            Expression.min(
                Expression.literal(1.0),
                Expression.division(
                    Expression.ln(Expression.sum(Expression.literal(1.0), Expression.get(STRENGTH))),
                    Expression.literal(kotlin.math.ln(1 + FULL_STRENGTH)),
                ),
            ),
        ),
        // A spot's glow keeps about its size in meters when zoomed in (the radius doubles per
        // zoom), but never shrinks below a few pixels, so hotspots still show zoomed out.
        PropertyFactory.heatmapRadius(
            Expression.interpolate(
                Expression.exponential(2f), Expression.zoom(),
                Expression.stop(11, 4f),
                Expression.stop(14, 8f),
                Expression.stop(20, 512f),
            ),
        ),
        // Many spots pile up when zoomed out; less intensity there keeps it from saturating.
        PropertyFactory.heatmapIntensity(
            Expression.interpolate(
                Expression.linear(), Expression.zoom(),
                Expression.stop(11, 0.3f),
                Expression.stop(16, 1f),
            ),
        ),
        // A full heatmap: sunflower yellow that only gets more opaque toward the middle, then
        // orange, red-orange, and for the very hottest spot a deep crimson-purple core. The edge is always the lightest part, so it
        // fades out instead of forming a ring (a deeper amber at the edge did, on the first try).
        PropertyFactory.heatmapColor(
            Expression.interpolate(
                Expression.linear(), Expression.heatmapDensity(),
                Expression.stop(0.0, Expression.rgba(255, 196, 0, 0.0)),
                Expression.stop(0.15, Expression.rgba(255, 196, 0, 0.3)),
                Expression.stop(0.45, Expression.rgba(255, 196, 0, 0.6)),
                Expression.stop(0.65, Expression.rgba(255, 128, 0, 0.7)),
                Expression.stop(0.85, Expression.rgba(240, 60, 20, 0.8)),
                Expression.stop(1.0, Expression.rgba(150, 0, 90, 0.85)), // hottest: deep crimson-purple
            ),
        ),
        PropertyFactory.heatmapOpacity(0.9f),
    )

    init {
        style.addSource(source)
        val below = belowLayer?.takeIf { style.getLayer(it) != null }
        if (below == null) style.addLayer(layer) else style.addLayerBelow(layer, below)
    }

    fun show(hotspots: List<Hotspot>) {
        source.setGeoJson(FeatureCollection.fromFeatures(features(hotspots)))
    }

    fun setVisible(visible: Boolean) {
        layer.setProperties(PropertyFactory.visibility(if (visible) Property.VISIBLE else Property.NONE))
    }

    companion object {
        private const val SOURCE = "hotspots"
        private const val LAYER = "hotspots-glow"
        private const val STRENGTH = "s"
        /** Walks past the hotspot threshold at which a spot glows as much as one spot can. */
        private const val FULL_STRENGTH = 64.0

        /** The hotspots as map features; may run on a background thread. */
        fun features(hotspots: List<Hotspot>): List<Feature> = hotspots.map {
            Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)).apply {
                addNumberProperty(STRENGTH, it.strength)
            }
        }
    }
}
