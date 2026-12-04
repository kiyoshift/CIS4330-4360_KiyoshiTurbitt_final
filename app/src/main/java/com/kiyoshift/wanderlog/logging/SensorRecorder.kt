package com.kiyoshift.wanderlog.logging

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler

/** Receives accelerometer and gyroscope events and passes them to [writer] as rows. */
class SensorRecorder(
    private val sensorManager: SensorManager,
    private val writer: SessionWriter,
) : SensorEventListener {

    private var handler: Handler? = null
    private val gyroWatchdog = RateWatchdog(
        LoggingConfig.SLOW_GAP_NANOS,
        LoggingConfig.SLOW_GAPS_BEFORE_RESTART,
        LoggingConfig.RESTART_COOLDOWN_NANOS,
    )

    /** Events will be delivered on the thread that [handler] belongs to. */
    fun start(handler: Handler) {
        this.handler = handler
        register(Sensor.TYPE_ACCELEROMETER, handler)
        register(Sensor.TYPE_GYROSCOPE, handler)
    }

    fun stop() {
        sensorManager.unregisterListener(this)
    }

    private fun register(sensorType: Int, handler: Handler) {
        val sensor = sensorManager.getDefaultSensor(sensorType) ?: return
        val period = if (sensorType == Sensor.TYPE_ACCELEROMETER) LoggingConfig.ACCEL_PERIOD_US else LoggingConfig.GYRO_PERIOD_US
        sensorManager.registerListener(this, sensor, period, handler)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val file = when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> CsvFile.ACCEL
            Sensor.TYPE_GYROSCOPE -> CsvFile.GYRO
            else -> return
        }
        // event.timestamp is when the reading was taken, on the same clock as GPS. The rate
        // varies, so analysis works by time, not by counting rows.
        val (x, y, z) = event.values
        writer.append(file, CsvRows.xyz(event.timestamp, x, y, z))

        if (file == CsvFile.GYRO && gyroWatchdog.shouldRestart(event.timestamp)) {
            restart(event.sensor)
        }
    }

    /** Drops one sensor and asks for it again, which makes the phone apply our rate. */
    private fun restart(sensor: Sensor) {
        val currentHandler = handler ?: return
        sensorManager.unregisterListener(this, sensor)
        register(sensor.type, currentHandler)
    }

    // Required by the interface; accuracy changes are not logged.
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
