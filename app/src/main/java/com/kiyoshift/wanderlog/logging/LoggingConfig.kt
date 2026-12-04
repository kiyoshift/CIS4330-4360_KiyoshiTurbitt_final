package com.kiyoshift.wanderlog.logging

/** Every logging setting lives here. */
object LoggingConfig {
    /** Raise this whenever the meaning or layout of a logged file changes. */
    // Version 2: every moment of a session has exactly one label; version 1 had gaps.
    const val SCHEMA_VERSION = 2

    // The accelerometer runs at 100 Hz so the spectrum reaches 50 Hz, where engine vibration
    // tells a car at a red light from a phone lying still. The gyroscope stays at 50 Hz.
    const val ACCEL_RATE_HZ = 100
    const val GYRO_RATE_HZ = 50
    /** The same rates as Android wants them: microseconds between samples. */
    const val ACCEL_PERIOD_US = 1_000_000 / ACCEL_RATE_HZ
    const val GYRO_PERIOD_US = 1_000_000 / GYRO_RATE_HZ

    // Gyroscope watchdog: a gap over twice the requested period counts as slow.
    const val SLOW_GAP_NANOS = GYRO_PERIOD_US * 2_000L
    /** About 2 s of data at the 12.5 Hz seen when the gyroscope is stuck. */
    const val SLOW_GAPS_BEFORE_RESTART = 25
    const val RESTART_COOLDOWN_NANOS = 10_000_000_000L

    const val GPS_INTERVAL_MS = 1_000L
    /**
     * How often Google's activity estimate is requested. It is a comparison baseline for
     * data collection only, so its battery cost is accepted.
     */
    const val ACTIVITY_INTERVAL_MS = 1_000L
    const val FLUSH_INTERVAL_MS = 5_000L

    /** Folder inside the app's external files dir that holds one folder per session. */
    const val SESSIONS_DIR = "sessions"

    /** Choices offered for where the phone is carried during a session. */
    val PHONE_PLACEMENTS = listOf("pocket", "bag", "hand", "car_mount", "car_seat", "desk")
}
