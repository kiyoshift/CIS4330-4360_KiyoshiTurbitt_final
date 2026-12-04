package com.kiyoshift.wanderlog.logging

// Layout of the CSV files. No Android imports, so this can be unit tested on the PC.

/** The CSV files of a session, each with its header row. */
enum class CsvFile(val fileName: String, val header: String) {
    ACCEL("accel.csv", "schema_version,timestamp_ns,x,y,z"),
    GYRO("gyro.csv", "schema_version,timestamp_ns,x,y,z"),
    GPS(
        "gps.csv",
        "schema_version,timestamp_ns,lat,lon,accuracy_m,speed_mps,bearing_deg,altitude_m",
    ),
    SCREEN("screen.csv", "schema_version,timestamp_ns,state"),
    LABELS("labels.csv", "schema_version,timestamp_ns,label,event"),
    ACTIVITY("activity.csv", "schema_version,timestamp_ns,activity,confidence"),
    PLACEMENT("placement.csv", "schema_version,timestamp_ns,placement"),
}

/** Turns measurements into CSV rows (without the newline). */
object CsvRows {
    /** One accelerometer or gyroscope row. */
    fun xyz(timestampNanos: Long, x: Float, y: Float, z: Float): String =
        // A string template always writes decimals with a point, whatever the phone's language.
        "${LoggingConfig.SCHEMA_VERSION},$timestampNanos,$x,$y,$z"

    /** One position fix. A null value was not measured and is written as an empty field. */
    fun gps(
        timestampNanos: Long,
        latitude: Double,
        longitude: Double,
        accuracyM: Float?,
        speedMps: Float?,
        bearingDeg: Float?,
        altitudeM: Double?,
    ): String = listOf(
        LoggingConfig.SCHEMA_VERSION, timestampNanos, latitude, longitude,
        accuracyM, speedMps, bearingDeg, altitudeM,
    ).joinToString(",") { it?.toString() ?: "" }

    /** The screen state from this moment on. */
    fun screen(timestampNanos: Long, isOn: Boolean): String {
        val state = if (isOn) "ON" else "OFF"
        return "${LoggingConfig.SCHEMA_VERSION},$timestampNanos,$state"
    }

    /** Where the phone is carried from this moment on. */
    fun placement(timestampNanos: Long, placement: String): String =
        "${LoggingConfig.SCHEMA_VERSION},$timestampNanos,$placement"

    /** One candidate from an activity estimate. [confidence] is 0 to 100. */
    fun activity(timestampNanos: Long, activity: String, confidence: Int): String =
        "${LoggingConfig.SCHEMA_VERSION},$timestampNanos,$activity,$confidence"

    /** A ground-truth label starting or ending. */
    fun label(timestampNanos: Long, change: LabelChange): String =
        "${LoggingConfig.SCHEMA_VERSION},$timestampNanos," +
            "${change.label.csvName},${change.event.name}"
}
