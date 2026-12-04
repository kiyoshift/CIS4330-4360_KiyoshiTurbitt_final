package com.kiyoshift.wanderlog.logging

import android.annotation.SuppressLint
import android.location.Location
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.Priority

/** Receives position fixes from Google's fused location provider and writes them as rows. */
class GpsRecorder(
    private val client: FusedLocationProviderClient,
    private val writer: SessionWriter,
) {
    private lateinit var handler: Handler
    private lateinit var request: LocationRequest
    private var watchdog: FixWatchdog? = null

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            watchdog?.onFix(SystemClock.elapsedRealtimeNanos())
            for (location in result.locations) {
                writer.append(CsvFile.GPS, toRow(location))
            }
        }
    }

    /**
     * Fixes are delivered, and the watchdog runs, on [handler]'s thread. [onFailure] is
     * called on the main thread if Android refuses the request.
     */
    // The screen only starts a session after location permission has been granted.
    @SuppressLint("MissingPermission")
    fun start(handler: Handler, onFailure: (Exception) -> Unit) {
        this.handler = handler
        // A fix every second, even while still, since stays need positions while not moving.
        // Rough fixes are kept (analysis filters by accuracy_m); missing values stay empty.
        val interval = LoggingConfig.GPS_INTERVAL_MS
        request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, interval)
            .setMinUpdateIntervalMillis(interval) // never faster than the interval
            .setMaxUpdateDelayMillis(0) // deliver each fix at once, no batching
            .setMinUpdateDistanceMeters(0f) // keep reporting while standing still
            .setWaitForAccurateLocation(false) // raw data: keep rough first fixes too
            .build()
        client.requestLocationUpdates(request, callback, handler.looper)
            .addOnFailureListener { onFailure(it) }
        watchdog = FixWatchdog(SystemClock.elapsedRealtimeNanos(), MAX_SILENCE_NANOS, COOLDOWN_NANOS)
        handler.postDelayed(check, CHECK_INTERVAL_MS)
    }

    /** Every few seconds: if fixes stopped, drop the request and make it again. */
    private val check = object : Runnable {
        @SuppressLint("MissingPermission")
        override fun run() {
            if (watchdog?.shouldRestart(SystemClock.elapsedRealtimeNanos()) == true) {
                Log.w(TAG, "No GPS fix for ${MAX_SILENCE_NANOS / 1_000_000_000} s: requesting again")
                client.removeLocationUpdates(callback)
                client.requestLocationUpdates(request, callback, handler.looper)
            }
            handler.postDelayed(this, CHECK_INTERVAL_MS)
        }
    }

    /** Call on the same thread as [start]'s handler, so no check runs after it. */
    fun stop() {
        if (watchdog != null) handler.removeCallbacks(check)
        watchdog = null
        client.removeLocationUpdates(callback)
    }

    private fun toRow(location: Location): String = CsvRows.gps(
        // When the fix was made, on the same clock as the sensor timestamps.
        timestampNanos = location.elapsedRealtimeNanos,
        latitude = location.latitude,
        longitude = location.longitude,
        accuracyM = location.accuracy.takeIf { location.hasAccuracy() },
        speedMps = location.speed.takeIf { location.hasSpeed() },
        bearingDeg = location.bearing.takeIf { location.hasBearing() },
        altitudeM = location.altitude.takeIf { location.hasAltitude() },
    )

    private companion object {
        const val TAG = "GpsRecorder"
        const val CHECK_INTERVAL_MS = 15_000L
        const val MAX_SILENCE_NANOS = 60_000_000_000L
        const val COOLDOWN_NANOS = 120_000_000_000L
    }
}
