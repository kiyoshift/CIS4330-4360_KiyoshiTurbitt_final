package com.kiyoshift.wanderlog.map

import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory

/** Switches the map between a flat 2D view and a tilted 3D view with raised buildings. */
object ViewMode {
    private const val TILT_DEGREES = 55.0
    /**
     * The flattest tilt allowed in 3D. Tilting with two fingers stays on, but cannot flatten
     * the map: before, a two-finger drag that drifted up or down while zooming tilted the map
     * back to flat, so 3D seemed to switch itself off.
     */
    private const val MIN_3D_TILT = 30.0

    // Layer names and the zoom where raised buildings replace flat ones, from the style.
    private const val FLAT_BUILDINGS = "building"
    const val RAISED_BUILDINGS = "building-3d"
    // The style raises buildings from zoom 14; the map data has them from zoom 13 (where the
    // flat ones start), so they are raised from there. Below 13 the data has no buildings.
    private const val RAISED_FROM_ZOOM = 13f
    private const val HIGHEST_ZOOM = 24f

    fun apply(map: MapLibreMap, style: Style, is3d: Boolean) {
        map.uiSettings.isTiltGesturesEnabled = is3d
        val raised = if (is3d) Property.VISIBLE else Property.NONE
        style.getLayer(RAISED_BUILDINGS)?.apply {
            minZoom = RAISED_FROM_ZOOM
            setProperties(PropertyFactory.visibility(raised))
        }
        // In 2D the flat buildings must carry on where the raised ones would have started.
        style.getLayer(FLAT_BUILDINGS)?.maxZoom = if (is3d) RAISED_FROM_ZOOM else HIGHEST_ZOOM
        map.setMinPitchPreference(if (is3d) MIN_3D_TILT else 0.0)
        map.moveCamera(CameraUpdateFactory.tiltTo(if (is3d) TILT_DEGREES else 0.0))
    }
}
