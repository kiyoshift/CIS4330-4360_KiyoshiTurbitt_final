package com.kiyoshift.wanderlog.logging

import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject

/** One sensor the phone reports having. */
data class SensorInfo(val name: String, val type: String)

/** Both clocks, read when a session is stopped cleanly. */
data class SessionEnd(val wallClockMs: Long, val elapsedRealtimeNanos: Long)

/** Everything written to a session's meta.json. */
data class SessionMeta(
    val startWallClockMs: Long,
    val startElapsedRealtimeNanos: Long,
    val deviceModel: String,
    val androidVersion: String,
    val apiLevel: Int,
    val accelAvailable: Boolean,
    val gyroAvailable: Boolean,
    val sensors: List<SensorInfo>,
    val phonePlacement: String,
    val activityRecognitionAllowed: Boolean,
) {
    /** [end] is null while the session is running, and stays absent if the app is killed. */
    fun toJson(end: SessionEnd? = null): JSONObject {
        val sensorArray = JSONArray()
        for (sensor in sensors) {
            sensorArray.put(JSONObject().put("name", sensor.name).put("type", sensor.type))
        }
        val json = JSONObject()
            .put("schema_version", LoggingConfig.SCHEMA_VERSION)
            .put("start_wall_clock_ms", startWallClockMs)
            .put("start_elapsed_realtime_ns", startElapsedRealtimeNanos)
            .put("device_model", deviceModel)
            .put("android_version", androidVersion)
            .put("api_level", apiLevel)
            .put("accel_available", accelAvailable)
            .put("gyro_available", gyroAvailable)
            .put("requested_accel_rate_hz", LoggingConfig.ACCEL_RATE_HZ)
            .put("requested_gyro_rate_hz", LoggingConfig.GYRO_RATE_HZ)
            .put("gps_interval_ms", LoggingConfig.GPS_INTERVAL_MS)
            .put("phone_placement", phonePlacement)
            .put("activity_interval_ms", LoggingConfig.ACTIVITY_INTERVAL_MS)
            .put("activity_recognition_allowed", activityRecognitionAllowed)
            .put("sensors", sensorArray)
        if (end != null) {
            json.put("end_wall_clock_ms", end.wallClockMs)
                .put("end_elapsed_realtime_ns", end.elapsedRealtimeNanos)
                .put("clean_stop", true)
        }
        return json
    }

    companion object {
        /** Reads the clocks and the phone's details at the moment a session starts. */
        fun capture(
            sensorManager: SensorManager,
            phonePlacement: String,
            activityRecognitionAllowed: Boolean,
        ): SessionMeta {
            // Read both clocks back to back: this pair maps sensor timestamps to dates.
            val wallClockMs = System.currentTimeMillis()
            val elapsedNanos = SystemClock.elapsedRealtimeNanos()
            return SessionMeta(
                startWallClockMs = wallClockMs,
                startElapsedRealtimeNanos = elapsedNanos,
                deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
                androidVersion = Build.VERSION.RELEASE,
                apiLevel = Build.VERSION.SDK_INT,
                accelAvailable = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null,
                gyroAvailable = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null,
                sensors = sensorManager.getSensorList(Sensor.TYPE_ALL)
                    .map { SensorInfo(it.name, it.stringType) },
                phonePlacement = phonePlacement,
                activityRecognitionAllowed = activityRecognitionAllowed,
            )
        }
    }
}
