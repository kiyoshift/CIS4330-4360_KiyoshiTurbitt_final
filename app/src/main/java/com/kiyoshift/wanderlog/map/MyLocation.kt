package com.kiyoshift.wanderlog.map

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style

/** The phone's current position on the map. Nothing here is saved to a file. */
class MyLocation(private val context: Context) {

    /** Approximate location is enough to show a position. */
    fun hasPermission(): Boolean = listOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    ).any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    /** Turns on the map library's location dot. Safe to call more than once. */
    @SuppressLint("MissingPermission") // checked on the first line
    fun showDot(map: MapLibreMap, style: Style) {
        if (!hasPermission() || map.locationComponent.isLocationComponentActivated) return
        // Under the place pins (their lowest layer), so a pin is never hidden by the dot.
        val look = LocationComponentOptions.builder(context).layerBelow(PlaceLayers.LOWEST_LAYER).build()
        val options = LocationComponentActivationOptions.builder(context, style).locationComponentOptions(look).build()
        map.locationComponent.activateLocationComponent(options)
        map.locationComponent.isLocationComponentEnabled = true
    }

    /** Asks for the position now; [onResult] gets null if none is available. */
    @SuppressLint("MissingPermission")
    fun find(onResult: (LatLng?) -> Unit) {
        if (!hasPermission()) return onResult(null)
        LocationServices.getFusedLocationProviderClient(context)
            .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
            .addOnSuccessListener { location ->
                onResult(location?.let { LatLng(it.latitude, it.longitude) })
            }
            .addOnFailureListener { onResult(null) }
    }
}
